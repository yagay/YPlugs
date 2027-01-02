package com.yagay.yplugs.hosted

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.services.hosted.YHostedServices
import org.json.JSONArray
import org.json.JSONObject

/** System lifecycle and package-change notifications for hosted plugins. */
class HostedSystemReceiver : BroadcastReceiver() {
    companion object {
        const val PREFS = "yplugs_hosted_system"
        const val KEY_PENDING = "pending"
        const val TOPIC = "yplugs.system"
    }

    private fun eventFor(action: String?): String? = when (action) {
        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> "boot"
        Intent.ACTION_USER_PRESENT -> "user_present"
        Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_INSTALL -> "package_added"
        Intent.ACTION_PACKAGE_REPLACED -> "package_replaced"
        Intent.ACTION_PACKAGE_REMOVED, Intent.ACTION_PACKAGE_FULLY_REMOVED -> "package_removed"
        else -> null
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val event = eventFor(intent?.action) ?: return
        val pkg = intent?.data?.schemeSpecificPart?.takeIf { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,126}")) }.orEmpty()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pending = try { JSONArray(prefs.getString(KEY_PENDING, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        for (i in 0 until pending.length()) {
            if (next.length() >= 32) break
            pending.optJSONObject(i)?.let { next.put(it) }
        }
        next.put(JSONObject().put("event", event).put("pkg", pkg).put("ts", System.currentTimeMillis()))
        prefs.edit().putString(KEY_PENDING, next.toString()).apply()
        runCatching {
            YCommonAndroid.get().services().require(YHostedServices::class.java).events().publish("yplugs", TOPIC, event)
        }
    }
}
