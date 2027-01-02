package com.yagay.yplugs.capability

import android.content.Context
import com.yagay.common.sdk.YCommon
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import com.yagay.common.services.hosted.YHostedCapabilityBroker
import com.yagay.common.services.hosted.YHostedServices
import com.yagay.hook.CommonRootCommand
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.TreeSet
import java.util.concurrent.atomic.AtomicLong

/**
 * Host-side privileged capability bridge for hosted plugins.
 *
 * Uses YCommon's hosted capability broker (ycommon.capability transport) so YPlugs and
 * YPlugins share one bounded request/response implementation instead of a private protocol.
 */
class HostCapabilityBridge(
    private val app: Context,
    common: YCommon,
    services: YHostedServices,
    plugins: YHostedPluginStore
) : AutoCloseable {
    companion object {
        private const val MAX_SESSIONS = 32

        // code -> (owning plugin, required capability, allowlist of sub-actions)
        private val OPERATIONS: Map<String, Op> = mapOf(
            "diag.perfetto" to Op("ydiag", "root", setOf("capture", "start", "stop", "status")),
            "diag.sessions" to Op("ydiag", null, setOf("save", "list", "get")),
            "power.native_trace" to Op("ypower", "root", setOf("capture")),
            "power.security_audit" to Op("ypower", "root", setOf("audit")),
            "nfc.controller" to Op("ynfc", "root", setOf("status", "set")),
            "entry.state_audit" to Op("yentrycleaner", "root", setOf("audit")),
            "guard.state_audit" to Op("yminiguard", "root", setOf("audit")),
            "param.migrate" to Op("yparam", "root", setOf("probe", "read")),
            "float.ocr" to Op("yfloat", null, setOf("status", "recognize")),
            "param.scope" to Op("yparam", "target_process", setOf("status", "request", "remove", "reload")),
            "download.scope" to Op("ydownload", "target_process", setOf("status", "request", "remove", "reload")),
            "power.scope" to Op("ypower", "target_process", setOf("status", "request", "remove", "reload")),
            "entry.scope" to Op("yentrycleaner", "target_process", setOf("status", "request", "remove", "reload")),
            "guard.scope" to Op("yminiguard", "target_process", setOf("status", "request", "remove", "reload")),
            "float.scope" to Op("yfloat", "target_process", setOf("status", "request", "remove", "reload")),
            "diag.scope" to Op("ydiag", "target_process", setOf("status", "request", "remove", "reload")),
            "notify.scope" to Op("ynotify", "target_process", setOf("status", "request", "remove", "reload")),
            "nfc.scope" to Op("ynfc", "target_process", setOf("status", "request", "remove", "reload")),
            "files.scope" to Op("yfiles", "target_process", setOf("status", "request", "remove", "reload")),
            "power.simpleperf" to Op("ypower", "root", setOf("capture")),
            "power.strace" to Op("ypower", "root", setOf("capture")),
            "diag.system_log" to Op("ydiag", "root", setOf("capture"))
        )

        private val TRACE_CATEGORIES = setOf(
            "sched", "freq", "idle", "am", "wm", "gfx", "view", "binder_driver",
            "hal", "dalvik", "workq", "camera", "input", "res"
        )
        private val PACKAGE = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{1,126}")

        private fun scopePackage(pkg: String): String =
            if (pkg == "android" || pkg == "system_server") "system" else pkg

        private fun matchesProcess(name: String, filter: String): Boolean =
            name == filter ||
                ((filter == "android" || filter == "system") && (name == "system_server" || name == "android")) ||
                (filter == "system_server" && name == "android")
        private val TOKEN = Regex("[A-Za-z0-9_.:-]{1,64}")
    }

    private data class Op(val plugin: String, val capability: String?, val actions: Set<String>)

    private val sequence = AtomicLong(System.currentTimeMillis())
    private val broker = YHostedCapabilityBroker(common, services, plugins)

    init {
        for ((code, op) in OPERATIONS) {
            broker.register(
                YHostedCapabilityBroker.Operation(code, op.plugin, op.capability, op.actions)
            ) { operation, action, args ->
                execute(operation.pluginId(), operation.code(), action, args)
            }
        }
    }

    /** Optional host OCR engine (native/MLKit) installed by YPlugs build variants. */
    @Volatile
    var ocrEngine: ((ByteArray) -> String)? = null

    fun start() {
        broker.start()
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
            "param.scope", "download.scope", "power.scope", "entry.scope", "guard.scope",
            "float.scope", "diag.scope", "notify.scope", "nfc.scope", "files.scope" -> scope(action, args)
            "power.simpleperf" -> simpleperf(args)
            "power.strace" -> strace(args)
            "diag.system_log" -> systemLog(args)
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
        val action = args.optString("action", "capture")
        val wanted = args.optJSONArray("categories")
        val cats = (0 until (wanted?.length() ?: 0))
            .mapNotNull { wanted?.optString(it) }
            .filter { it in TRACE_CATEGORIES }
            .take(8)
            .ifEmpty { listOf("sched", "freq", "idle", "am", "wm", "gfx") }
        val dir = capabilityDir("ydiag")
        if (action == "start") {
            val seconds = args.optInt("seconds", 60).coerceIn(5, 600)
            val trace = File(dir, "perfetto-session-${sequence.incrementAndGet()}.trace")
            val pidFile = File(dir, "perfetto-session.pid")
            val command = "rm -f '${pidFile.absolutePath}'; nohup perfetto -o '${trace.absolutePath}' -b 4096 -t $seconds ${cats.joinToString(" ")} >/dev/null 2>&1 & echo \$! > '${pidFile.absolutePath}'; sleep 1; cat '${pidFile.absolutePath}'"
            val result = root(command, 6, 4096)
            val pid = if (pidFile.isFile) pidFile.readText().trim().toLongOrNull() ?: -1L else -1L
            val size = if (trace.isFile) trace.length() else 0L
            return result.put("action", "start").put("tracePath", trace.absolutePath).put("traceBytes", size)
                .put("pid", pid).put("running", pid > 0 && runCatching { File("/proc/$pid").exists() }.getOrDefault(false))
        }
        if (action == "stop") {
            val pidFile = File(dir, "perfetto-session.pid")
            val trace = dir.listFiles()?.filter { it.name.startsWith("perfetto-session-") && it.name.endsWith(".trace") }
                ?.maxByOrNull { it.lastModified() }
            val command = "if [ -f '${pidFile.absolutePath}' ]; then kill \$(cat '${pidFile.absolutePath}') 2>/dev/null; rm -f '${pidFile.absolutePath}'; fi; sleep 1; echo stopped"
            val result = root(command, 6, 4096)
            val size = if (trace?.isFile == true) trace.length() else 0L
            return result.put("action", "stop").put("tracePath", trace?.absolutePath ?: "").put("traceBytes", size).put("running", false)
        }
        if (action == "status") {
            val pidFile = File(dir, "perfetto-session.pid")
            val pid = if (pidFile.isFile) pidFile.readText().trim().toLongOrNull() ?: -1L else -1L
            val running = pid > 0 && runCatching { File("/proc/$pid").exists() }.getOrDefault(false)
            val trace = dir.listFiles()?.filter { it.name.startsWith("perfetto-session-") && it.name.endsWith(".trace") }
                ?.maxByOrNull { it.lastModified() }
            return JSONObject().put("ok", true).put("action", "status").put("pid", pid).put("running", running)
                .put("tracePath", trace?.absolutePath ?: "").put("traceBytes", if (trace?.isFile == true) trace.length() else 0L)
        }
        val seconds = args.optInt("seconds", 10).coerceIn(5, 30)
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

    private fun xposedService(): Any? {
        val host = app as? com.yagay.yplugs.ManagerApp ?: return null
        return try {
            val field = host.hookService.javaClass.getDeclaredField("service")
            field.isAccessible = true
            field.get(host.hookService)
        } catch (_: Throwable) { null }
    }

    private fun scope(action: String, args: JSONObject): JSONObject {
        val host = app as? com.yagay.yplugs.ManagerApp ?: return error("UNAVAILABLE", "host unavailable")
        val service = xposedService()
        if (service == null) {
            return JSONObject().put("ok", true).put("status", "DISCONNECTED").put("connected", false)
                .put("scope", JSONArray()).put("desired", JSONArray(host.hookService.desiredPackages()))
        }
        return try {
            val scopeRaw = service.javaClass.getMethod("getScope").invoke(service) as? List<*>
            val scope = JSONArray(scopeRaw.orEmpty().filterIsInstance<String>())
            val desired = JSONArray(host.hookService.desiredPackages())
            when (action) {
                "status" -> {
                    val running = JSONArray()
                    runCatching {
                        val targets = service.javaClass.getMethod("getRunningTargets").invoke(service) as? List<*>
                        for (target in targets.orEmpty()) {
                            if (target == null) continue
                            val name = target.javaClass.getMethod("getProcessName").invoke(target) as? String ?: continue
                            running.put(JSONObject().put("process", name)
                                .put("pid", target.javaClass.getMethod("getPid").invoke(target))
                                .put("uid", target.javaClass.getMethod("getUid").invoke(target))
                                .put("state", target.javaClass.getMethod("getState").invoke(target).toString())
                                .put("versionCode", target.javaClass.getMethod("getLoadedVersionCode").invoke(target)))
                        }
                    }
                    JSONObject().put("ok", true).put("status", "CONNECTED").put("connected", true)
                        .put("scope", scope).put("desired", desired).put("running", running)
                }
                "request" -> {
                    val requested = TreeSet<String>()
                    val input = args.optJSONArray("packages")
                    if (input != null) for (i in 0 until input.length()) {
                        val pkg = input.optString(i)
                        if (PACKAGE.matches(pkg)) requested.add(scopePackage(pkg))
                    }
                    if (args.optBoolean("includeDesired", false)) requested.addAll(host.hookService.desiredPackages())
                    if (requested.isEmpty() || requested.size > 64) return error("BAD_PACKAGE", "invalid scope list")
                    val callbackClass = Class.forName("io.github.libxposed.service.XposedService\$OnScopeEventListener")
                    val callback = java.lang.reflect.Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { _, method, _ ->
                        if (method.name == "onScopeRequestApproved") Unit else Unit
                    }
                    val method = service.javaClass.getMethod("requestScope", List::class.java, callbackClass)
                    method.invoke(service, ArrayList(requested), callback)
                    JSONObject().put("ok", true).put("status", "REQUESTED").put("requested", JSONArray(requested))
                }
                "remove" -> {
                    val requested = TreeSet<String>()
                    val input = args.optJSONArray("packages")
                    if (input != null) for (i in 0 until input.length()) {
                        val pkg = input.optString(i)
                        if (PACKAGE.matches(pkg)) requested.add(scopePackage(pkg))
                    }
                    if (requested.isEmpty()) return error("BAD_PACKAGE", "invalid scope list")
                    service.javaClass.getMethod("removeScope", List::class.java).invoke(service, ArrayList(requested))
                    JSONObject().put("ok", true).put("status", "REMOVED").put("removed", JSONArray(requested))
                }
                "reload" -> {
                    val filter = args.optString("process", "").takeIf { it.isNotBlank() }
                    val targets = service.javaClass.getMethod("getRunningTargets").invoke(service) as? List<*> ?: emptyList<Any>()
                    val callbackClass = Class.forName("io.github.libxposed.service.XposedService\$HotReloadCallback")
                    val reloaded = JSONArray()
                    for (target in targets) {
                        if (target == null) continue
                        val name = target.javaClass.getMethod("getProcessName").invoke(target) as? String ?: continue
                        if (filter != null && !matchesProcess(name, filter)) continue
                        val callback = java.lang.reflect.Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { _, _, _ -> Unit }
                        val method = service.javaClass.getMethod("hotReloadModule",
                            Class.forName("io.github.libxposed.service.HookedTarget"), android.os.Bundle::class.java, callbackClass)
                        method.invoke(service, target, null, callback)
                        reloaded.put(name)
                    }
                    JSONObject().put("ok", true).put("status", "RELOAD_REQUESTED").put("processes", reloaded)
                }
                else -> error("BAD_ACTION", "unsupported scope action")
            }
        } catch (t: Throwable) {
            error("HOST_ERROR", t.javaClass.simpleName)
        }
    }

    private fun simpleperf(args: JSONObject): JSONObject {
        val pkg = args.optString("package", "")
        if (!PACKAGE.matches(pkg)) return error("BAD_PACKAGE", "invalid package name")
        val seconds = args.optInt("seconds", 8).coerceIn(3, 20)
        val command = "pid=\$(pidof ${shellQuote(pkg)} | awk '{print \$1}'); [ -n \"\$pid\" ] || { echo 'process not running'; exit 0; }; " +
            "command -v simpleperf >/dev/null 2>&1 || { echo 'simpleperf unavailable'; exit 0; }; " +
            "simpleperf record -p \$pid -o /data/local/tmp/ypower-simpleperf.data --duration $seconds 2>&1; " +
            "simpleperf report -i /data/local/tmp/ypower-simpleperf.data --percent-limit 0.5 2>&1 | head -n 120"
        return root(command, seconds + 15, 96 * 1024)
    }

    private fun strace(args: JSONObject): JSONObject {
        val pkg = args.optString("package", "")
        if (!PACKAGE.matches(pkg)) return error("BAD_PACKAGE", "invalid package name")
        val seconds = args.optInt("seconds", 5).coerceIn(2, 10)
        val command = "pid=\$(pidof ${shellQuote(pkg)} | awk '{print \$1}'); [ -n \"\$pid\" ] || { echo 'process not running'; exit 0; }; " +
            "command -v strace >/dev/null 2>&1 || { echo 'strace unavailable'; exit 0; }; " +
            "timeout $seconds strace -f -p \$pid -e trace=openat,execve,connect,ptrace,prctl -s 160 2>&1 | head -n 200"
        return root(command, seconds + 8, 64 * 1024)
    }

    private fun systemLog(args: JSONObject): JSONObject {
        val lines = args.optInt("lines", 500).coerceIn(50, 2000)
        val filter = args.optString("filter", "").take(80)
        val safeFilter = if (filter.matches(Regex("[A-Za-z0-9_.|:-]{1,80}"))) filter else ""
        val command = "logcat -d -t $lines -v threadtime" + (if (safeFilter.isNotEmpty()) " | grep -aE ${shellQuote(safeFilter)}" else "") + " | tail -n $lines"
        return root(command, 15, 192 * 1024)
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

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
        broker.close()
    }
}
