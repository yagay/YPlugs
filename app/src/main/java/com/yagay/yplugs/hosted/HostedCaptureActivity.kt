package com.yagay.yplugs.hosted

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.yagay.yplugs.MainActivity
import org.json.JSONArray
import org.json.JSONObject

/** Transparent share/view capture surface that forwards URLs to YDownload. */
class HostedCaptureActivity : Activity() {
    companion object {
        const val PREFS = "yplugs_hosted_capture"
        const val KEY_PENDING = "pending"
        private val URL = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val captured = LinkedHashSet<String>()
        val intent = intent
        if (intent != null) {
            when (intent.action) {
                Intent.ACTION_VIEW -> {
                    val data = intent.data?.toString()
                    if (data != null && URL.matches(data)) captured.add(data)
                }
                Intent.ACTION_SEND -> {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    if (text != null) URL.findAll(text).forEach { captured.add(it.value.take(4096)) }
                    val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    if (uri != null && URL.matches(uri.toString())) captured.add(uri.toString())
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    val uris = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                    for (uri in uris) if (URL.matches(uri.toString())) captured.add(uri.toString())
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    if (text != null) URL.findAll(text).forEach { captured.add(it.value.take(4096)) }
                }
            }
        }
        if (captured.isNotEmpty()) {
            val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val pending = try { JSONArray(prefs.getString(KEY_PENDING, "[]")) } catch (_: Exception) { JSONArray() }
            val next = JSONArray()
            for (i in 0 until pending.length()) {
                if (next.length() >= 32) break
                pending.optJSONObject(i)?.let { next.put(it) }
            }
            for (url in captured.take(8)) {
                next.put(JSONObject().put("url", url).put("ts", System.currentTimeMillis()))
            }
            prefs.edit().putString(KEY_PENDING, next.toString()).apply()
        }
        val target = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("plugin_id", "ydownload")
            .putExtra("page", "capture")
        runCatching { startActivity(target) }
        finish()
    }
}
