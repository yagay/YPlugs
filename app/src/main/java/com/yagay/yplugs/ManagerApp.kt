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

class ManagerApp : Application() {
    private val startup = YTaskScope("yplugs-startup", 1, 2)
    lateinit var services: YHostedServices
        private set
    lateinit var plugins: YHostedPluginStore
        private set
    lateinit var hookService: YHostedHookService
        private set
    override fun onCreate() {
        super.onCreate()
        val common = YCommonAndroid.init(this, YCommon.Options("yplugs")
            .module(YHostedServices.module(this)).module(AndroidCrashCapture()))
        services = common.services().require(YHostedServices::class.java)
        plugins = YHostedPluginStore(this, common, BuildConfig.YCOMMON_SDK_VERSION)
        hookService = YHostedHookService({ plugins.hookRules() }, { plugins.targetPayloads() })
        services.events().subscribe(YHostedTargetContext.REFRESH_TOPIC) {
            runCatching {
                startup.submit {
                    if (!hookService.publish()) common.log(5, "hosted.target.publish_failed", null)
                    null
                }
            }.onFailure { common.log(5, "hosted.target.refresh_unavailable", null) }
        }
        runCatching { hookService.register() }
            .onFailure { common.log(5, "hosted.service_unavailable", null) }
        startup.submit { plugins.restoreEnabled(); hookService.publish(); null }
    }
}
