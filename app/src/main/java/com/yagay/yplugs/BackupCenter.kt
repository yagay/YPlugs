package com.yagay.yplugs

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.lang.reflect.InvocationTargetException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Host-side transport for plugin-owned backup documents; plugins serialize and validate their data. */
object YPlugsBackups {
    const val FORMAT = "yplugins.plugin-backup"
    const val VERSION = 1
    const val MAX_BACKUP_BYTES = 64 * 1024 * 1024

    data class Metadata(
        val pluginId: String,
        val pluginName: String,
        val pluginVersion: String,
        val exportedAt: Long,
        val size: Long,
        val configKeys: Int,
        val hasData: Boolean
    )

    fun exportName(pluginId: String): String = "$pluginId-backup-${stamp()}.json"

    fun backup(plugin: Any?): String {
        if (plugin == null) throw IllegalStateException("plugin is not running")
        val method = plugin.javaClass.methods.firstOrNull {
            it.name == "backupData" && it.parameterCount == 0
        } ?: throw IllegalStateException("plugin does not support backup")
        method.isAccessible = true
        val raw = try {
            method.invoke(plugin) as? String
        } catch (error: Exception) {
            val cause = (error as? InvocationTargetException)?.targetException ?: error
            throw IllegalStateException(cause.message ?: cause.javaClass.simpleName, cause)
        } ?: throw IllegalStateException("plugin returned an empty backup")
        if (raw.isBlank()) throw IllegalStateException("plugin returned an empty backup")
        return raw
    }

    fun wrapForExport(raw: String, pluginId: String, name: String, version: String): String {
        val root = parseEnvelope(raw, pluginId)
        root.put("pluginName", name)
        root.put("pluginVersion", version)
        root.put("exportedAt", System.currentTimeMillis())
        return root.toString(2)
    }

    fun inspect(raw: String, expectedPluginId: String): Metadata {
        val root = parseEnvelope(raw, expectedPluginId)
        val payload = root.getJSONObject("payload")
        val config = payload.optJSONObject("config")
        return Metadata(
            pluginId = root.optString("pluginId", expectedPluginId),
            pluginName = root.optString("pluginName", ""),
            pluginVersion = root.optString("pluginVersion", ""),
            exportedAt = root.optLong("exportedAt", 0L),
            size = raw.toByteArray(Charsets.UTF_8).size.toLong(),
            configKeys = config?.length() ?: 0,
            hasData = payload.optJSONObject("data") != null
        )
    }

    fun restore(plugin: Any?, raw: String): JSONObject {
        if (plugin == null) throw IllegalStateException("plugin is not running")
        val method = plugin.javaClass.methods.firstOrNull {
            it.name == "restoreData" && it.parameterCount == 1 &&
                (it.parameterTypes[0] == String::class.java || it.parameterTypes[0] == CharSequence::class.java)
        } ?: throw IllegalStateException("plugin does not support restore")
        method.isAccessible = true
        val result = try {
            method.invoke(plugin, raw) as? String
        } catch (error: Exception) {
            val cause = (error as? InvocationTargetException)?.targetException ?: error
            throw IllegalStateException(cause.message ?: cause.javaClass.simpleName, cause)
        } ?: throw IllegalStateException("plugin returned an empty restore result")
        val parsed = try {
            JSONObject(result)
        } catch (error: Exception) {
            throw IllegalStateException("invalid restore result", error)
        }
        if (!parsed.optBoolean("ok", false)) {
            throw IllegalStateException(parsed.optString("error", "restore failed"))
        }
        return parsed
    }

    fun readBackup(context: Context, uri: Uri): String {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BACKUP_BYTES) throw IllegalStateException("backup file too large")
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            } ?: throw IllegalStateException("cannot open backup file")
        } catch (error: IllegalStateException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException("cannot read backup file: ${error.message.orEmpty()}", error)
        }
        if (bytes.isEmpty()) throw IllegalStateException("backup file is empty")
        return String(bytes, Charsets.UTF_8)
    }

    fun errorText(error: Throwable, zh: Boolean): String {
        val message = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        if (!zh) return message
        return when {
            message.startsWith("backup belongs to ") ->
                "备份文件属于其他插件（" + message.removePrefix("backup belongs to ") + "）"
            message == "unsupported backup format" -> "不支持的备份文件格式"
            message == "unsupported backup version" -> "不支持的备份版本"
            message == "invalid backup JSON" -> "备份文件不是有效的 JSON"
            message == "backup file is empty" || message == "plugin returned an empty backup" -> "备份文件为空"
            message == "backup file too large" || message == "backup too large" -> "备份文件过大"
            message == "missing backup payload" -> "备份文件缺少数据内容"
            message == "missing config" -> "备份文件缺少插件配置"
            message == "plugin is not running" -> "插件未运行，请先启用插件"
            message == "plugin does not support backup" -> "此插件不支持备份"
            message == "plugin does not support restore" -> "此插件不支持恢复"
            message == "cannot open backup file" || message == "cannot read backup file" ||
                message.startsWith("cannot read backup file:") -> "无法读取备份文件"
            message == "config busy; try again" -> "插件配置正忙，请稍后重试"
            else -> message
        }
    }

    private fun parseEnvelope(raw: String, expectedPluginId: String): JSONObject {
        if (raw.isBlank()) throw IllegalArgumentException("backup file is empty")
        val root = try {
            JSONObject(raw)
        } catch (error: Exception) {
            throw IllegalArgumentException("invalid backup JSON", error)
        }
        if (root.optString("format") != FORMAT) throw IllegalArgumentException("unsupported backup format")
        if (root.optInt("version", 0) != VERSION) throw IllegalArgumentException("unsupported backup version")
        val id = root.optString("pluginId", "")
        if (id != expectedPluginId) {
            throw IllegalArgumentException("backup belongs to ${id.ifBlank { "another plugin" }}")
        }
        if (root.optJSONObject("payload") == null) throw IllegalArgumentException("missing backup payload")
        return root
    }

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
