package com.yagay.yplugs

import android.content.Context
import com.yagay.common.hook.modern.YHostedHookService
import com.yagay.common.sdk.YCommon
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import com.yagay.common.services.hosted.YHostedServices
import com.yagay.hook.CommonRootCommand
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Publishes host lifecycle state and bounded Root logcat target evidence for hosted plugins.
 * Both snapshots live under filesDir/plugin-status so hosted plugins running in this process
 * can read them without sharing YCommon or YPlugins classes.
 */
object HostStatusCenter {
    private const val DIR = "plugin-status"
    private const val HOST_FILE = "host-status.json"
    private const val EVIDENCE_FILE = "host-evidence.json"
    private const val MAX_EVIDENCE_PER_PLUGIN = 30
    private const val EVIDENCE_MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000
    private const val LOGCAT_COMMAND =
        "logcat -d -t 4000 -v threadtime 2>/dev/null | grep -aE 'YDiagTrace|YNotifyTrace|YNfcTrace|YGuardTrace|YEntryTrace|YPowerTrace' | tail -n 1200"

    private val traceTags = mapOf(
        "YDiagTrace" to "ydiag",
        "YNotifyTrace" to "ynotify",
        "YNfcTrace" to "ynfc",
        "YGuardTrace" to "yminiguard",
        "YEntryTrace" to "yentrycleaner",
        "YPowerTrace" to "ypower"
    )
    private val tracePattern = Regex("YDiagTrace|YNotifyTrace|YNfcTrace|YGuardTrace|YEntryTrace|YPowerTrace")
    private val codePattern = Regex("[^a-z0-9_]+")

