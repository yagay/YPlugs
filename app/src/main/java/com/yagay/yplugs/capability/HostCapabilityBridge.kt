package com.yagay.yplugs.capability

import android.content.Context
import com.yagay.common.sdk.YCommon
import com.yagay.common.sdk.concurrent.YTaskScope
import com.yagay.common.sdk.events.YEventBus
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import com.yagay.common.services.YScopedDiskCache
import com.yagay.common.services.hosted.YHostedServices
import com.yagay.hook.CommonRootCommand
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Host-side privileged capability bridge for hosted plugins.
 *
 * Transport uses only YCommon primitives: YEventBus carries short operation tokens and
 * YScopedDiskCache carries bounded JSON request/response in the requesting plugin's
 * private cache directory (hosted.<pluginId>). No new IPC endpoint, AIDL or shared
 * framework class is introduced.
 */
class HostCapabilityBridge(
    private val app: Context,
    private val common: YCommon,
    private val services: YHostedServices,
    private val plugins: YHostedPluginStore
) : AutoCloseable {
    companion object {
        const val TOPIC = "yplugs.capability"
        const val SCOPE = "yplugs.capability"
        const val CACHE_BYTES = 4L * 1024 * 1024
        const val CACHE_ENTRIES = 64
        private const val REVISION = 0L
        private const val REQUEST_KEY = "request"
        private const val RESPONSE_KEY = "response"
        private const val MAX_REQUEST_AGE_MS = 60_000L
        private const val MAX_SESSIONS = 32
        private const val HOST_SOURCE = "yplugs"

        // code -> (owning plugin, required capability, allowlist of sub-actions)
        private val OPERATIONS: Map<String, Op> = mapOf(
            "diag.perfetto" to Op("ydiag", "root", setOf("capture")),
            "diag.sessions" to Op("ydiag", null, setOf("save", "list", "get")),
            "power.native_trace" to Op("ypower", "root", setOf("capture")),
            "power.security_audit" to Op("ypower", "root", setOf("audit")),
            "nfc.controller" to Op("ynfc", "root", setOf("status", "set")),
            "entry.state_audit" to Op("yentrycleaner", "root", setOf("audit")),
            "guard.state_audit" to Op("yminiguard", "root", setOf("audit")),
            "param.migrate" to Op("yparam", "root", setOf("probe", "read")),
            "float.ocr" to Op("yfloat", null, setOf("status", "recognize"))
        )

        private val TRACE_CATEGORIES = setOf(
            "sched", "freq", "idle", "am", "wm", "gfx", "view", "binder_driver",
            "hal", "dalvik", "workq", "camera", "input", "res"
        )
        private val PACKAGE = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{1,126}")
        private val TOKEN = Regex("[A-Za-z0-9_.:-]{1,64}")
    }

    private data class Op(val plugin: String, val capability: String?, val actions: Set<String>)

    private val workers = YTaskScope("yplugs-capability", 2, 16)
    private val inFlight = ConcurrentHashMap<String, Boolean>()
    private val sequence = AtomicLong(System.currentTimeMillis())
    private var subscription: AutoCloseable? = null

    /** Optional host OCR engine (native/MLKit) installed by YPlugs build variants. */
    @Volatile
    var ocrEngine: ((ByteArray) -> String)? = null

    fun start() {
        subscription = services.events().subscribe(TOPIC) { event ->
            dispatch(event.source, event.code)
        }
        common.log(4, "yplugs.capability.ready", null)
    }

    private fun dispatch(source: String, code: String) {
        val op = OPERATIONS[code] ?: return
        if (op.plugin != source) return
        val key = "$source/$code"
        if (inFlight.putIfAbsent(key, true) != null) return
        try {
            val grants = plugins.grantedCapabilities(source)
            val pluginState = plugins.list().firstOrNull { it.descriptor.id == source }
            if (pluginState == null || !pluginState.enabled) return
            val cache = cacheFor(source) ?: return
            val raw = cache.get(SCOPE, REVISION, REQUEST_KEY) ?: return
            val request = JSONObject(raw.toString(Charsets.UTF_8))
            val id = request.optString("id", "")
            if (id.isEmpty() || !TOKEN.matches(id)) return
            if (op.capability != null && !grants.contains(op.capability)) {
                respond(source, code, id, error("CAPABILITY_DENIED", "host capability not granted"))
                return
            }
            val ts = request.optLong("ts", 0L)
            if (ts <= 0L || System.currentTimeMillis() - ts > MAX_REQUEST_AGE_MS) return
            val args = request.optJSONObject("args") ?: JSONObject()
            val action = args.optString("action", "")
            if (action !in op.actions) {
                respond(source, code, id, error("BAD_ACTION", "action not allowed"))
                return
            }
            workers.submit(Callable {
                try {
                    val result = execute(source, code, action, args).put("id", id)
                    cache.put(SCOPE, REVISION, RESPONSE_KEY, result.toString().toByteArray(Charsets.UTF_8), 60_000L)
                } catch (t: Throwable) {
                    cache.put(SCOPE, REVISION, RESPONSE_KEY,
                        error("HOST_ERROR", t.javaClass.simpleName).put("id", id).toString().toByteArray(Charsets.UTF_8), 60_000L)
                } finally {
                    services.events().publish(HOST_SOURCE, TOPIC, "$code.done")
                    inFlight.remove(key)
                }
                null
            })
        } catch (t: Exception) {
            inFlight.remove(key)
            common.log(5, "yplugs.capability.dispatch_failed", null)
        }
    }

    private fun respond(source: String, code: String, id: String, response: JSONObject) {
        try {
            cacheFor(source)?.put(
                SCOPE, REVISION, RESPONSE_KEY,
                response.put("id", id).toString().toByteArray(Charsets.UTF_8), 60_000L
            )
            services.events().publish(HOST_SOURCE, TOPIC, "$code.done")
        } catch (_: Exception) {
            common.log(5, "yplugs.capability.respond_failed", null)
        }
    }

    private fun cacheFor(pluginId: String): YScopedDiskCache? {
        if (!PACKAGE.matches(pluginId) || pluginId.contains("..")) return null
        return try {
            YScopedDiskCache(File(app.cacheDir, "hosted.$pluginId"), CACHE_BYTES, CACHE_ENTRIES)
        } catch (_: Exception) {
            null
        }
    }

    private fun execute(pluginId: String, code: String, action: String, args: JSONObject): JSONObject {
        return when (code) {
            "diag.perfetto" -> perfetto(args)
            "diag.sessions" -> sessions(pluginId, action, args)
            "power.native_trace" -> nativeTrace(args)
            "power.security_audit" -> securityAudit(args)
            "nfc.controller" -> nfcController(action, args)
            "entry.state_audit" -> packageStateAudit(args)
            "guard.state_audit" -> guardStateAudit(args)
            "param.migrate" -> legacyConfigProbe(args)
            "float.ocr" -> ocr(action, args)
            else -> error("UNSUPPORTED", "unknown operation")
        }
    }

    private fun root(command: String, timeoutSeconds: Int, limit: Int): JSONObject {
        val result = CommonRootCommand.run(command, timeoutSeconds.coerceIn(1, 60), limit, false)
        val ok = result.ok()
        val status = result.status().name
        val output = if (ok) result.output() else ""
        return JSONObject().put("ok", ok).put("rootStatus", status).put("output", output.take(6000))
    }

    private fun perfetto(args: JSONObject): JSONObject {
        val seconds = args.optInt("seconds", 10).coerceIn(5, 30)
        val wanted = args.optJSONArray("categories")
        val cats = (0 until (wanted?.length() ?: 0))
            .mapNotNull { wanted?.optString(it) }
            .filter { it in TRACE_CATEGORIES }
            .take(8)
            .ifEmpty { listOf("sched", "freq", "idle", "am", "wm", "gfx") }
        val dir = capabilityDir("ydiag")
        val trace = File(dir, "perfetto-${sequence.incrementAndGet()}.trace")
        val command = "perfetto -o '${trace.absolutePath}' -b 4096 -d $seconds ${cats.joinToString(" ")} 2>&1"
        val result = root(command, (seconds + 8) , 32 * 1024)
        val size = if (trace.isFile) trace.length() else 0L
        return result.put("tracePath", trace.absolutePath).put("traceBytes", size)
    }

    private fun sessions(pluginId: String, action: String, args: JSONObject): JSONObject {
        val file = File(capabilityDir(pluginId), "sessions.json")
        val stored = try {
            if (file.isFile) JSONArray(file.readText(Charsets.UTF_8)) else JSONArray()
        } catch (_: Exception) {
            JSONArray()
        }
        return when (action) {
            "list" -> {
                val out = JSONArray()
                for (i in 0 until stored.length()) {
                    val item = stored.optJSONObject(i) ?: continue
                    out.put(JSONObject().put("name", item.optString("name"))
                        .put("createdAt", item.optLong("createdAt"))
                        .put("bytes", item.optInt("bytes", 0)))
                }
                JSONObject().put("ok", true).put("status", "OK").put("sessions", out)
            }
            "get" -> {
                val name = safeName(args.optString("name", "")) ?: return error("BAD_NAME", "invalid session name")
                val found = (0 until stored.length()).mapNotNull { stored.optJSONObject(it) }
                    .firstOrNull { it.optString("name") == name }
                if (found == null) error("NOT_FOUND", "session not found")
                else JSONObject().put("ok", true).put("status", "OK").put("session", found)
            }
            else -> {
                val name = safeName(args.optString("name", "")) ?: return error("BAD_NAME", "invalid session name")
                val report = args.optString("report", "")
                if (report.length > 8192) return error("TOO_LARGE", "report exceeds 8192 characters")
                val next = JSONArray()
                val record = JSONObject().put("name", name)
                    .put("createdAt", System.currentTimeMillis())
                    .put("bytes", report.length)
                    .put("report", report)
                next.put(record)
                for (i in 0 until stored.length()) {
                    if (next.length() >= MAX_SESSIONS) break
                    val item = stored.optJSONObject(i) ?: continue
                    if (item.optString("name") != name) next.put(item)
                }
                val tmp = File(file.parentFile, "sessions.json.tmp")
                tmp.writeText(next.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file)) return error("WRITE_FAILED", "atomic replace failed")
                JSONObject().put("ok", true).put("status", "OK").put("name", name)
            }
        }
    }

    private fun nativeTrace(args: JSONObject): JSONObject {
        val seconds = args.optInt("seconds", 8).coerceIn(5, 20)
        val wanted = args.optJSONArray("categories")
        val cats = (0 until (wanted?.length() ?: 0))
            .mapNotNull { wanted?.optString(it) }
            .filter { it in TRACE_CATEGORIES }
            .take(6)
            .ifEmpty { listOf("sched", "freq", "idle", "workq") }
        val command = "atrace -t $seconds -b 4096 ${cats.joinToString(" ")} 2>&1"
        return root(command, (seconds + 8) , 48 * 1024)
    }

    private fun securityAudit(args: JSONObject): JSONObject {
        val pkg = args.optString("package", "")
        val command = if (pkg.isNotEmpty()) {
            if (!PACKAGE.matches(pkg)) return error("BAD_PACKAGE", "invalid package name")
            "getenforce; id; dumpsys package '$pkg' | head -n 80"
        } else {
            "getenforce; id; dumpsys package | grep -E 'debuggable|userId=' | head -n 40"
        }
        return root(command, 12, 32 * 1024)
    }

    private fun nfcController(action: String, args: JSONObject): JSONObject {
        return if (action == "status") {
            root("dumpsys nfc | head -n 120", 12, 32 * 1024)
        } else {
            if (!args.optBoolean("confirmed", false)) return error("CONFIRMATION_REQUIRED", "explicit confirmation required")
            val enable = args.optBoolean("enabled", false)
            root("svc nfc ${if (enable) "enable" else "disable"}", 12, 8 * 1024)
        }
    }

    private fun packageStateAudit(args: JSONObject): JSONObject {
        val pkg = args.optString("package", "")
        if (!PACKAGE.matches(pkg)) return error("BAD_PACKAGE", "invalid package name")
        val command = "dumpsys package '$pkg' | grep -E 'enabled=|disabled|Activity Resolver|hidden' | head -n 80"
        return root(command, 12, 32 * 1024)
    }

    private fun guardStateAudit(args: JSONObject): JSONObject {
        val pkg = args.optString("package", "")
        if (!PACKAGE.matches(pkg)) return error("BAD_PACKAGE", "invalid package name")
        val command = "dumpsys activity processes | grep -A3 -F '$pkg' | head -n 60"
        return root(command, 12, 24 * 1024)
    }

    private fun legacyConfigProbe(args: JSONObject): JSONObject {
        val pkg = args.optString("package", "com.yagay.ysuite")
        if (!PACKAGE.matches(pkg)) return error("BAD_PACKAGE", "invalid package name")
        val action = args.optString("action", "probe")
        if (action == "read") {
            val target = args.optString("target", "")
            if (!PACKAGE.matches(target)) return error("BAD_PACKAGE", "invalid target package")
            // Fixed allowlisted XML locations only; never interpolate untrusted text into shell.
            val files = listOf(
                "/data/user/0/'$pkg'/shared_prefs/yparam.xml",
                "/data/misc/lsposed/'$pkg'/prefs/yparam.xml",
                "/data/system/lsposed/'$pkg'/prefs/yparam.xml"
            ).joinToString(" ")
            val command = "grep -F '<string name=\"app.$target\">' $files 2>/dev/null | head -n 1 | sed -n 's/.*<string name=\"[^\"]*\">//;s/<\\/string>.*//p' | cut -c 1-8000"
            return root(command, 10, 8 * 1024)
        }
        val command = "ls -1 /data/user/0/'$pkg'/shared_prefs 2>/dev/null | head -n 40"
        return root(command, 10, 8 * 1024)
    }

    private fun ocr(action: String, args: JSONObject): JSONObject {
        if (action == "status") {
            return JSONObject().put("ok", true).put("status", "OK")
                .put("available", ocrEngine != null)
        }
        val engine = ocrEngine ?: return error("ENGINE_UNAVAILABLE", "host OCR engine not installed")
        val base64 = args.optString("imageBase64", "")
        if (base64.isEmpty() || base64.length > 2_000_000) return error("BAD_IMAGE", "invalid image payload")
        return try {
            val text = engine(java.util.Base64.getDecoder().decode(base64))
            JSONObject().put("ok", true).put("status", "OK").put("text", text.take(8192))
        } catch (t: Exception) {
            error("OCR_FAILED", t.javaClass.simpleName)
        }
    }

    private fun capabilityDir(pluginId: String): File {
        val dir = File(app.filesDir, "capability/$pluginId")
        dir.mkdirs()
        return dir
    }

    private fun safeName(raw: String): String? {
        val name = raw.trim()
        return if (name.isNotEmpty() && name.length <= 64 && TOKEN.matches(name)) name else null
    }

    private fun error(status: String, reason: String): JSONObject =
        JSONObject().put("ok", false).put("status", status).put("reason", reason)

    override fun close() {
        try { subscription?.close() } finally { workers.close() }
    }
}
