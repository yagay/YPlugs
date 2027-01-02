package com.yagay.yplugs.hosted

import android.app.job.JobParameters
import android.app.job.JobService
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.services.hosted.YHostedServices
import org.json.JSONArray
import org.json.JSONObject

/** Executes a scheduled plugin trigger and records it for the active plugin generation. */
class HostedJobService : JobService() {
    companion object {
        const val PREFS = "yplugs_hosted_jobs"
        const val KEY_PENDING = "pending"
        const val TOPIC = "yplugs.job"
        const val EXTRA_PLUGIN = "plugin_id"
        const val EXTRA_ACTION = "action"
        const val EXTRA_TASK = "task_id"

        fun readPending(context: android.content.Context, pluginId: String): List<JSONObject> {
            val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            val out = ArrayList<JSONObject>()
            try {
                val array = JSONArray(prefs.getString(KEY_PENDING, "[]"))
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (item.optString("plugin") == pluginId) out.add(item)
                }
            } catch (_: Exception) { }
            return out
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val pluginId = params.extras.getString(EXTRA_PLUGIN)?.takeIf { it.matches(Regex("[a-z][a-z0-9_-]{0,63}")) }
        val action = params.extras.getString(EXTRA_ACTION)?.takeIf { it.matches(Regex("[a-z][a-z0-9_.-]{0,40}")) } ?: "trigger"
        val taskId = params.extras.getString(EXTRA_TASK).orEmpty().take(80)
        if (pluginId != null) {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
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
        jobFinished(params, false)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