    private val worker = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "yplugs-host-status").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val refreshQueued = AtomicBoolean(false)
    private val lock = Any()

    fun start(
        app: Context,
        common: YCommon,
        services: YHostedServices,
        plugins: YHostedPluginStore,
        hookService: YHostedHookService
    ) {
        if (!started.compareAndSet(false, true)) return
        val context = app.applicationContext
        plugins.addListener {
            if (!refreshQueued.compareAndSet(false, true)) return@addListener
            worker.execute {
                refreshQueued.set(false)
                runCatching { refresh(context, common, services, plugins, hookService) }
            }
        }
        worker.scheduleWithFixedDelay({
            runCatching { refresh(context, common, services, plugins, hookService) }
        }, 1, 12, TimeUnit.SECONDS)
    }

    private fun directory(context: Context): File {
        val dir = File(context.filesDir, DIR)
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    private fun writeAtomic(target: File, text: String) {
        target.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            temp.delete()
        }
    }

    private fun scopePackage(pkg: String): String =
        if (pkg == "android" || pkg == "system_server") "system" else pkg

    private fun inScope(pkg: String, scope: Set<String>): Boolean =
        pkg in scope || (pkg == "system" && ("android" in scope || "system_server" in scope))

    private fun processMatches(pkg: String, process: String): Boolean =
        process == pkg || process.startsWith("$pkg:") ||
            (pkg == "system" && (process == "system_server" || process == "android"))

    private fun xposedService(hookService: YHostedHookService): Any? = try {
        val field = hookService.javaClass.getDeclaredField("service")
        field.isAccessible = true
        field.get(hookService)
    } catch (_: Throwable) {
        null
    }

    private fun readScope(service: Any?): Set<String> {
        if (service == null) return emptySet()
        return runCatching {
            val raw = service.javaClass.getMethod("getScope").invoke(service) as? List<*>
            raw.orEmpty().filterIsInstance<String>().toSet()
        }.getOrDefault(emptySet())
    }

    private fun readRunning(service: Any?): List<String> {
        if (service == null) return emptyList()
        return runCatching {
            val targets = service.javaClass.getMethod("getRunningTargets").invoke(service) as? List<*>
            targets.orEmpty().mapNotNull { target ->
                if (target == null) null
                else target.javaClass.getMethod("getProcessName").invoke(target) as? String
            }
        }.getOrDefault(emptyList())
    }

    private fun refresh(
        context: Context,
        common: YCommon,
        services: YHostedServices,
        plugins: YHostedPluginStore,
        hookService: YHostedHookService
    ) {
        if (services.permissions().root() == "unknown") {
            runCatching { services.probeRootExplicitly() }
        }
        val rootAuthorized = services.permissions().root() == "authorized"
        val now = System.currentTimeMillis()
        val states = runCatching { plugins.list() }.getOrDefault(emptyList())
        val grants = runCatching {
            states.associate { it.descriptor().id() to plugins.grantedCapabilities(it.descriptor().id()) }
        }.getOrDefault(emptyMap())
        val rules = runCatching { plugins.hookRules() }.getOrDefault(emptyMap())
        val payloads = runCatching { plugins.targetPayloads() }.getOrDefault(emptyList())
        val connected = hookService.connected()
        val service = xposedService(hookService)
        val scope = readScope(service)
        val running = readRunning(service)
        val snapshot = JSONObject()
            .put("version", 1)
            .put("updatedAt", now)
            .put("hostVersion", BuildConfig.VERSION_NAME)
            .put("frameworkConnected", connected)
            .put("scopePackages", JSONArray(scope.distinct().sorted()))
            .put("runningProcesses", JSONArray(running.distinct().sorted()))
        val pluginObject = JSONObject()
        for (state in states) {
            val descriptor = state.descriptor()
            val id = descriptor.id()
            val desired = LinkedHashSet<String>()
            rules[id].orEmpty().forEach { desired.add(scopePackage(it.targetPackage())) }
            payloads.filter { it.id() == id }.forEach { payload ->
                payload.targets().forEach { target -> desired.add(scopePackage(target.targetPackage())) }
            }
            val desiredList = desired.toList()
            val grantedScope = desiredList.count { inScope(it, scope) }
            val runningForPlugin = running.filter { process ->
                desiredList.any { pkg -> processMatches(pkg, process) }
            }.distinct()
            val runningTargets = runningForPlugin.size
            val granted = grants[id].orEmpty()
            val capabilities = descriptor.capabilities()
            val item = JSONObject()
                .put("name", descriptor.name())
                .put("version", descriptor.version())
                .put("enabled", state.enabled())
                .put("status", state.status())
                .put("frameworkConnected", connected)
                .put("synced", connected && (state.enabled() || desiredList.isEmpty()))
                .put("scopeDesired", desiredList.size)
                .put("scopeGranted", grantedScope)
                .put("runningTargets", runningTargets)
                .put("capabilitiesGranted", capabilities.count { it.id() in granted })
                .put("capabilitiesTotal", capabilities.size)
                .put("desiredPackages", JSONArray(desiredList))
                .put("grantedPackages", JSONArray(desiredList.filter { inScope(it, scope) }))
                .put("runningProcesses", JSONArray(runningForPlugin))
                .put("updatedAt", now)
            pluginObject.put(id, item)
        }
        snapshot.put("plugins", pluginObject)
        synchronized(lock) {
            runCatching { writeAtomic(File(directory(context), HOST_FILE), snapshot.toString()) }
        }

        val existing = loadEvidence(context)
        if (rootAuthorized) {
            collectEvidence(existing, now)
        }
        val evidenceRoot = JSONObject()
            .put("version", 1)
            .put("updatedAt", now)
            .put("rootAuthorized", rootAuthorized)
        val entries = JSONObject()
        for ((pluginId, items) in existing) {
            val sorted = items.values.sortedByDescending { it.optLong("observedAt", 0L) }
                .filter { now - it.optLong("observedAt", 0L) <= EVIDENCE_MAX_AGE_MS }
                .take(MAX_EVIDENCE_PER_PLUGIN)
            if (sorted.isEmpty()) continue
            val array = JSONArray()
            sorted.forEach { array.put(it) }
            entries.put(pluginId, array)
        }
        evidenceRoot.put("entries", entries)
        synchronized(lock) {
            runCatching { writeAtomic(File(directory(context), EVIDENCE_FILE), evidenceRoot.toString()) }
        }
        if (rootAuthorized) {
            runCatching { common.log(4, "yplugs.host_status.refreshed", null) }
        }
    }

    private fun loadEvidence(context: Context): MutableMap<String, MutableMap<String, JSONObject>> {
        val result = LinkedHashMap<String, MutableMap<String, JSONObject>>()
        val target = File(directory(context), EVIDENCE_FILE)
        if (!target.isFile) return result
        runCatching {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            val entries = root.optJSONObject("entries") ?: return result
            val keys = entries.keys()
            while (keys.hasNext()) {
                val pluginId = keys.next()
                val array = entries.optJSONArray(pluginId) ?: continue
                val map = LinkedHashMap<String, JSONObject>()
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val code = item.optString("code").takeIf { it.isNotBlank() } ?: continue
                    val pkg = item.optString("packageName")
                    map["$code|$pkg"] = item
                }
                if (map.isNotEmpty()) result[pluginId] = map
            }
        }
        return result
    }

    private fun collectEvidence(existing: MutableMap<String, MutableMap<String, JSONObject>>, now: Long) {
        val result = runCatching {
            CommonRootCommand.run(LOGCAT_COMMAND, 10, 1024 * 1024, false)
        }.getOrNull() ?: return
        if (!result.ok()) return
        for (line in result.output().lineSequence()) {
            val tag = tracePattern.find(line)?.value ?: continue
            val pluginId = traceTags[tag] ?: continue
            val start = line.indexOf('{')
            if (start < 0) continue
            val json = runCatching { JSONObject(line.substring(start).trim()) }.getOrNull() ?: continue
            val code = when (tag) {
                "YNotifyTrace" -> json.optString("code")
                "YPowerTrace" -> powerCode(json)
                else -> json.optString("event").ifBlank { json.optString("type") }
            }.trim().take(80)
            if (code.isBlank()) continue
            val pkg = json.optString("pkg")
                .ifBlank { json.optString("package") }
                .ifBlank { json.optString("packageName") }
            val observedAt = json.optLong("ts", 0L).takeIf { it > 0L } ?: now
            val item = JSONObject()
                .put("code", code)
                .put("packageName", pkg)
                .put("observedAt", observedAt)
                .put("source", "logcat:$tag")
            val map = existing.getOrPut(pluginId) { LinkedHashMap() }
            val key = "$code|$pkg"
            val previous = map[key]
            if (previous == null || observedAt >= previous.optLong("observedAt", 0L)) {
                map[key] = item
            }
        }
    }

    private fun powerCode(json: JSONObject): String {
        val raw = json.optString("ruleId")
            .ifBlank { json.optString("type") }
            .ifBlank { "event" }
            .lowercase()
            .replace(codePattern, "_")
            .trim('_')
        val base = "power_" + raw.take(64).ifBlank { "event" }
        val state = json.optString("hitState").lowercase().replace(codePattern, "_").trim('_')
        return if (state.isBlank()) base else "${base}_$state".take(80)
    }
}
