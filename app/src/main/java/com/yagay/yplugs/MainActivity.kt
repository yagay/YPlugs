package com.yagay.yplugs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.hook.CommonRootCommand
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)) {
                Surface(Modifier.fillMaxSize()) { Manager() }
            }
        }
    }

    @Composable
    private fun Manager() {
        val ctx = LocalContext.current
        val zh = ctx.resources.configuration.locales[0].language == "zh"
        fun s(en: String, cn: String) = if (zh) cn else en
        val manager = remember { ExtensionManager(applicationContext) }
        val scope = rememberCoroutineScope()
        var installed by remember { mutableStateOf(emptyList<ExtensionInfo>()) }
        var selected by remember { mutableStateOf<ExtensionInfo?>(null) }
        var page by remember { mutableStateOf<ExtensionPage?>(null) }
        var staged by remember { mutableStateOf<StagedExtension?>(null) }
        var status by remember { mutableStateOf<String?>(null) }
        var root by remember { mutableStateOf<String?>(null) }
        var revision by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        var tab by remember { mutableIntStateOf(0) }
        var query by remember { mutableStateOf("") }
        var toDelete by remember { mutableStateOf<ExtensionInfo?>(null) }

        fun refresh() {
            revision++
            loading = true
            selected = null
            page = null
        }
        fun failure(error: Throwable) {
            ManagerLog.event("manager.operation_failed", error)
            status = s("Operation failed", "操作失败") + ": " + error.javaClass.simpleName +
                (error.message?.take(140)?.let { " · $it" } ?: "")
        }
        fun task(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            status = null
            scope.launch {
                try { block() }
                catch (e: TimeoutCancellationException) { failure(e) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure(e) }
                finally { busy = false }
            }
        }
        val systemAction = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            staged?.apk?.delete()
            staged = null
            ManagerLog.event("package.system_result ${it.resultCode}")
            status = s("Package operation ended. Installed status is refreshed from Android.", "系统操作结束，安装状态以 Android 扫描结果为准。")
            refresh()
        }
        val allowSources = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            status = s("Return to Install to confirm the operation.", "请返回安装按钮确认操作。")
        }
        val chooseApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) task {
                staged?.apk?.delete()
                staged = null
                staged = withContext(Dispatchers.IO) { manager.stage(uri) }
            }
        }
        val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) task {
                withContext(Dispatchers.IO) { ManagerLog.export(applicationContext, uri, installed.size) }
                status = s("Diagnostic ZIP saved.", "诊断 ZIP 已保存。")
            }
        }
        LifecycleResumeEffect(Unit) {
            refresh()
            onPauseOrDispose { }
        }
        DisposableEffect(Unit) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                    ManagerLog.event("package.changed")
                    refresh()
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(this@MainActivity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose { unregisterReceiver(receiver) }
        }
        LaunchedEffect(revision) {
            try {
                installed = withContext(Dispatchers.IO) { manager.scan() }
                ManagerLog.event("discovery.complete count=${installed.size}")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { installed = emptyList(); failure(e) }
            finally { loading = false }
        }
        fun open(plugin: ExtensionInfo) = task {
            val startRevision = revision
            val current = withContext(Dispatchers.IO) {
                manager.scan().singleOrNull { it == plugin && it.enabled }
            } ?: error("Plugin changed or disabled")
            val remote = try { ExtensionPageClient.fetch(applicationContext, current) }
                catch (e: TimeoutCancellationException) {
                    withContext(Dispatchers.IO) { manager.setEnabled(current, false) }
                    refresh()
                    ManagerLog.event("plugin.timeout_disabled ${current.id}")
                    throw IllegalStateException("Plugin timed out and was disabled", e)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    withContext(Dispatchers.IO) { manager.setEnabled(current, false) }
                    refresh()
                    ManagerLog.event("plugin.failure_disabled ${current.id}", e)
                    throw IllegalStateException("Plugin failed and was disabled", e)
                }
            if (startRevision == revision && withContext(Dispatchers.IO) { manager.scan().any { it == current } }) {
                selected = current
                page = remote
                ManagerLog.event("plugin.page_open ${current.id}")
            }
        }

        BackHandler(page != null || tab != 0) {
            if (page != null) { selected = null; page = null } else tab = 0
        }
        toDelete?.let { plugin ->
            AlertDialog(onDismissRequest = { toDelete = null },
                title = { Text(s("Uninstall plugin?", "卸载插件？")) },
                text = { Text(plugin.label + "\n" + s("Android will ask you to confirm.", "Android 将再次确认。")) },
                confirmButton = {
                    TextButton(onClick = {
                        toDelete = null
                        task {
                            val intent = withContext(Dispatchers.IO) { manager.uninstallIntent(plugin) }
                            ManagerLog.event("plugin.uninstall_requested ${plugin.id}")
                            systemAction.launch(intent)
                        }
                    }) { Text(s("Uninstall", "卸载")) }
                },
                dismissButton = { TextButton(onClick = { toDelete = null }) { Text(s("Cancel", "取消")) } })
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                NavigationBar {
                    listOf(s("Plugins", "插件"), s("Permissions", "权限"), s("Settings", "设置")).forEachIndexed { i, label ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i; selected = null; page = null },
                            icon = { Text(listOf("▦", "✓", "⚙")[i]) }, label = { Text(label) })
                    }
                }
            }
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text(if (page != null) page!!.title else "YPlugs", style = MaterialTheme.typography.headlineLarge)
                    if (page == null) Text(s("Plugin manager", "插件管理器"), style = MaterialTheme.typography.bodyMedium)
                }
                if (busy || loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                status?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.primary) } }
                val activePage = page
                val activePlugin = selected
                if (activePage != null && activePlugin != null) {
                    item {
                        Panel(activePlugin.label) {
                            Text(activePage.body)
                            if (activePage.hostAction == Protocol.ACTION_EXPORT_DIAGNOSTICS) {
                                Button(enabled = !busy, onClick = {
                                    task {
                                        check(withContext(Dispatchers.IO) { manager.scan().any { it == activePlugin && it.enabled } })
                                        export.launch("YPlugs-diagnostic.zip")
                                    }
                                }) { Text(s("Export host diagnostics", "导出宿主日志")) }
                            }
                            OutlinedButton(onClick = { page = null; selected = null }) { Text(s("Back", "返回")) }
                        }
                    }
                } else if (tab == 0) {
                    item {
                        Panel(s("Installed plugins", "已安装插件")) {
                            Text(s("${installed.size} compatible · ${installed.count { it.enabled }} enabled",
                                "${installed.size} 个兼容插件 · ${installed.count { it.enabled }} 个已启用"))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !busy, onClick = { chooseApk.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }) {
                                    Text(s("Install / update APK", "安装 / 更新 APK"))
                                }
                                OutlinedButton(enabled = !busy, onClick = { refresh() }) { Text(s("Refresh", "刷新")) }
                            }
                        }
                    }
                    staged?.let { candidate -> item {
                        Panel(s("Confirm installation", "确认安装")) {
                            Text(candidate.id + " · " + candidate.version)
                            Text(candidate.packageName, style = MaterialTheme.typography.bodySmall)
                            Button(enabled = !busy, onClick = {
                                task {
                                    if (!packageManager.canRequestPackageInstalls()) {
                                        allowSources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                                    } else {
                                        val intent = withContext(Dispatchers.IO) { manager.installIntent(candidate) }
                                        ManagerLog.event("plugin.install_requested ${candidate.id}")
                                        systemAction.launch(intent)
                                    }
                                }
                            }) { Text(s("Continue", "继续")) }
                            OutlinedButton(enabled = !busy, onClick = { candidate.apk.delete(); staged = null }) { Text(s("Cancel", "取消")) }
                        }
                    } }
                    item {
                        OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text(s("Search plugins", "搜索插件")) }, singleLine = true)
                    }
                    if (!loading && installed.isEmpty()) item {
                        Text(s("No compatible plugins installed. Install a signed YPlugs plugin APK to begin.",
                            "尚无兼容插件，请安装符合 YPlugs 协议且签名匹配的插件 APK。"))
                    }
                    items(installed.filter { "${it.label} ${it.id} ${it.packageName}".contains(query, ignoreCase = true) }, key = { it.packageName }) { plugin ->
                        Panel(plugin.label) {
                            Text("${plugin.id} · ${plugin.version} (${plugin.versionCode})", style = MaterialTheme.typography.bodyMedium)
                            Text(plugin.packageName, style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if (plugin.enabled) s("Enabled", "已启用") else s("Disabled", "已禁用"))
                                Switch(checked = plugin.enabled, enabled = !busy && !loading, onCheckedChange = { enabled ->
                                    task { withContext(Dispatchers.IO) { manager.setEnabled(plugin, enabled) }; refresh() }
                                })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = plugin.enabled && !busy && !loading, onClick = { open(plugin) }) { Text(s("Open", "打开")) }
                                OutlinedButton(enabled = !busy && !loading, onClick = { toDelete = plugin }) { Text(s("Uninstall", "卸载")) }
                            }
                        }
                    }
                } else if (tab == 1) {
                    item {
                        Panel(s("Installation permission", "安装权限")) {
                            Text(if (packageManager.canRequestPackageInstalls()) s("Granted", "已授权") else s("Not granted", "未授权"))
                            OutlinedButton(enabled = !busy, onClick = { task { allowSources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } }) {
                                Text(s("Open Android settings", "打开系统设置"))
                            }
                        }
                    }
                    item {
                        Panel("Root") {
                            Text(root ?: s("Not checked. Check explicitly to request Root for YPlugs.", "未检测。点击检测后由 YPlugs 请求 Root。"))
                            OutlinedButton(enabled = !busy, onClick = {
                                task {
                                    val result = withContext(Dispatchers.IO) { CommonRootCommand.run("id -u", 10, 128, false) }
                                    root = if (result.ok() && result.output().trim() == "0") s("Verified", "已验证")
                                        else s("Not verified", "未验证") + " · " + result.status()
                                    ManagerLog.event("root.probe ${result.status().name}")
                                }
                            }) { Text(s("Check Root", "检测 Root")) }
                        }
                    }
                    item { Text(s("Other system privileges are not requested until a real, authorised capability adapter exists. Plugins cannot inherit Android permissions or execute arbitrary Root commands.",
                        "其他系统权限须有真实授权适配器后才接入。插件不能直接继承 Android 权限，也不能任意执行 Root 指令。")) }
                } else {
                    item {
                        Panel(s("Diagnostics", "诊断日志")) {
                            Text("YCommon 1.0.0-rc.2")
                            Text(YCommonAndroid.get().state().name, style = MaterialTheme.typography.bodySmall)
                            Button(enabled = !busy, onClick = { export.launch("YPlugs-diagnostic.zip") }) { Text(s("Export ZIP", "导出 ZIP")) }
                        }
                    }
                    item {
                        Panel(s("About", "关于")) {
                            Text("YPlugs 1.0.0 · " + packageName)
                            Text(s("YPlugs manages independently installed plugins. No business plugins are built into this APK.",
                                "YPlugs 管理独立安装的插件，本 APK 不内置任何业务插件。"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
