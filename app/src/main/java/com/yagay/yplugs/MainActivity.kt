package com.yagay.yplugs

import android.os.Bundle
import android.content.Context
import android.Manifest
import android.os.Build
import com.yagay.common.sdk.locale.YLocaleManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.yagay.common.YHostedViews
import androidx.compose.ui.res.stringResource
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
        setContent { YCommonAppTheme { Manager() } }
    }

    @Composable private fun Manager() {
        val host = application as ManagerApp
        val scope = rememberCoroutineScope()
        var plugins by remember { mutableStateOf(emptyList<YHostedPluginStore.State>()) }
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        var page by rememberSaveable { mutableStateOf("home") }
        var query by rememberSaveable { mutableStateOf("") }
        var grants by remember { mutableStateOf(emptyMap<String, Set<String>>()) }
        var rollbackIds by remember { mutableStateOf(emptySet<String>()) }
        var notificationAccess by remember { mutableStateOf(host.services.notificationListenerAuthorized()) }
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
                        try { host.pluginOperation(action) }
                        finally {
                            val current = host.plugins.list()
                            val published = host.publishPluginState()
                            val currentGrants = current.associate { item ->
                                item.descriptor().id().let { it to host.plugins.grantedCapabilities(it) }
                            }
                            val rollbackAvailable = current.filter { host.plugins.canRollback(it.descriptor().id()) }.map { it.descriptor().id() }.toSet()
                            withContext(Dispatchers.Main) {
                                plugins = current
                                grants = currentGrants
                                connected = host.hookService.connected()
                                synced = published
                                permissions = host.services.permissions()
                                rollbackIds = rollbackAvailable
                                notificationAccess = host.services.notificationListenerAuthorized()
                            }
                        }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) {
                    message = e.javaClass.simpleName + ": " + (e.message ?: "")
                    YCommonAndroid.get().log(5, "hosted.ui.operation_failed", null)
                } catch (e: LinkageError) {
                    message = e.javaClass.simpleName + ": " + (e.message ?: "")
                    YCommonAndroid.get().log(6, "hosted.ui.linkage_failed", null)
                } finally { busy = false }
            }
        }
        val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            host.services.documents().completeTree(uri)
        }
        DisposableEffect(host,treePicker) {
            val binding=host.services.documents().bindTreeLauncher { treePicker.launch(null) }
            onDispose { binding.close() }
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
        LaunchedEffect(Unit) { task { } }
        DisposableEffect(host) {
            var removeListener: (() -> Unit)? = null
            runCatching {
                val api = Class.forName("rikka.shizuku.Shizuku", false, classLoader)
                val listenerType = Class.forName("rikka.shizuku.Shizuku\$OnRequestPermissionResultListener", false, classLoader)
                val listener = java.lang.reflect.Proxy.newProxyInstance(
                    classLoader, arrayOf(listenerType)
                ) { _, method, args ->
                    if (method.name == "onRequestPermissionResult" && args != null && args.isNotEmpty() && args[0] == 101) {
                        runOnUiThread { permissions = host.services.permissions() }
                    }
                    null
                }
                api.getMethod("addRequestPermissionResultListener", listenerType).invoke(null, listener)
                removeListener = {
                    runCatching {
                        api.getMethod("removeRequestPermissionResultListener", listenerType).invoke(null, listener)
                    }
                }
            }
            onDispose { removeListener?.invoke() }
        }
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) task { }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        BackHandler(selected != null || page != "home") {
            if (selected != null) selected = null else page = "home"
        }
        remove?.let { id ->
            YConfirmationDialog(stringResource(R.string.remove_plugin), stringResource(R.string.remove_plugin_data_note, id), {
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
        val destinations = listOf(
            YDestination("home", stringResource(R.string.home), "home"),
            YDestination("plugins", stringResource(R.string.plugins), "layers"),
            YDestination("status", stringResource(R.string.status), "status"),
            YDestination("settings", stringResource(R.string.settings), "tune")
        )
        val rootLabel = stringResource(when(permissions.root()) {
            "authorized" -> R.string.granted
            "unknown" -> R.string.unchecked
            else -> R.string.unavailable
        })
        val shizukuLabel = stringResource(when(permissions.shizuku().name) {
            "AVAILABLE" -> R.string.granted
            "DENIED" -> R.string.not_granted
            else -> R.string.unavailable
        })
        val frameworkLabel = stringResource(if(connected) R.string.connected else R.string.disconnected)
        val enabledLabel = stringResource(R.string.enabled)
        val disabledLabel = stringResource(R.string.disabled)
        val id=selected
        val selectedName=plugins.firstOrNull { it.descriptor().id()==id }?.descriptor()?.name() ?: id
        YDashboardScaffold(title=selectedName ?: if(page=="home") "YPlugs" else destinations.first { it.id==page }.label,
            destinations=destinations, selected=page, onSelect={selected=null;page=it}, onBack=if(id!=null) ({selected=null}) else null,
            busy=busy,message=message) {
            if(id!=null) {
                YEmbeddedPage(id) { ctx ->
                    try { host.plugins.createPage(id,ctx) }
                    catch(failure:Throwable) {
                        if(failure is VirtualMachineError||failure is ThreadDeath) throw failure
                        YCommonAndroid.get().log(6,"hosted.page_failed "+id,null)
                        YHostedViews(ctx).page().apply { addView(YHostedViews(ctx).summary(getString(R.string.page_error))) }
                    }
                }
            } else YPage {
                when(page) {
                    "home" -> {
                        YSection(stringResource(R.string.overview)) {
                            YStatusLine("LSPosed API 102",frameworkLabel,connected,"shield")
                            YStatusLine("Root",rootLabel,when(permissions.root()){ "authorized"->true;"unknown"->null;else->false },"tools")
                            YStatusLine("Shizuku",shizukuLabel,permissions.shizuku().name=="AVAILABLE","link")
                            YStatusLine("Common SDK",BuildConfig.YCOMMON_SDK_VERSION,null,"layers")
                            YStatusLine(stringResource(R.string.installed),plugins.size.toString(),null,"archive")
                            YStatusLine(stringResource(R.string.enabled),plugins.count { it.enabled() }.toString(),null,"status")
                        }
                        YSection(stringResource(R.string.plugins)) {
                            if(plugins.isEmpty()) YEmptyState(stringResource(R.string.no_plugins))
                            for(item in plugins.filter { it.enabled() }) {
                                YActionRow(item.descriptor().name(),item.descriptor().version(),"layers",!busy){ selected=item.descriptor().id() }
                            }
                            YActionRow(stringResource(R.string.manage_plugins),icon="tune"){page="plugins"}
                        }
                    }
                    "plugins" -> {
                        YSection(stringResource(R.string.manage_plugins)) {
                            YActionRow(stringResource(R.string.install_plugin),stringResource(R.string.install_note),"download",!busy) {
                                install.launch(arrayOf("application/octet-stream","application/zip","*/*"))
                            }
                            YActionRow(stringResource(R.string.refresh),icon="refresh",enabled=!busy){task{}}
                        }
                        YSearchField(query,{query=it},stringResource(R.string.search))
                        val visible=plugins.filter { it.descriptor().name().contains(query,true)||it.descriptor().id().contains(query,true) }
                        if(visible.isEmpty()) YSection("") { YEmptyState(stringResource(if(plugins.isEmpty())R.string.no_plugins else R.string.no_results)) }
                        for(item in visible) {
                            val d=item.descriptor()
                            val state=when(item.status()){
                                "active"->enabledLabel
                                "disabled"->disabledLabel
                                "restart_required"->stringResource(R.string.restart_required)
                                "legacy_update_required"->stringResource(R.string.plugin_update_required)
                                "startup_interrupted","start_failed"->stringResource(R.string.plugin_failed)
                                else->item.status()
                            }
                            YPluginEntry(d.name(),d.version()+" · "+state,item.enabled(),!busy&&item.status()!="restart_required"&&item.status()!="legacy_update_required",{
                                enable -> task { if(enable)host.plugins.start(d.id()) else host.plugins.stop(d.id()) }
                            },{selected=d.id()}) {
                                for (capability in d.capabilities()) {
                                    val systemAvailable = when (capability.id()) {
                                        "notification_listener" -> notificationAccess
                                        "overlay" -> permissions.overlay()
                                        "root" -> permissions.root() == "authorized"
                                        "internet" -> permissions.internet()
                                        "shizuku" -> permissions.shizuku().name == "AVAILABLE"
                                        else -> null
                                    }
                                    YSettingSwitch(
                                        title = stringResource(when (capability.id()) {
                                            "notification_listener" -> R.string.notification_listener
                                            "overlay" -> R.string.overlay
                                            "root" -> R.string.plugin_capability_root
                                            "internet" -> R.string.plugin_capability_internet
                                            "documents" -> R.string.plugin_capability_documents
                                            "background_work" -> R.string.plugin_capability_background
                                            "target_process" -> R.string.plugin_capability_target
                                            else -> R.string.plugin_capability_shizuku
                                        }),
                                        checked = capability.id() in grants[d.id()].orEmpty(),
                                        onChange = { allowed ->
                                            task { host.plugins.setCapabilityGranted(d.id(), capability.id(), allowed) }
                                        },
                                        description = listOfNotNull(
                                            capability.purpose(),
                                            if (capability.required()) stringResource(R.string.plugin_capability_required) else null,
                                            systemAvailable?.let { stringResource(if (it) R.string.granted else R.string.unavailable) },
                                            if (capability.id() == "target_process" && item.enabled() &&
                                                capability.id() in grants[d.id()].orEmpty()
                                            ) stringResource(if (connected && synced) R.string.synced else R.string.not_synced)
                                            else null
                                        ).joinToString(" · "),
                                        enabled = !busy && item.status() != "restart_required"
                                    )
                                }
                                if(d.id() in rollbackIds) YActionRow(stringResource(R.string.rollback_plugin),icon="restore",enabled=!busy){rollback=d.id()}
                                YActionRow(stringResource(R.string.remove_plugin),icon="close",enabled=!busy){remove=d.id()}
                            }
                        }
                    }
                    "status" -> {
                        YSection("LSPosed API 102") {
                            YStatusLine(stringResource(R.string.status),frameworkLabel,connected,"shield")
                            YStatusLine(stringResource(R.string.sync_status),stringResource(if(synced)R.string.synced else R.string.not_synced),synced,"refresh")
                            YActionRow(stringResource(R.string.scope_request),stringResource(R.string.scope_note),"tune",connected&&!busy) {
                                task { check(host.hookService.requestScope()) { getString(R.string.unavailable) } }
                            }
                        }
                        YSection(stringResource(R.string.permissions)) {
                            YActionRow("Root",rootLabel,"tools",!busy){task {host.services.probeRootExplicitly()}}
                            YActionRow("Shizuku",shizukuLabel,"link",!busy){
                                if(!host.services.requestShizukuExplicitly(101)) message=getString(R.string.unavailable)
                                permissions=host.services.permissions()
                            }
                            YActionRow(stringResource(R.string.accessibility),stringResource(if(permissions.accessibility())R.string.granted else R.string.not_granted),"hand"){openPermission("accessibility")}
                            YActionRow(stringResource(R.string.overlay),stringResource(if(permissions.overlay())R.string.granted else R.string.not_granted),"window"){openPermission("overlay")}
                            YActionRow(stringResource(R.string.notification_listener),stringResource(if(notificationAccess)R.string.granted else R.string.not_granted),"message-circle"){openPermission("notification_listener")}
                            if(Build.VERSION.SDK_INT>=33)YActionRow(stringResource(R.string.notifications),stringResource(if(permissions.notifications())R.string.granted else R.string.not_granted),"megaphone"){
                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            YActionRow(stringResource(R.string.refresh),icon="refresh",enabled=!busy){task {}}
                        }
                        YSection(stringResource(R.string.diagnostics)) {
                            YActionRow(stringResource(R.string.export),icon="archive",enabled=!busy){export.launch("YPlugs-diagnostic.zip")}
                        }
                    }
                    "settings" -> {
                        YAppearanceSettings(stringResource(R.string.appearance),stringResource(R.string.theme),
                            stringResource(R.string.compact),stringResource(R.string.palette),stringResource(R.string.reset_appearance),
                            resources.getStringArray(R.array.theme_names).toList(),resources.getStringArray(R.array.palette_names).toList())
                        YHostLanguagePicker(stringResource(R.string.language),locale.effectiveChoice()){choice->locale.setLocalChoice(choice);recreate()}
                    }
                }
            }
        }
    }
}
