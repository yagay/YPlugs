package com.yagay.yplugs.hosted

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.services.hosted.YHostedServices
import org.json.JSONArray
import org.json.JSONObject

/** Receives explicit notification action PendingIntents from the host-owned notifications. */
class HostedActionReceiver : BroadcastReceiver() {
    companion object {
        const val PREFS = "yplugs_hosted_actions"
        const val KEY_PENDING = "pending"
        const val TOPIC = "yplugs.action"
        const val EXTRA_PLUGIN = "plugin_id"
        const val EXTRA_ACTION = "action"
        const val EXTRA_TASK = "task_id"

        fun readPending(context: Context, pluginId: String): List<JSONObject> {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_PENDING, "[]") ?: "[]"
            val out = ArrayList<JSONObject>()
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (item.optString("plugin") == pluginId) out.add(item)
                }
            } catch (_: Exception) { }
            return out
        }

        fun consume(context: Context, pluginId: String, action: String, taskId: String): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_PENDING, "[]") ?: "[]"
            val remaining = JSONArray()
            var removed = false
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (!removed && item.optString("plugin") == pluginId && item.optString("action") == action
                        && item.optString("taskId") == taskId) {
                        removed = true
                    } else remaining.put(item)
                }
            } catch (_: Exception) { }
            if (removed) prefs.edit().putString(KEY_PENDING, remaining.toString()).apply()
            return removed
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val pluginId = intent?.getStringExtra(EXTRA_PLUGIN)?.takeIf { it.matches(Regex("[a-z][a-z0-9_-]{0,63}")) } ?: return
        val action = intent.getStringExtra(EXTRA_ACTION)?.takeIf { it.matches(Regex("[a-z][a-z0-9_.-]{0,40}")) } ?: return
        val taskId = intent.getStringExtra(EXTRA_TASK).orEmpty().take(80)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pending = try { JSONArray(prefs.getString(KEY_PENDING, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        for (i in 0 until pending.length()) {
            if (next.length() >= 32) break
            pending.optJSONObject(i)?.let { next.put(it) }
        }
        next.put(JSONObject().put("plugin", pluginId).put("action", action).put("taskId", taskId).put("ts", System.currentTimeMillis()))
        prefs.edit().putString(KEY_PENDING, next.toString()).apply()
        val code = "$pluginId.$action".take(80)
        runCatching {
            YCommonAndroid.get().services().require(YHostedServices::class.java).events().publish("yplugs", TOPIC, code)
        }
    }
}
