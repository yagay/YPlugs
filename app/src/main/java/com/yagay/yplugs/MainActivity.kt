package com.yagay.yplugs

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.res.stringResource
import com.yagay.common.YHostedViews
import com.yagay.common.compose.*
import com.yagay.common.hosted.*
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.sdk.diagnostic.YDiagnosticArchive
import com.yagay.common.sdk.diagnostic.YPerformance
import com.yagay.common.sdk.locale.YLocaleManager
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YLocaleManager(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { YCommonAppTheme { YSafeScreen { Manager() } } }
    }

    @Composable
    private fun capabilityLabel(id: String): String = stringResource(when (id) {
        "target_process" -> R.string.plugin_capability_target
        "notification_listener" -> R.string.notification_listener
        "documents" -> R.string.plugin_capability_documents
        "background_work" -> R.string.plugin_capability_background
        "overlay" -> R.string.overlay
        "root" -> R.string.plugin_capability_root
        "shizuku" -> R.string.plugin_capability_shizuku
        "internet" -> R.string.plugin_capability_internet
        "clipboard" -> R.string.plugin_capability_clipboard
        "accessibility" -> R.string.plugin_capability_accessibility
        "media_projection" -> R.string.plugin_capability_media_projection
        "post_notifications" -> R.string.plugin_capability_post_notifications
        "package_query" -> R.string.plugin_capability_package_query
        "install_packages" -> R.string.plugin_capability_install_packages
        "network_state" -> R.string.plugin_capability_network_state
        "host_events" -> R.string.plugin_capability_host_events
        else -> R.string.plugin_capability_unknown
    })

    @Composable
    private fun Manager() {
        val host = application as ManagerApp
        val scope = rememberCoroutineScope()
        var plugins by remember { mutableStateOf(emptyList<YHostedPluginStore.State>()) }
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        var page by rememberSaveable { mutableStateOf("home") }
        var query by rememberSaveable { mutableStateOf("") }
        var filter by rememberSaveable { mutableStateOf("all") }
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
                            val rollbackAvailable = current.filter { host.plugins.canRollback(it.descriptor().id()) }
                                .map { it.descriptor().id() }.toSet()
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
        DisposableEffect(host, treePicker) {
            val binding = host.services.documents().bindTreeLauncher { treePicker.launch(null) }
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
            YHostedConfirmDialog(
                title = stringResource(R.string.remove_plugin),
                message = stringResource(R.string.remove_plugin_data_note, id),
                onConfirm = {
                    remove = null
                    task { host.plugins.uninstall(id) }
                },
                onDismiss = { remove = null },
                danger = true
            )
        }
        rollback?.let { id ->
            YHostedConfirmDialog(
                title = stringResource(R.string.rollback_plugin),
                message = id,
                onConfirm = {
                    rollback = null
                    task { host.plugins.rollback(id) }
                },
                onDismiss = { rollback = null }
            )
        }

        val destinations = listOf(
            YHostedNavItem("home", stringResource(R.string.home), "home"),
            YHostedNavItem("plugins", stringResource(R.string.plugins), "layers"),
            YHostedNavItem("status", stringResource(R.string.status), "status"),
            YHostedNavItem("diagnostics", stringResource(R.string.diagnostics), "archive"),
            YHostedNavItem("settings", stringResource(R.string.settings), "tune")
        )
        val rootLabel = stringResource(when (permissions.root()) {
            "authorized" -> R.string.granted
            "unknown" -> R.string.unchecked
            else -> R.string.unavailable
        })
        val shizukuLabel = stringResource(when (permissions.shizuku().name) {
            "AVAILABLE" -> R.string.granted
            "DENIED" -> R.string.not_granted
            else -> R.string.unavailable
        })
        val frameworkLabel = stringResource(if (connected) R.string.connected else R.string.disconnected)
        val enabledLabel = stringResource(R.string.enabled)
        val disabledLabel = stringResource(R.string.disabled)
        val id = selected
        val selectedName = plugins.firstOrNull { it.descriptor().id() == id }?.descriptor()?.name() ?: id
        val pageTitle = selectedName ?: if (page == "home") "YPlugs" else destinations.first { it.id == page }.title
        val pageSubtitle = if (id != null) stringResource(R.string.open_plugin) else BuildConfig.YCOMMON_SDK_VERSION

        YHostedScaffold(
            title = pageTitle,
            subtitle = pageSubtitle,
            onBack = if (id != null) ({ selected = null }) else null,
            actions = listOf(
                YHostedAction(
                    label = "",
                    icon = "refresh",
                    enabled = !busy,
                    onClick = Runnable { task { } }
                )
            ),
            busy = busy,
            banner = message?.let { text ->
                { YHostedBanner(text = text, tone = YHostedTone.DANGER) }
            }
        ) {
            if (id != null) {
                YEmbeddedPage(id) { ctx ->
                    try { host.plugins.createPage(id, ctx) }
                    catch (failure: Throwable) {
                        if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                        YCommonAndroid.get().log(6, "hosted.page_failed $id", null)
                        YHostedViews(ctx).page().apply {
                            addView(YHostedViews(ctx).summary(getString(R.string.page_error)))
                        }
                    }
                }
            } else {
                YHostedNavigationShell(
                    items = destinations,
                    selectedId = page,
                    onSelect = { selected = null; page = it.id }
                ) { current ->
                    when (current ?: page) {
                        "home" -> YPage {
                            YSection(stringResource(R.string.overview)) {
                                YHostedMetricGrid(
                                    metrics = listOf(
                                        YHostedMetric("LSPosed API 102", frameworkLabel, tone = if (connected) YHostedTone.SUCCESS else YHostedTone.WARNING),
                                        YHostedMetric("Root", rootLabel, tone = if (permissions.root() == "authorized") YHostedTone.SUCCESS else YHostedTone.NEUTRAL),
                                        YHostedMetric("Shizuku", shizukuLabel, tone = if (permissions.shizuku().name == "AVAILABLE") YHostedTone.SUCCESS else YHostedTone.NEUTRAL),
                                        YHostedMetric("Common SDK", BuildConfig.YCOMMON_SDK_VERSION, tone = YHostedTone.INFO)
                                    )
                                )
                                YHostedValueRow(stringResource(R.string.installed), plugins.size.toString())
                                YHostedValueRow(stringResource(R.string.enabled), plugins.count { it.enabled() }.toString())
                            }
                            YSection(stringResource(R.string.plugins)) {
                                if (plugins.isEmpty()) YEmptyState(stringResource(R.string.no_plugins))
                                for (item in plugins.filter { it.enabled() }) {
                                    YHostedActionRow(
                                        title = item.descriptor().name(),
                                        summary = item.descriptor().version(),
                                        icon = "layers",
                                        value = enabledLabel,
                                        tone = YHostedTone.SUCCESS,
                                        enabled = !busy,
                                        onClick = { selected = item.descriptor().id() }
                                    )
                                }
                                YHostedActionRow(
                                    title = stringResource(R.string.manage_plugins),
                                    icon = "tune",
                                    onClick = { page = "plugins" }
                                )
                            }
                        }
                        "plugins" -> YPage {
                            YSection(stringResource(R.string.manage_plugins)) {
                                YHostedActionRow(
                                    title = stringResource(R.string.install_plugin),
                                    summary = stringResource(R.string.install_note),
                                    icon = "download",
                                    enabled = !busy,
                                    onClick = { install.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) }
                                )
                                YHostedActionRow(
                                    title = stringResource(R.string.refresh),
                                    icon = "refresh",
                                    enabled = !busy,
                                    onClick = { task { } }
                                )
                            }
                            YHostedSearchBar(
                                query = query,
                                onQueryChange = { query = it },
                                chips = listOf(
                                    YHostedFilterChip("all", stringResource(R.string.filter_all), filter == "all", plugins.size),
                                    YHostedFilterChip("enabled", enabledLabel, filter == "enabled", plugins.count { it.enabled() }),
                                    YHostedFilterChip("disabled", disabledLabel, filter == "disabled", plugins.count { !it.enabled() })
                                ),
                                onFilter = { filter = it }
                            )
                            val visible = plugins.filter { item ->
                                val matchesQuery = item.descriptor().name().contains(query, true) ||
                                    item.descriptor().id().contains(query, true)
                                val matchesFilter = when (filter) {
                                    "enabled" -> item.enabled()
                                    "disabled" -> !item.enabled()
                                    else -> true
                                }
                                matchesQuery && matchesFilter
                            }
                            if (visible.isEmpty()) {
                                YSection("") { YEmptyState(stringResource(if (plugins.isEmpty()) R.string.no_plugins else R.string.no_results)) }
                            }
                            for (item in visible) {
                                val d = item.descriptor()
                                val state = when (item.status()) {
                                    "active" -> enabledLabel
                                    "disabled" -> disabledLabel
                                    "restart_required" -> stringResource(R.string.restart_required)
                                    "legacy_update_required" -> stringResource(R.string.plugin_update_required)
                                    "startup_interrupted", "start_failed" -> stringResource(R.string.plugin_failed)
                                    else -> item.status()
                                }
                                YSection(d.name()) {
                                    YHostedSwitchRow(
                                        title = d.name(),
                                        checked = item.enabled(),
                                        onCheckedChange = { enable ->
                                            task { if (enable) host.plugins.start(d.id()) else host.plugins.stop(d.id()) }
                                        },
                                        summary = d.version() + " · " + state,
                                        enabled = !busy && item.status() != "restart_required" &&
                                            item.status() != "legacy_update_required"
                                    )
                                    YHostedActionRow(
                                        title = stringResource(R.string.open_plugin),
                                        summary = d.id(),
                                        icon = "chevron-right",
                                        enabled = item.enabled() && !busy,
                                        onClick = { selected = d.id() }
                                    )
                                    for (capability in d.capabilities()) {
                                        val systemAvailable = when (capability.id()) {
                                            "notification_listener" -> notificationAccess
                                            "overlay" -> permissions.overlay()
                                            "root" -> permissions.root() == "authorized"
                                            "internet" -> permissions.internet()
                                            "shizuku" -> permissions.shizuku().name == "AVAILABLE"
                                            "clipboard" -> permissions.clipboard()
                                            "accessibility" -> permissions.accessibility()
                                            "media_projection" -> permissions.mediaProjection()
                                            "post_notifications" -> permissions.postNotifications()
                                            "package_query" -> permissions.packageQuery()
                                            "install_packages" -> permissions.installPackages()
                                            "network_state" -> permissions.networkState()
                                            else -> null
                                        }
                                        val granted = capability.id() in grants[d.id()].orEmpty()
                                        YHostedSwitchRow(
                                            title = capabilityLabel(capability.id()),
                                            checked = granted,
                                            onCheckedChange = { allowed ->
                                                task { host.plugins.setCapabilityGranted(d.id(), capability.id(), allowed) }
                                            },
                                            summary = listOfNotNull(
                                                capability.purpose(),
                                                if (capability.required()) stringResource(R.string.plugin_capability_required) else null,
                                                systemAvailable?.let { stringResource(if (it) R.string.granted else R.string.unavailable) },
                                                if (capability.id() == "target_process" && item.enabled() && granted)
                                                    stringResource(if (connected && synced) R.string.synced else R.string.not_synced)
                                                else null
                                            ).joinToString(" · "),
                                            enabled = !busy && item.status() != "restart_required"
                                        )
                                    }
                                    if (d.id() in rollbackIds) {
                                        YHostedActionRow(
                                            title = stringResource(R.string.rollback_plugin),
                                            icon = "restore",
                                            enabled = !busy,
                                            onClick = { rollback = d.id() }
                                        )
                                    }
                                    YHostedActionRow(
                                        title = stringResource(R.string.remove_plugin),
                                        icon = "close",
                                        tone = YHostedTone.DANGER,
                                        enabled = !busy,
                                        onClick = { remove = d.id() }
                                    )
                                }
                            }
                        }
                        "status" -> YHostedPermissionCenter(
                            groups = listOf(
                                YHostedPermissionGroup(
                                    title = "LSPosed API 102",
                                    items = listOf(
                                        YHostedPermissionItem(
                                            id = "framework",
                                            title = frameworkLabel,
                                            description = stringResource(R.string.sync_status) + ": " +
                                                stringResource(if (synced) R.string.synced else R.string.not_synced),
                                            granted = connected,
                                            actionLabel = stringResource(R.string.scope_request),
                                            onAction = Runnable {
                                                if (connected && !busy) {
                                                    task { check(host.hookService.requestScope()) { getString(R.string.unavailable) } }
                                                }
                                            }
                                        )
                                    )
                                ),
                                YHostedPermissionGroup(
                                    title = stringResource(R.string.permissions),
                                    items = listOf(
                                        YHostedPermissionItem(
                                            id = "root",
                                            title = "Root",
                                            description = rootLabel,
                                            granted = permissions.root() == "authorized",
                                            actionLabel = stringResource(R.string.refresh),
                                            onAction = Runnable { task { host.services.probeRootExplicitly() } }
                                        ),
                                        YHostedPermissionItem(
                                            id = "shizuku",
                                            title = "Shizuku",
                                            description = shizukuLabel,
                                            granted = permissions.shizuku().name == "AVAILABLE",
                                            actionLabel = stringResource(R.string.refresh),
                                            onAction = Runnable {
                                                if (!host.services.requestShizukuExplicitly(101)) message = getString(R.string.unavailable)
                                                permissions = host.services.permissions()
                                            }
                                        ),
                                        YHostedPermissionItem(
                                            id = "accessibility",
                                            title = stringResource(R.string.accessibility),
                                            description = stringResource(if (permissions.accessibility()) R.string.granted else R.string.not_granted),
                                            granted = permissions.accessibility(),
                                            actionLabel = stringResource(R.string.settings),
                                            onAction = Runnable { openPermission("accessibility") }
                                        ),
                                        YHostedPermissionItem(
                                            id = "overlay",
                                            title = stringResource(R.string.overlay),
                                            description = stringResource(if (permissions.overlay()) R.string.granted else R.string.not_granted),
                                            granted = permissions.overlay(),
                                            actionLabel = stringResource(R.string.settings),
                                            onAction = Runnable { openPermission("overlay") }
                                        ),
                                        YHostedPermissionItem(
                                            id = "notification_listener",
                                            title = stringResource(R.string.notification_listener),
                                            description = stringResource(if (notificationAccess) R.string.granted else R.string.not_granted),
                                            granted = notificationAccess,
                                            actionLabel = stringResource(R.string.settings),
                                            onAction = Runnable { openPermission("notification_listener") }
                                        ),
                                        YHostedPermissionItem(
                                            id = "post_notifications",
                                            title = stringResource(R.string.notifications),
                                            description = stringResource(if (permissions.postNotifications()) R.string.granted else R.string.not_granted),
                                            granted = permissions.postNotifications(),
                                            actionLabel = stringResource(R.string.settings),
                                            onAction = Runnable {
                                                if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                else openPermission("post_notifications")
                                            }
                                        ),
                                        YHostedPermissionItem(
                                            id = "install_packages",
                                            title = stringResource(R.string.plugin_capability_install_packages),
                                            description = stringResource(if (permissions.installPackages()) R.string.granted else R.string.not_granted),
                                            granted = permissions.installPackages(),
                                            actionLabel = stringResource(R.string.settings),
                                            onAction = Runnable { openPermission("install_packages") }
                                        )
                                    )
                                )
                            ),
                            onRefresh = { task { } }
                        )
                        "diagnostics" -> YHostedDiagnosticCenter(
                            metrics = listOf(
                                YHostedMetric(stringResource(R.string.installed), plugins.size.toString(), tone = YHostedTone.INFO),
                                YHostedMetric(stringResource(R.string.enabled), plugins.count { it.enabled() }.toString(), tone = YHostedTone.SUCCESS),
                                YHostedMetric("LSPosed API 102", frameworkLabel, tone = if (connected) YHostedTone.SUCCESS else YHostedTone.WARNING),
                                YHostedMetric("Common SDK", BuildConfig.YCOMMON_SDK_VERSION, tone = YHostedTone.INFO)
                            ),
                            series = emptyList(),
                            logs = emptyList(),
                            onExport = { export.launch("YPlugs-diagnostic.zip") },
                            evidence = listOf(
                                YHostedEvidenceItem(stringResource(R.string.status), frameworkLabel, "framework", if (connected) YHostedTone.SUCCESS else YHostedTone.WARNING),
                                YHostedEvidenceItem(stringResource(R.string.sync_status), stringResource(if (synced) R.string.synced else R.string.not_synced), "framework", if (synced) YHostedTone.SUCCESS else YHostedTone.WARNING),
                                YHostedEvidenceItem("Root", rootLabel, "permissions", if (permissions.root() == "authorized") YHostedTone.SUCCESS else YHostedTone.NEUTRAL),
                                YHostedEvidenceItem("Shizuku", shizukuLabel, "permissions", if (permissions.shizuku().name == "AVAILABLE") YHostedTone.SUCCESS else YHostedTone.NEUTRAL),
                                YHostedEvidenceItem(stringResource(R.string.accessibility), stringResource(if (permissions.accessibility()) R.string.granted else R.string.not_granted), "permissions", if (permissions.accessibility()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL),
                                YHostedEvidenceItem(stringResource(R.string.notification_listener), stringResource(if (notificationAccess) R.string.granted else R.string.not_granted), "permissions", if (notificationAccess) YHostedTone.SUCCESS else YHostedTone.NEUTRAL)
                            )
                        )
                        "settings" -> YPage {
                            YAppearanceSettings(
                                stringResource(R.string.appearance), stringResource(R.string.theme),
                                stringResource(R.string.compact), stringResource(R.string.palette),
                                stringResource(R.string.reset_appearance),
                                resources.getStringArray(R.array.theme_names).toList(),
                                resources.getStringArray(R.array.palette_names).toList()
                            )
                            YHostLanguagePicker(stringResource(R.string.language), locale.effectiveChoice()) { choice ->
                                locale.setLocalChoice(choice)
                                recreate()
                            }
                        }
                    }
                }
            }
        }
    }
}
