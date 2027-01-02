package com.yagay.yplugs

import android.content.Context
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.services.hosted.YHostedServices
import com.yagay.hook.CommonRootCommand
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Central reader/exporter for per-plugin runtime logs and host-level LSPosed/root logs. */
object YPlugsLogs {
    private const val DIR = "plugin-logs"
    private const val ROOT_LIMIT = 512 * 1024

    data class Info(val size: Long, val modified: Long)

    fun pluginFile(context: Context, pluginId: String): File =
        File(File(context.filesDir, DIR), "$pluginId.log")

    fun info(context: Context, pluginId: String): Info {
        val file = pluginFile(context, pluginId)
        return if (file.isFile) Info(file.length(), file.lastModified()) else Info(0L, 0L)
    }

    fun read(context: Context, pluginId: String, maxBytes: Int = 1024 * 1024): String {
        val file = pluginFile(context, pluginId)
        if (!file.isFile) return ""
        return try {
            val length = file.length()
            if (length <= maxBytes) file.readText(Charsets.UTF_8)
            else {
                val bytes = file.readBytes()
                String(bytes, bytes.size - maxBytes, maxBytes, Charsets.UTF_8)
            }
        } catch (_: Exception) { "" }
    }

    fun clear(context: Context, pluginId: String): Boolean {
        val file = pluginFile(context, pluginId)
        return try { file.delete() || !file.exists() } catch (_: Exception) { false }
    }

    fun pluginExportName(pluginId: String): String = "$pluginId-logs-${stamp()}.log"

    fun rootExportName(kind: String): String = "YPlugs-$kind-logs-${stamp()}.log"

