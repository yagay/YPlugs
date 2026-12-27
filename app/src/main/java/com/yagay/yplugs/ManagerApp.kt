package com.yagay.yplugs

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import com.yagay.common.sdk.YCommon
import com.yagay.common.sdk.YCommonAndroid
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ManagerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        YCommonAndroid.init(this, YCommon.Options("yplugs"))
        ManagerLog.event("manager.start")
    }
}

internal object ManagerLog {
    fun event(message: String, error: Throwable? = null) {
        // Only host-defined event IDs and validated plugin IDs; no page contents, URIs or credentials.
        val safe = message.take(160)
        // Store exception type only: remote errors may contain sensitive payloads.
        val summary = if (error == null) safe else "$safe error=${error.javaClass.simpleName}"
        runCatching { YCommonAndroid.get().log(if (error == null) 4 else 6, summary, null) }
            .onFailure { Log.e("YPlugs", summary) }
    }

    fun export(context: Context, destination: Uri, count: Int) {
        event("diagnostics.export")
        val common = YCommonAndroid.get()
        val flushed = common.flushLogs(3000)
        val output = context.contentResolver.openOutputStream(destination, "wt") ?: error("Cannot open destination")
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manager.txt"))
            zip.write(("YPlugs 1.0.0\nSDK: 1.0.0-rc.2\nAndroid API: ${Build.VERSION.SDK_INT}\n" +
                "Discovered plugins: $count\nLog flush: $flushed\n${common.diagnostics()}\n").toByteArray())
            zip.closeEntry()
            val dir = File(context.filesDir, "ycommon/logs")
            val root = dir.canonicalFile
            var total = 0L
            dir.walkTopDown().maxDepth(3).filter { it.isFile }.take(32).forEach { file ->
                if (!file.canonicalFile.toPath().startsWith(root.toPath()) || file.length() > 4L*1024*1024 ||
                    total + file.length() > 16L*1024*1024) return@forEach
                zip.putNextEntry(ZipEntry("common/" + file.relativeTo(dir).invariantSeparatorsPath))
                file.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (total < 16L*1024*1024) {
                        val n = input.read(buffer, 0, minOf(buffer.size.toLong(), 16L*1024*1024-total).toInt())
                        if (n < 0) break
                        zip.write(buffer, 0, n)
                        total += n
                    }
                }
                zip.closeEntry()
            }
        }
    }
}
