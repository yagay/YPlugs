package com.yagay.yplugs

import android.app.Application
import com.yagay.common.sdk.YCommon
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import com.yagay.common.hook.modern.YHostedHookService

class ManagerApp : Application() {
    lateinit var plugins: YHostedPluginStore
        private set
    lateinit var hookService: YHostedHookService
        private set
    override fun onCreate() {
        super.onCreate()
        val common = YCommonAndroid.init(this, YCommon.Options("yplugs"))
        plugins = YHostedPluginStore(this, common)
        hookService = YHostedHookService { plugins.hookRules() }
        runCatching { hookService.register() }
            .onFailure { common.log(5, "hosted.service_unavailable", null) }
    }
}