    fun pluginLogContent(
        context: Context,
        pluginId: String,
        name: String,
        version: String,
        services: YHostedServices,
        zh: Boolean,
        snapshot: String = ""
    ): String {
        val body = read(context, pluginId, 32 * 1024 * 1024)
        val lsposed = readRootLogs(services, "lsposed", zh)
        val root = readRootLogs(services, "root", zh)
        return buildString {
            appendLine("YPlugs plugin complete log")
            appendLine("plugin: $name ($pluginId)")
            appendLine("version: $version")
            appendLine("exportedAt: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine()
            appendLine("========== Plugin runtime log ==========")
            append(if (body.isBlank()) "(no logs recorded yet)\n" else body)
            appendLine()
            appendLine("========== Plugin diagnostic snapshot ==========")
            appendLine(snapshot.ifBlank { "(plugin is not running or did not provide a diagnostic snapshot)" })
            appendLine()
            appendLine("========== LSPosed logs ==========")
            appendLine(lsposed)
            appendLine()
            appendLine("========== Root logs ==========")
            appendLine(root)
        }
    }

    fun diagnosticSnapshot(plugin: Any?): String {
        if (plugin == null) return ""
        return try {
            val method = plugin.javaClass.methods.firstOrNull {
                it.name == "diagnosticSnapshot" && it.parameterCount == 0
            } ?: return ""
            method.isAccessible = true
            (method.invoke(plugin) as? String).orEmpty()
        } catch (error: Exception) {
            val cause = (error as? InvocationTargetException)?.targetException ?: error
            "snapshot unavailable: ${cause.javaClass.simpleName}: ${cause.message.orEmpty()}"
        }
    }

    fun hostLogPreview(): String {
        val text = runCatching {
            YCommonAndroid.get().collectLogTails().values.joinToString("\n\n")
        }.getOrDefault("")
        return if (text.length <= 256 * 1024) text else text.takeLast(256 * 1024)
    }

    fun hostLogContent(context: Context, services: YHostedServices, zh: Boolean): String {
        runCatching { YCommonAndroid.get().flushLogs(1000) }
        val tails = runCatching { YCommonAndroid.get().collectLogTails().values }.getOrDefault(emptyList())
        val diagnostics = runCatching { YCommonAndroid.get().diagnostics().toString() }.getOrDefault("")
        val lsposed = readRootLogs(services, "lsposed", zh)
        val root = readRootLogs(services, "root", zh)
        return buildString {
            appendLine("YPlugs host complete log")
            appendLine("exportedAt: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine()
            appendLine("========== Host runtime logs ==========")
            appendLine(if (tails.isEmpty()) "(no host logs recorded yet)" else tails.joinToString("\n\n"))
            appendLine()
            appendLine("========== Host diagnostics ==========")
            appendLine(diagnostics.ifBlank { "(unavailable)" })
            appendLine()
            appendLine("========== LSPosed logs ==========")
            appendLine(lsposed)
            appendLine()
            appendLine("========== Root logs ==========")
            appendLine(root)
        }
    }

    fun readRootLogs(services: YHostedServices, kind: String, zh: Boolean): String {
        if (services.permissions().root() != "authorized") {
            runCatching { services.probeRootExplicitly() }
        }
        if (services.permissions().root() != "authorized") {
            return if (zh) "Root 未授权，无法读取 LSPosed/Root 日志" else "Root not authorized; cannot read LSPosed/root logs"
        }
        return when (kind) {
            "lsposed" -> runRoot(lsposedCommand())
            "root" -> runRoot(rootCommand())
            else -> runRoot(lsposedCommand()) + "\n\n" + runRoot(rootCommand())
        }
    }

    private fun runRoot(command: String): String {
        val result = try {
            CommonRootCommand.run(command, 15, ROOT_LIMIT, false)
        } catch (error: Exception) {
            return "root command failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
        }
        return if (result.ok()) result.output().ifBlank { "(no output)" }
        else "root command failed: ${result.status()}\n${result.output()}".trim()
    }

    private fun lsposedCommand(): String = """
        echo '=== LSPosed paths ==='
        ls -ld /data/adb/lspd /data/adb/lspd/log /data/adb/modules 2>/dev/null || true
        echo
        echo '=== LSPosed log files (newest first) ==='
        ls -t /data/adb/lspd/log/*.log /data/adb/lspd/log/old/*.log 2>/dev/null | head -n 4 | while IFS= read -r f; do
          [ -f "${'$'}f" ] || continue
          echo
          echo "=== ${'$'}f ==="
          tail -n 300 "${'$'}f"
        done
        echo
        echo '=== logcat LSPosed / Xposed ==='
        logcat -d -t 800 -v threadtime 2>/dev/null | grep -iE 'lsposed|xposed' | tail -n 600 || true
    """.trimIndent()

    private fun rootCommand(): String = """
        echo '=== root identity ==='
        id 2>&1 || true
        echo
        echo '=== logcat root / modules / plugins ==='
        logcat -d -t 1000 -v threadtime 2>/dev/null | grep -iE 'lsposed|xposed|magisk|kernelsu|ksu|apatch|superuser|YPlugs|YDiag|YGuard|YNfc|YNotify|YPower|YEntry|YFloat|YDownload|YFiles|YTask' | tail -n 800 || true
        echo
        echo '=== logcat tail ==='
        logcat -d -t 300 -v threadtime 2>/dev/null | tail -n 300 || true
        echo
        echo '=== dmesg tail ==='
        dmesg 2>/dev/null | tail -n 300 || true
        echo
        echo '=== root manager logs (newest first) ==='
        ls -t /cache/magisk.log /data/adb/magisk.log /data/adb/ksud.log /data/adb/ksu/log/*.log /data/adb/ksu/log/modules_info /data/adb/ap/log/*.log /data/adb/modules/*/log*.txt 2>/dev/null | head -n 4 | while IFS= read -r f; do
          [ -f "${'$'}f" ] || continue
          echo
          echo "=== ${'$'}f ==="
          tail -n 300 "${'$'}f"
        done
    """.trimIndent()

    fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun formatTime(ms: Long): String =
        if (ms <= 0L) "" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
