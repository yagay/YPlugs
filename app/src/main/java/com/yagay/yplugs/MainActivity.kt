package com.yagay.yplugs

import android.os.Bundle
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
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var connected by remember { mutableStateOf(false) }
        var synced by remember { mutableStateOf(false) }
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
        LaunchedEffect(Unit) { task { } }
        BackHandler(selected != null) { selected = null }
        remove?.let { id ->
            YConfirmationDialog(stringResource(R.string.remove_plugin), id, {
                remove = null
                task { host.plugins.uninstall(id) }
            }, { remove = null })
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
            YSettingsGroup(stringResource(R.string.diagnostics)) {
                YSettingAction(stringResource(R.string.export), { export.launch("YPlugs-diagnostic.zip") }, enabled = !busy)
            }
        }
    }
}
