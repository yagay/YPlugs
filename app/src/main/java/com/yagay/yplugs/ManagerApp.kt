package com.yagay.yplugs

import android.app.Application
import com.yagay.common.sdk.AndroidCrashCapture
import com.yagay.common.sdk.concurrent.YTaskScope
import com.yagay.common.services.hosted.YHostedServices
import com.yagay.common.sdk.YCommon
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import com.yagay.common.hook.modern.YHostedHookService
import com.yagay.common.sdk.plugin.hosted.YHostedTargetContext
import com.yagay.yplugs.capability.HostCapabilityBridge
import com.yagay.yplugs.capability.YPlugsOcrEngine
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicBoolean

class ManagerApp : Application() {
    private val operationLock = Any()
    private val startup = YTaskScope("yplugs-startup", 1, 2)
    private val refreshPending = AtomicBoolean(false)
    private val refreshScheduled = AtomicBoolean(false)
    lateinit var services: YHostedServices
        private set
    lateinit var plugins: YHostedPluginStore
        private set
    lateinit var hookService: YHostedHookService
        private set
    lateinit var capabilities: HostCapabilityBridge
        private set

    fun <T> pluginOperation(action: () -> T): T = synchronized(operationLock, action)

    fun publishPluginState(): Boolean = pluginOperation { hookService.publish() }

    private fun schedulePublish(common: YCommon) {
        refreshPending.set(true)
        if (!refreshScheduled.compareAndSet(false, true)) return
        runCatching {
            startup.submit(Callable {
                try {
                    while (refreshPending.getAndSet(false)) {
                        if (hookService.connected() && !publishPluginState()) common.log(5, "hosted.target.publish_failed", null)
                    }
                } finally {
                    refreshScheduled.set(false)
                    if (refreshPending.get()) schedulePublish(common)
                }
                null
            })
        }.onFailure {
            refreshScheduled.set(false)
            common.log(5, "hosted.target.refresh_unavailable", null)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val common = YCommonAndroid.init(this, YCommon.Options("yplugs")
            .module(YHostedServices.module(this)).module(AndroidCrashCapture()))
        services = common.services().require(YHostedServices::class.java)
        plugins = YHostedPluginStore(this, common, BuildConfig.YCOMMON_SDK_VERSION)
        hookService = YHostedHookService({ plugins.hookRules() }, { plugins.targetPayloads() })
        capabilities = HostCapabilityBridge(this, common, services, plugins)
        capabilities.ocrEngine = { bytes -> YPlugsOcrEngine.recognize(bytes) }
        capabilities.start()
        HostStatusCenter.start(this, common, services, plugins, hookService)
        services.events().subscribe(YHostedTargetContext.REFRESH_TOPIC) {
            schedulePublish(common)
        }
        runCatching { hookService.register() }
            .onFailure { common.log(5, "hosted.service_unavailable", null) }
        startup.submit(Callable {
            pluginOperation {
                val cleaned = plugins.cleanupOrphans()
                if (cleaned > 0) common.log(4, "hosted.orphans_cleaned $cleaned", null)
                plugins.restoreEnabled()
            }
            schedulePublish(common)
            null
        })
    }
}
