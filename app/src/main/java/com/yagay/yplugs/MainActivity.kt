package com.yagay.yplugs

import android.os.Bundle
import android.content.Context
import android.Manifest
import android.os.Build
import com.yagay.common.sdk.locale.YLocaleManager
import com.yagay.common.sdk.locale.YLocalePolicy
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.yagay.common.compose.*
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.sdk.diagnostic.YDiagnosticArchive
import com.yagay.common.sdk.diagnostic.YPerformance
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YLocaleManager(newBase).wrap(newBase))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { YCommonTheme { YSafeScreen { Manager() } } }
    }

    @Composable private fun Manager() {
        val host = application as ManagerApp
        val scope = rememberCoroutineScope()
        var plugins by remember { mutableStateOf(emptyList<YHostedPluginStore.State>()) }
        var selected by remember { mutableStateOf<String?>(null) }
        var remove by remember { mutableStateOf<String?>(null) }
        var rollback by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var connected by remember { mutableStateOf(false) }
        var synced by remember { mutableStateOf(false) }
        var permissions by remember { mutableStateOf(host.services.permissions()) }
        val locale = remember { YLocaleManager(this) }
        fun task(action: () -> Unit) {
            if (busy) return
            busy = true
            message = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        try { action() }
                        finally {
                            val current = host.plugins.list()
                            val published = host.hookService.publish()
                            withContext(Dispatchers.Main) {
                                plugins = current
                                connected = host.hookService.connected()
                                synced = published
                                permissions = host.services.permissions()
                            }
                        }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) {
                    message = e.javaClass.simpleName + ": " + (e.message ?: "")
                    YCommonAndroid.get().log(5, "hosted.ui.operation_failed", null)
                } finally { busy = false }
            }
        }
        val install = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) task { host.plugins.install(uri) }
        }
        val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) task {
                val out = contentResolver.openOutputStream(uri) ?: error("Cannot open destination")
                YDiagnosticArchive.write(out, YCommonAndroid.get(), YPerformance(64), 3000, null, filesDir.toPath())
            }
        }
        val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            permissions = host.services.permissions()
        }
        fun openPermission(capability: String) {
            try { startActivity(host.services.settings(capability)) }
            catch (e: Exception) { message = e.javaClass.simpleName }
        }
        LaunchedEffect(Unit) { task { host.plugins.restoreEnabled() } }
        BackHandler(selected != null) { selected = null }
        remove?.let { id ->
            YConfirmationDialog(stringResource(R.string.remove_plugin), id, {
                remove = null
                task { host.plugins.uninstall(id) }
            }, { remove = null })
        }
        rollback?.let { id ->
            YConfirmationDialog(stringResource(R.string.rollback_plugin), id, {
                rollback = null
                task { host.plugins.rollback(id) }
            }, { rollback = null })
        }
        if (selected != null) {
            val id = selected!!
            Column(Modifier.fillMaxSize()) {
                YSettingAction(stringResource(R.string.back), { selected = null }, id)
                key(id) {
                    AndroidView(factory = { ctx ->
                        try { host.plugins.createPage(id, ctx) }
                        catch (failure: Throwable) {
                            if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                            YCommonAndroid.get().log(6, "hosted.page_failed " + id, null)
                            TextView(ctx).apply { text = getString(R.string.page_error) }
                        }
                    }, modifier = Modifier.weight(1f).fillMaxWidth())
                }
            }
            return
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text("YPlugs", style = MaterialTheme.typography.headlineLarge)
            if (busy) YProgress()
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            YSettingsGroup(stringResource(R.string.plugins)) {
                YSettingAction(stringResource(R.string.install_plugin),
                    { install.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) },
                    stringResource(R.string.install_note), !busy)
                YSettingAction(stringResource(R.string.refresh), { task { } }, enabled = !busy)
                for (item in plugins) {
                    val d = item.descriptor()
                    YSettingSwitch(d.name(), item.enabled(), { enable ->
                        task { if (enable) host.plugins.start(d.id()) else host.plugins.stop(d.id()) }
                    }, d.version() + " · " + item.status(), !busy && item.status() != "restart_required")
                    YSettingAction(stringResource(R.string.open_plugin), { selected = d.id() }, enabled = item.enabled() && !busy)
                    if (host.plugins.canRollback(d.id())) YSettingAction(stringResource(R.string.rollback_plugin), { rollback = d.id() }, enabled = !busy)
                    YSettingAction(stringResource(R.string.remove_plugin), { remove = d.id() }, enabled = !busy)
                }
            }
            HorizontalDivider()
            YSettingsGroup("LSPosed") {
                Text(if (connected) stringResource(R.string.connected) else stringResource(R.string.disconnected))
                Text(if (synced) stringResource(R.string.synced) else stringResource(R.string.not_synced))
                YSettingAction(stringResource(R.string.scope_request), {
                    task { check(host.hookService.requestScope()) { "No service or requested target" } }
                }, stringResource(R.string.scope_note), connected && !busy)
            }
            HorizontalDivider()
            YSettingsGroup(stringResource(R.string.permissions)) {
                YSettingAction("Root", { task { host.services.probeRootExplicitly() } }, permissions.root(), !busy)
                YSettingAction("Shizuku", {
                    if (!host.services.requestShizukuExplicitly(101)) message = getString(R.string.unavailable)
                    permissions = host.services.permissions()
                }, permissions.shizuku().name, !busy)
                YSettingAction(stringResource(R.string.accessibility), { openPermission("accessibility") },
                    stringResource(if (permissions.accessibility()) R.string.granted else R.string.not_granted))
                YSettingAction(stringResource(R.string.overlay), { openPermission("overlay") },
                    stringResource(if (permissions.overlay()) R.string.granted else R.string.not_granted))
                YSettingAction(stringResource(R.string.notification_listener), { openPermission("notification_listener") })
                if (Build.VERSION.SDK_INT >= 33) YSettingAction(stringResource(R.string.notifications),
                    { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    stringResource(if (permissions.notifications()) R.string.granted else R.string.not_granted))
                YSettingAction(stringResource(R.string.refresh), { task { } }, enabled = !busy)
            }
            HorizontalDivider()
            YSettingsGroup(stringResource(R.string.language)) {
                for (choice in listOf(YLocalePolicy.SYSTEM, "zh-Hans", "zh-Hant", "en")) {
                    val label = if (choice == YLocalePolicy.SYSTEM) stringResource(R.string.system_language)
                        else YLocalePolicy.displayName(choice, java.util.Locale.forLanguageTag(choice))
                    YSettingAction(label, { locale.setLocalChoice(choice); recreate() },
                        if (locale.effectiveChoice() == choice) "✓" else null)
                }
            }
            HorizontalDivider()
            YSettingsGroup(stringResource(R.string.diagnostics)) {
                YSettingAction(stringResource(R.string.export), { export.launch("YPlugs-diagnostic.zip") }, enabled = !busy)
            }
        }
    }
}
