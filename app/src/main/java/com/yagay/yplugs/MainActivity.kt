package com.yagay.yplugs

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.yagay.common.YAppearancePreferences
import com.yagay.common.YCommonAppearance
import com.yagay.common.compose.*
import com.yagay.common.hosted.*
import com.yagay.common.sdk.YCommonAndroid
import com.yagay.common.sdk.diagnostic.YDiagnosticArchive
import com.yagay.common.sdk.diagnostic.YPerformance
import com.yagay.common.sdk.locale.YLocaleManager
import com.yagay.common.sdk.locale.YLocalePolicy
import com.yagay.common.ui.R as UiR
import com.yagay.common.ui.UiPalette
import com.yagay.common.sdk.plugin.hosted.YHostedPluginStore
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private val pendingPlugin = mutableStateOf<String?>(null)
    private val pendingOpenPlugin = mutableStateOf<String?>(null)
    private val pendingPage = mutableStateOf<String?>(null)
    private val pendingPrompt = mutableStateOf<Pair<String, String>?>(null)
    private val pendingPermissionPlugin = mutableStateOf<String?>(null)
    private val recommendedScopes = listOf(
        "system", "android", "com.android.systemui", "com.android.intentresolver",
        "com.android.nfc", "com.android.documentsui", "com.google.android.documentsui"
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    private fun applyIntent(intent: Intent?) {
        val pluginId = intent?.getStringExtra("plugin_id")
        val capabilityId = intent?.getStringExtra("capability_id")
        pendingPlugin.value = pluginId
        pendingOpenPlugin.value = intent?.getStringExtra("open_plugin_id")
        pendingPage.value = intent?.getStringExtra("page")
        pendingPrompt.value = if (!pluginId.isNullOrBlank() && !capabilityId.isNullOrBlank()) pluginId to capabilityId else null
        pendingPermissionPlugin.value = intent?.getStringExtra("permission_plugin_id")
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YLocaleManager(newBase).wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyIntent(intent)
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
    private fun pluginStateLabel(status: String): String = when (status) {
        "active" -> stringResource(R.string.enabled)
        "disabled" -> stringResource(R.string.disabled)
        "restart_required" -> stringResource(R.string.restart_required)
        "legacy_update_required" -> stringResource(R.string.plugin_update_required)
        "startup_interrupted", "start_failed" -> stringResource(R.string.plugin_failed)
        else -> status
    }

    @Composable
    private fun capabilityPurpose(id: String, fallback: String): String {
        val resource = when (id) {
            "target_process" -> R.string.plugin_capability_purpose_target
            "root" -> R.string.plugin_capability_purpose_root
            "documents" -> R.string.plugin_capability_purpose_documents
            "background_work" -> R.string.plugin_capability_purpose_background
            "overlay" -> R.string.plugin_capability_purpose_overlay
            "accessibility" -> R.string.plugin_capability_purpose_accessibility
            "notification_listener" -> R.string.plugin_capability_purpose_notification_listener
            "post_notifications" -> R.string.plugin_capability_purpose_post_notifications
            "media_projection" -> R.string.plugin_capability_purpose_media_projection
            "shizuku" -> R.string.plugin_capability_purpose_shizuku
            "install_packages" -> R.string.plugin_capability_purpose_install_packages
            "package_query" -> R.string.plugin_capability_purpose_package_query
            "internet" -> R.string.plugin_capability_purpose_internet
            "clipboard" -> R.string.plugin_capability_purpose_clipboard
            "network_state" -> R.string.plugin_capability_purpose_network_state
            "host_events" -> R.string.plugin_capability_purpose_host_events
            else -> 0
        }
        return if (resource != 0) stringResource(resource) else fallback
    }

    @Composable
    private fun SettingsPage(locale: YLocaleManager) {
        val context = LocalContext.current
        val appearance = yCommonAppearance()
        var dialog by rememberSaveable { mutableStateOf("") }
        var custom by rememberSaveable { mutableStateOf("%06X".format(appearance.customRgb and 0xffffff)) }
        var layoutExpanded by rememberSaveable { mutableStateOf(false) }
        val densityLabels = listOf(
            stringResource(UiR.string.yc_appearance_density_compact),
            stringResource(UiR.string.yc_appearance_density_standard),
            stringResource(UiR.string.yc_appearance_density_comfortable)
        )
        val fontScaleLabel = stringResource(UiR.string.yc_appearance_font_scale)
        val layoutLabel = stringResource(UiR.string.yc_appearance_layout)
        val metrics = listOf(
            SettingsMetric("pagePadding", stringResource(UiR.string.yc_appearance_page_padding), appearance.pagePadding, 8..32) {
                YAppearancePreferences.setPagePadding(context, it)
            },
            SettingsMetric("cardGap", stringResource(UiR.string.yc_appearance_card_gap), appearance.cardGap, 4..24) {
                YAppearancePreferences.setCardGap(context, it)
            },
            SettingsMetric("cardPaddingH", stringResource(UiR.string.yc_appearance_card_padding_h), appearance.cardPaddingH, 8..28) {
                YAppearancePreferences.setCardPadding(context, it, appearance.cardPaddingV)
            },
            SettingsMetric("cardPaddingV", stringResource(UiR.string.yc_appearance_card_padding_v), appearance.cardPaddingV, 6..24) {
                YAppearancePreferences.setCardPadding(context, appearance.cardPaddingH, it)
            },
            SettingsMetric("rowHeight", stringResource(UiR.string.yc_appearance_row_height), appearance.rowHeight, 32..80) {
                YAppearancePreferences.setRowHeight(context, it)
            },
            SettingsMetric("buttonHeight", stringResource(UiR.string.yc_appearance_button_height), appearance.buttonHeight, 40..72) {
                YAppearancePreferences.setButtonHeight(context, it)
            },
            SettingsMetric("iconSize", stringResource(UiR.string.yc_appearance_icon_size), appearance.iconSize, 16..36) {
                YAppearancePreferences.setIconSize(context, it)
            },
            SettingsMetric("cardRadius", stringResource(UiR.string.yc_appearance_card_radius), appearance.cardRadius, 0..28) {
                YAppearancePreferences.setCardRadius(context, it)
            },
            SettingsMetric("controlRadius", stringResource(UiR.string.yc_appearance_control_radius), appearance.controlRadius, 0..24) {
                YAppearancePreferences.setControlRadius(context, it)
            }
        )
        val modeLabels = resources.getStringArray(R.array.theme_names).toList()
        val paletteLabels = resources.getStringArray(R.array.palette_names).toList()
        val localChoice = locale.localChoice()
        val selectedLanguage = if (localChoice == YLocalePolicy.INHERIT || localChoice == YLocalePolicy.SYSTEM) {
            YLocalePolicy.SYSTEM
        } else localChoice
        val currentLanguageLabel = if (selectedLanguage == YLocalePolicy.SYSTEM) {
            stringResource(R.string.system_language)
        } else nativeLanguageLabels[selectedLanguage] ?: selectedLanguage
        YSection(stringResource(R.string.appearance)) {
            YActionRow(stringResource(R.string.theme), modeLabels.getOrElse(appearance.mode) { modeLabels.firstOrNull().orEmpty() }, "theme") { dialog = "theme" }
            YActionRow(stringResource(R.string.compact), densityLabels.getOrElse(appearance.densityLevel) { densityLabels[1] }, "tune") { dialog = "density" }
            YActionRow(stringResource(R.string.palette), paletteLabels.getOrElse(appearance.paletteId) { yCommonPaletteLabel(appearance.paletteId) }, "palette") { dialog = "palette" }
            YActionRow(fontScaleLabel, "${appearance.fontScalePercent}%", "tune") { dialog = "font" }
            val tone = expandedToneColors()
            YCompactRow(
                modifier = Modifier.background(if (layoutExpanded) tone.header else Color.Transparent),
                onClick = { layoutExpanded = !layoutExpanded }
            ) {
                YIcon(
                    "tune",
                    Modifier.padding(end = yCommonControlGap().dp).size(yCommonIconSize().dp),
                    if (layoutExpanded) tone.title else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(Modifier.weight(1f)) {
                    Text(layoutLabel, style = MaterialTheme.typography.bodyLarge, color = if (layoutExpanded) tone.title else MaterialTheme.colorScheme.onSurface)
                    Text(
                        stringResource(R.string.settings_layout_summary, metrics.size, appearance.pagePadding, appearance.rowHeight),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (layoutExpanded) tone.summary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                YIcon(
                    "chevron-down",
                    Modifier.padding(start = yCommonLabelGap().dp).size(yCommonSmallIconSize().dp)
                        .rotate(if (layoutExpanded) 180f else 0f),
                    if (layoutExpanded) tone.summary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (layoutExpanded) {
                Box(Modifier.fillMaxWidth().background(tone.body)) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = yCommonCardPaddingH().dp).height(1.dp).background(tone.divider))
                        metrics.forEach { metric ->
                            YCompactRow(
                                modifier = Modifier.background(tone.body),
                                onClick = { dialog = metric.key }
                            ) {
                                Text(metric.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${metric.value} dp",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
            YActionRow(stringResource(R.string.reset_appearance), icon = "reset") { dialog = "reset" }
        }
        YSection(stringResource(R.string.language)) {
            YCompactRow(onClick = { dialog = "language" }) {
                Text(currentLanguageLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                YIcon("chevron-right", Modifier.padding(start = yCommonLabelGap().dp).size(yCommonSmallIconSize().dp))
            }
        }
        if (dialog == "reset") {
            YConfirmationDialog(
                stringResource(R.string.reset_appearance),
                stringResource(UiR.string.yc_appearance_reset_confirm),
                {
                    dialog = ""
                    YAppearancePreferences.reset(context)
                },
                { dialog = "" }
            )
        }
        if (dialog == "density") {
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(stringResource(R.string.compact)) },
                text = {
                    Column {
                        densityLabels.forEachIndexed { index, label ->
                            YCompactRow(onClick = {
                                YAppearancePreferences.setDensityLevel(context, index)
                                dialog = ""
                            }) {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                YCompactRadio(selected = appearance.densityLevel == index)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(UiR.string.yc_hosted_close)) } }
            )
        }
        if (dialog == "theme" || dialog == "palette") {
            val isTheme = dialog == "theme"
            val labels = if (isTheme) modeLabels else paletteLabels
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(if (isTheme) stringResource(R.string.theme) else stringResource(R.string.palette)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        labels.forEachIndexed { i, label ->
                            val selected = if (isTheme) appearance.mode == i else appearance.paletteId == i
                            YCompactRow(onClick = {
                                if (isTheme) {
                                    YAppearancePreferences.setMode(context, i)
                                    dialog = ""
                                } else if (i == UiPalette.CUSTOM) {
                                    custom = "%06X".format(appearance.customRgb and 0xffffff)
                                    dialog = "color"
                                } else {
                                    YAppearancePreferences.setPalette(context, i)
                                    dialog = ""
                                }
                            }) {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                YCompactRadio(selected = selected)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(UiR.string.yc_hosted_close)) } }
            )
        }
        if (dialog == "font") {
            YPlugsPercentDialog(
                title = fontScaleLabel,
                minimum = YCommonAppearance.MIN_FONT_SCALE,
                maximum = YCommonAppearance.MAX_FONT_SCALE,
                initial = appearance.fontScalePercent,
                onSave = { YAppearancePreferences.setFontScale(context, it) },
                onDismiss = { dialog = "" }
            )
        }
        val metric = metrics.firstOrNull { it.key == dialog }
        if (metric != null) {
            YPlugsPercentDialog(
                title = metric.label,
                minimum = metric.range.first,
                maximum = metric.range.last,
                initial = metric.value,
                onSave = { metric.apply(it) },
                onDismiss = { dialog = "" },
                unit = "dp"
            )
        }
        if (dialog == "color") {
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(stringResource(R.string.palette)) },
                text = {
                    OutlinedTextField(
                        custom,
                        { custom = it },
                        singleLine = true,
                        label = { Text(stringResource(UiR.string.yc_palette_hex_hint)) },
                        isError = UiPalette.parse(custom) == null,
                        supportingText = if (UiPalette.parse(custom) == null) ({
                            Text(stringResource(UiR.string.yc_palette_invalid))
                        }) else null
                    )
                },
                confirmButton = {
                    TextButton(enabled = UiPalette.parse(custom) != null, onClick = {
                        UiPalette.parse(custom)?.let { YAppearancePreferences.setCustomColor(context, it) }
                        dialog = ""
                    }) { Text(stringResource(UiR.string.yc_hosted_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { dialog = "" }) { Text(stringResource(UiR.string.yc_hosted_cancel)) }
                }
            )
        }
        if (dialog == "language") {
            val choices = listOf(YLocalePolicy.SYSTEM) + YLocalePolicy.LANGUAGES
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(stringResource(R.string.language)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        choices.distinct().forEach { tag ->
                            val label = if (tag == YLocalePolicy.SYSTEM) {
                                stringResource(R.string.system_language)
                            } else nativeLanguageLabels[tag] ?: tag
                            YCompactRow(onClick = {
                                locale.setLocalChoice(tag)
                                dialog = ""
                                recreate()
                            }) {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                YCompactRadio(selected = selectedLanguage == tag)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(UiR.string.yc_hosted_close)) } }
            )
        }
    }

    @Composable
    private fun Manager() {
        val host = application as ManagerApp
        val scope = rememberCoroutineScope()
        var plugins by remember { mutableStateOf(emptyList<YHostedPluginStore.State>()) }
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        var manageSheetId by rememberSaveable { mutableStateOf<String?>(null) }
        var logSheetId by rememberSaveable { mutableStateOf<String?>(null) }
        var backupSheetId by rememberSaveable { mutableStateOf<String?>(null) }
        var backupStatus by remember { mutableStateOf<String?>(null) }
        var pendingRestorePluginId by remember { mutableStateOf<String?>(null) }
        var pendingBackupContent by remember { mutableStateOf<String?>(null) }
        var restoreCandidate by remember { mutableStateOf<PluginRestoreCandidate?>(null) }
        var logRefresh by remember { mutableStateOf(0) }
        var pendingLogExport by remember { mutableStateOf<Pair<String, String>?>(null) }
        var page by rememberSaveable { mutableStateOf("home") }
        var query by rememberSaveable { mutableStateOf("") }
        var filter by rememberSaveable { mutableStateOf("all") }
        var searching by rememberSaveable { mutableStateOf(false) }
        var pluginViewMode by rememberSaveable { mutableStateOf("grid") }
        var expandedStatusGroup by rememberSaveable { mutableStateOf<String?>("framework") }
        val openPluginId by pendingPlugin
        LaunchedEffect(openPluginId) {
            val target = openPluginId?.takeIf { it.isNotBlank() }
            if (target != null) {
                selected = null
                manageSheetId = null
                page = "plugins"
                filter = "all"
                query = target
                pendingPlugin.value = null
            }
        }
        val openPluginPageId by pendingOpenPlugin
        LaunchedEffect(openPluginPageId) {
            val target = openPluginPageId?.takeIf { it.isNotBlank() }
            if (target != null) {
                selected = target
                manageSheetId = null
                pendingOpenPlugin.value = null
            }
        }
        val openPage by pendingPage
        LaunchedEffect(openPage) {
            val target = openPage?.takeIf { it.isNotBlank() }?.let {
                when (it) {
                    "status" -> "permissions"
                    "diagnostics" -> "home"
                    else -> it
                }
            }
            if (target != null) {
                selected = null
                manageSheetId = null
                page = target
                pendingPage.value = null
            }
        }
        var grants by remember { mutableStateOf(emptyMap<String, Set<String>>()) }
        var rollbackIds by remember { mutableStateOf(emptySet<String>()) }
        var notificationAccess by remember { mutableStateOf(host.services.notificationListenerAuthorized()) }
        var remove by remember { mutableStateOf<String?>(null) }
        var rollback by remember { mutableStateOf<String?>(null) }
        var capabilityPrompt by remember { mutableStateOf<Pair<String, String>?>(null) }
        val promptTarget by pendingPrompt
        LaunchedEffect(promptTarget, plugins) {
            val target = promptTarget
            if (target != null && plugins.any { it.descriptor().id() == target.first }) {
                selected = null
                manageSheetId = null
                page = "plugins"
                filter = "all"
                query = target.first
                capabilityPrompt = target
                pendingPrompt.value = null
            }
        }
        val permissionTarget by pendingPermissionPlugin
        LaunchedEffect(permissionTarget, plugins) {
            val target = permissionTarget
            if (target != null && plugins.any { it.descriptor().id() == target }) {
                selected = null
                manageSheetId = null
                page = "plugins"
                manageSheetId = target
                pendingPermissionPlugin.value = null
            }
        }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var connected by remember { mutableStateOf(false) }
        var synced by remember { mutableStateOf(false) }
        var permissions by remember { mutableStateOf(host.services.permissions()) }
        val locale = remember { YLocaleManager(this) }

        fun task(onSuccess: (() -> Unit)? = null, onError: ((Throwable) -> Unit)? = null, action: () -> Unit) {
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
                    onSuccess?.invoke()
                } catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) {
                    message = e.javaClass.simpleName + ": " + (e.message ?: "")
                    YCommonAndroid.get().log(5, "hosted.ui.operation_failed", null)
                    onError?.invoke(e)
                } catch (e: LinkageError) {
                    message = e.javaClass.simpleName + ": " + (e.message ?: "")
                    YCommonAndroid.get().log(6, "hosted.ui.linkage_failed", null)
                    onError?.invoke(e)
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
        val logExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            val pending = pendingLogExport
            pendingLogExport = null
            if (uri != null && pending != null) {
                val kind = pending.first
                val plugin = if (kind == "yplugs") null else runCatching { host.plugins.plugin(kind) }.getOrNull()
                task {
                    val isZh = resources.configuration.locales[0].language == "zh"
                    val content = if (kind == "yplugs") {
                        YPlugsLogs.hostLogContent(this@MainActivity, host.services, isZh)
                    } else {
                        val d = plugins.firstOrNull { it.descriptor().id() == kind }?.descriptor()
                        YPlugsLogs.pluginLogContent(
                            this@MainActivity, kind, d?.name() ?: kind, d?.version() ?: "",
                            host.services, isZh, YPlugsLogs.diagnosticSnapshot(plugin)
                        )
                    }
                    val out = contentResolver.openOutputStream(uri) ?: error("Cannot open destination")
                    out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                    message = if (isZh) "日志已导出" else "Logs exported"
                }
            }
        }
        val backupCreate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            val content = pendingBackupContent
            pendingBackupContent = null
            if (uri != null && content != null) {
                scope.launch {
                    busy = true
                    try {
                        withContext(Dispatchers.IO) {
                            val out = contentResolver.openOutputStream(uri) ?: error("Cannot open destination")
                            out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                        }
                        val isZh = resources.configuration.locales[0].language == "zh"
                        backupStatus = if (isZh) "备份已导出" else "Backup exported"
                    } catch (e: Exception) {
                        val isZh = resources.configuration.locales[0].language == "zh"
                        backupStatus = (if (isZh) "备份导出失败：" else "Backup export failed: ") + YPlugsBackups.errorText(e, isZh)
                    } finally {
                        busy = false
                    }
                }
            }
        }
        val backupOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val targetId = pendingRestorePluginId
            pendingRestorePluginId = null
            if (uri != null && targetId != null) {
                scope.launch {
                    busy = true
                    try {
                        val isZh = resources.configuration.locales[0].language == "zh"
                        val raw = withContext(Dispatchers.IO) { YPlugsBackups.readBackup(this@MainActivity, uri) }
                        val metadata = YPlugsBackups.inspect(raw, targetId)
                        restoreCandidate = PluginRestoreCandidate(targetId, raw, metadata)
                    } catch (e: Exception) {
                        val isZh = resources.configuration.locales[0].language == "zh"
                        backupStatus = (if (isZh) "无法读取备份：" else "Cannot read backup: ") + YPlugsBackups.errorText(e, isZh)
                    } finally {
                        busy = false
                    }
                }
            }
        }
        val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            permissions = host.services.permissions()
        }
        fun openPermission(capability: String) {
            if (!host.services.openSettings(this, capability)) message = getString(R.string.unavailable)
        }
        fun capabilitySystemAvailable(capability: String): Boolean? = when (capability) {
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
        fun applyCapabilityGrant(pluginId: String, capability: String, grant: Boolean) {
            task { host.plugins.setCapabilityGranted(pluginId, capability, grant) }
        }
        var rootProbing by remember { mutableStateOf(false) }
        fun refreshRoot() {
            if (rootProbing) return
            rootProbing = true
            scope.launch {
                try {
                    val next = withContext(Dispatchers.IO) {
                        if (host.services.permissions().root() != "authorized") {
                            runCatching { host.services.probeRootExplicitly() }
                        }
                        host.services.permissions()
                    }
                    permissions = next
                } finally {
                    rootProbing = false
                }
            }
        }
        LaunchedEffect(Unit) {
            refreshRoot()
            task { }
            var attempts = 0
            while (!host.hookService.connected() && attempts < 20) {
                delay(1000)
                attempts++
            }
            if (host.hookService.connected() && !connected) {
                while (busy) delay(200)
                task { }
            }
        }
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
                if (event == Lifecycle.Event.ON_RESUME) {
                    refreshRoot()
                    task { }
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        BackHandler(selected != null || searching || page != "home") {
            when {
                selected != null -> selected = null
                searching -> {
                    searching = false
                    query = ""
                }
                else -> page = "home"
            }
        }

        remove?.let { id ->
            YHostedConfirmDialog(
                title = stringResource(R.string.remove_plugin),
                message = stringResource(R.string.remove_plugin_data_note, id),
                onConfirm = {
                    remove = null
                    if (manageSheetId == id) manageSheetId = null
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
        capabilityPrompt?.let { (pluginId, capabilityId) ->
            val plugin = plugins.firstOrNull { it.descriptor().id() == pluginId }
            val capability = plugin?.descriptor()?.capabilities()?.firstOrNull { it.id() == capabilityId }
            if (plugin == null || capability == null) {
                LaunchedEffect(pluginId, capabilityId) { capabilityPrompt = null }
            } else {
                val granted = capabilityId in grants[pluginId].orEmpty()
                val systemAvailable = capabilitySystemAvailable(capabilityId)
                AlertDialog(
                    onDismissRequest = { capabilityPrompt = null },
                    title = { Text(capabilityLabel(capabilityId)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                capabilityPurpose(capabilityId, capability.purpose()),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Row(
                                Modifier.fillMaxWidth().toggleable(
                                    value = granted,
                                    enabled = !busy,
                                    role = Role.Switch,
                                    onValueChange = { applyCapabilityGrant(pluginId, capabilityId, it) }
                                ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        stringResource(R.string.plugin_capability_allow),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        stringResource(if (granted) R.string.plugin_capability_granted_status else R.string.plugin_capability_not_granted_status),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                YCompactSwitch(
                                    checked = granted,
                                    onCheckedChange = null,
                                    enabled = !busy,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            if (capability.required()) {
                                Text(
                                    stringResource(R.string.plugin_capability_required),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                            if (systemAvailable != null) {
                                Text(
                                    stringResource(if (systemAvailable) R.string.plugin_capability_system_ready else R.string.plugin_capability_system_missing),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (systemAvailable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                                )
                            }
                            if (capabilityId == "target_process" && plugin.enabled() && granted) {
                                Text(
                                    stringResource(if (connected && synced) R.string.synced else R.string.not_synced),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { capabilityPrompt = null }) {
                            Text(stringResource(R.string.plugin_capability_close))
                        }
                    },
                    dismissButton = {
                        if (systemAvailable == false) {
                            TextButton(onClick = {
                                capabilityPrompt = null
                                selected = null
                                manageSheetId = null
                                page = "permissions"
                            }) {
                                Text(stringResource(R.string.plugin_capability_open_status))
                            }
                        }
                    }
                )
            }
        }

        val destinations = listOf(
            YHostedNavItem("home", stringResource(R.string.home), "home"),
            YHostedNavItem("plugins", stringResource(R.string.plugins), "layers"),
            YHostedNavItem("permissions", stringResource(R.string.permissions_tab), "shield"),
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
        val deviceLabel = (Build.MANUFACTURER + " " + Build.MODEL).trim()
        val androidLabel = Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT
        val disabledCount = plugins.count { !it.enabled() }
        val enabledCount = plugins.count { it.enabled() }
        val issueCount = plugins.count { pluginHasIssue(it.status()) }
        val scopeCount = host.hookService.desiredPackages().size
        val totalCapabilities = plugins.sumOf { it.descriptor().capabilities().size }
        val grantedCapabilities = plugins.sumOf { item ->
            item.descriptor().capabilities().count { it.id() in grants[item.descriptor().id()].orEmpty() }
        }
        val systemGranted = listOf(
            permissions.root() == "authorized",
            permissions.shizuku().name == "AVAILABLE",
            permissions.accessibility(),
            permissions.overlay(),
            notificationAccess,
            permissions.postNotifications(),
            permissions.installPackages()
        ).count { it }
        val hostGranted = listOf(
            permissions.packageQuery(),
            permissions.internet(),
            permissions.networkState(),
            permissions.clipboard(),
            permissions.mediaProjection()
        ).count { it }
        val syncLabel = stringResource(if (synced) R.string.synced else R.string.not_synced)
        val id = selected
        val validPage = destinations.firstOrNull { it.id == page }?.id ?: "home"
        val zh = resources.configuration.locales[0].language == "zh"
        fun launchLogExport(kind: String, filename: String) {
            pendingLogExport = kind to filename
            logExport.launch(filename)
        }
        LaunchedEffect(page) {
            if (validPage != page) page = validPage
        }
        LaunchedEffect(validPage, id) {
            if (validPage != "plugins" || id != null) {
                searching = false
                query = ""
            }
        }
        val selectedName = plugins.firstOrNull { it.descriptor().id() == id }?.descriptor()?.name() ?: id
        val pluginCategory = id?.let { pluginCategory(it, zh) }.orEmpty()
        val pageTitle = when {
            id != null -> "YPlugs"
            validPage == "home" -> "YPlugs"
            else -> destinations.first { it.id == validPage }.title
        }
        val pageSubtitle = if (id != null) {
            if (zh) "插件 · $selectedName · $pluginCategory"
            else "Plugin · $selectedName · $pluginCategory"
        } else BuildConfig.YCOMMON_SDK_VERSION

        val backAction: (() -> Unit)? = when {
            id != null -> ({ selected = null })
            else -> null
        }

        val logSheetPlugin = logSheetId?.let { pid -> plugins.firstOrNull { it.descriptor().id() == pid } }
        if (logSheetId != null && logSheetPlugin == null) {
            LaunchedEffect(logSheetId) { logSheetId = null }
        }
        logSheetPlugin?.let { item ->
            val d = item.descriptor()
            val info = YPlugsLogs.info(this@MainActivity, d.id())
            val logText = remember(logSheetId, logRefresh) { YPlugsLogs.read(this@MainActivity, d.id(), 256 * 1024) }
            YHostedBottomSheet(
                title = (if (zh) "插件日志 · " else "Plugin logs · ") + d.name(),
                onDismiss = { logSheetId = null }
            ) {
                Text(
                    d.version() + " · " + YPlugsLogs.formatSize(info.size) +
                        if (info.modified > 0) " · " + YPlugsLogs.formatTime(info.modified) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = yCommonCardGap().dp)
                )
                YSection("") {
                    if (logText.isBlank()) {
                        YHostedEmptyState(
                            title = if (zh) "暂无日志" else "No logs yet",
                            summary = if (zh) "插件运行后会产生日志" else "Logs appear after the plugin runs"
                        )
                    } else {
                        Box(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                            YHostedLogView(logText)
                        }
                    }
                    YHostedActionRow(
                        title = if (zh) "导出此插件完整日志" else "Export this plugin's full log",
                        summary = if (zh) "包含插件运行日志、插件诊断快照、LSPosed 日志和 Root 日志" else "Includes plugin runtime log, diagnostic snapshot, LSPosed logs and root logs",
                        icon = "export",
                        enabled = !busy,
                        onClick = {
                            logSheetId = null
                            launchLogExport(d.id(), YPlugsLogs.pluginExportName(d.id()))
                        }
                    )
                    YHostedActionRow(
                        title = if (zh) "清空此插件日志" else "Clear this plugin's log",
                        icon = "close",
                        tone = YHostedTone.DANGER,
                        enabled = !busy,
                        onClick = {
                            YPlugsLogs.clear(this@MainActivity, d.id())
                            logRefresh++
                            logSheetId = null
                        }
                    )
                    YHostedActionRow(
                        title = if (zh) "刷新日志" else "Refresh log",
                        icon = "refresh",
                        enabled = !busy,
                        onClick = { logRefresh++ }
                    )
                }
            }
        }
        val backupSheetPlugin = backupSheetId?.let { pid -> plugins.firstOrNull { it.descriptor().id() == pid } }
        if (backupSheetId != null && backupSheetPlugin == null) {
            LaunchedEffect(backupSheetId) { backupSheetId = null; backupStatus = null }
        }
        backupSheetPlugin?.let { item ->
            val d = item.descriptor()
            val pluginActive = runCatching { host.plugins.plugin(d.id()) != null }.getOrDefault(false)
            YHostedBottomSheet(
                title = (if (zh) "备份与恢复 · " else "Backup & restore · ") + d.name(),
                onDismiss = { backupSheetId = null; backupStatus = null }
            ) {
                Text(
                    d.version() + " · " + (if (pluginActive) (if (zh) "插件运行中" else "Plugin active") else (if (zh) "插件未启用" else "Plugin disabled")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = yCommonCardGap().dp)
                )
                YSection("") {
                    if (!pluginActive) {
                        YSummary(if (zh) "请先在插件卡片上启用此插件，再备份或恢复。" else "Enable this plugin from its card before backing up or restoring.")
                    }
                    backupStatus?.let { status ->
                        YSummary(status, color = MaterialTheme.colorScheme.primary)
                    }
                    YHostedActionRow(
                        title = if (zh) "备份此插件" else "Back up this plugin",
                        summary = if (zh) "导出插件配置与可迁移数据为 JSON 文件" else "Export plugin configuration and portable data as JSON",
                        icon = "download",
                        enabled = !busy && pluginActive,
                        onClick = {
                            val plugin = runCatching { host.plugins.plugin(d.id()) }.getOrNull()
                            if (plugin == null) {
                                backupStatus = if (zh) "请先启用插件" else "Enable the plugin first"
                            } else {
                                backupStatus = if (zh) "正在准备备份…" else "Preparing backup…"
                                var generated: String? = null
                                task(
                                    onSuccess = {
                                        val content = generated
                                        if (content == null) {
                                            backupStatus = if (zh) "备份失败" else "Backup failed"
                                        } else {
                                            pendingBackupContent = content
                                            backupStatus = null
                                            backupCreate.launch(YPlugsBackups.exportName(d.id()))
                                        }
                                    },
                                    onError = { error ->
                                        backupStatus = (if (zh) "备份失败：" else "Backup failed: ") + YPlugsBackups.errorText(error, zh)
                                    }
                                ) {
                                    val raw = YPlugsBackups.backup(plugin)
                                    generated = YPlugsBackups.wrapForExport(raw, d.id(), d.name(), d.version())
                                }
                            }
                        }
                    )
                    YHostedActionRow(
                        title = if (zh) "恢复此插件" else "Restore this plugin",
                        summary = if (zh) "选择备份文件，恢复配置与数据并重启插件" else "Choose a backup file, restore config and data, and restart the plugin",
                        icon = "restore",
                        tone = YHostedTone.WARNING,
                        enabled = !busy && pluginActive,
                        onClick = {
                            backupStatus = null
                            pendingRestorePluginId = d.id()
                            backupOpen.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                        }
                    )
                    YSummary(if (zh) "备份文件包含此插件的配置、历史或其他可迁移数据，可能含有账号令牌、下载地址等敏感信息，请妥善保管。" else "Backup files contain this plugin's configuration, history or other portable data, which may include account tokens or download URLs. Keep them safe.")
                }
            }
        }
        restoreCandidate?.let { candidate ->
            val descriptor = plugins.firstOrNull { it.descriptor().id() == candidate.pluginId }?.descriptor()
            val pluginActive = runCatching { host.plugins.plugin(candidate.pluginId) != null }.getOrDefault(false)
            AlertDialog(
                onDismissRequest = { if (!busy) restoreCandidate = null },
                title = { Text(if (zh) "恢复插件备份" else "Restore plugin backup") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            (descriptor?.name() ?: candidate.pluginId) +
                                (if (candidate.metadata.pluginVersion.isNotBlank()) " · " + candidate.metadata.pluginVersion else ""),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        val exported = if (candidate.metadata.exportedAt > 0L) {
                            YPlugsLogs.formatTime(candidate.metadata.exportedAt)
                        } else {
                            if (zh) "未知时间" else "unknown time"
                        }
                        Text(
                            (if (zh) "备份时间：" else "Exported: ") + exported +
                                " · " + YPlugsLogs.formatSize(candidate.metadata.size) +
                                " · " + (if (zh) "配置 " else "config ") + candidate.metadata.configKeys + (if (zh) " 项" else " keys") +
                                (if (candidate.metadata.hasData) (if (zh) " · 含插件数据" else " · includes plugin data") else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!pluginActive) {
                            Text(
                                if (zh) "请先启用此插件后再恢复。" else "Enable this plugin before restoring.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Text(
                            if (zh) "恢复会覆盖此插件当前的配置和可迁移数据，并重启插件。此操作不可撤销。"
                            else "Restore replaces this plugin's current configuration and portable data, then restarts the plugin. This cannot be undone.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !busy && pluginActive,
                        onClick = {
                            val cand = candidate
                            restoreCandidate = null
                            val plugin = runCatching { host.plugins.plugin(cand.pluginId) }.getOrNull()
                            if (plugin == null) {
                                backupStatus = if (zh) "请先启用插件" else "Enable the plugin first"
                            } else {
                                backupStatus = if (zh) "正在恢复…" else "Restoring…"
                                var summary: String? = null
                                task(
                                    onSuccess = { backupStatus = summary ?: if (zh) "已恢复" else "Restored" },
                                    onError = { error ->
                                        backupStatus = (if (zh) "恢复失败：" else "Restore failed: ") + YPlugsBackups.errorText(error, zh)
                                    }
                                ) {
                                    val result = YPlugsBackups.restore(plugin, cand.raw)
                                    val configKeys = result.optInt("configKeys", 0)
                                    val items = result.optInt("items", 0)
                                    host.plugins.stop(cand.pluginId)
                                    try {
                                        host.plugins.start(cand.pluginId)
                                    } catch (error: Exception) {
                                        throw IllegalStateException(
                                            (if (zh) "已恢复配置，但重启插件失败：" else "Restored, but plugin restart failed: ") +
                                                (error.message ?: error.javaClass.simpleName),
                                            error
                                        )
                                    }
                                    summary = if (zh) {
                                        "已恢复 $configKeys 项配置" + (if (items > 0) "和 $items 项数据" else "") + "，插件已重启"
                                    } else {
                                        "Restored $configKeys config value(s)" + (if (items > 0) " and $items item(s)" else "") + "; plugin restarted"
                                    }
                                }
                            }
                        }
                    ) { Text(if (zh) "恢复" else "Restore") }
                },
                dismissButton = {
                    TextButton(enabled = !busy, onClick = { restoreCandidate = null }) {
                        Text(stringResource(UiR.string.yc_hosted_cancel))
                    }
                }
            )
        }
        val sheetPlugin = manageSheetId?.let { mid -> plugins.firstOrNull { it.descriptor().id() == mid } }
        if (manageSheetId != null && sheetPlugin == null) {
            LaunchedEffect(manageSheetId) { manageSheetId = null }
        }
        sheetPlugin?.let { item ->
            val d = item.descriptor()
            val capabilities = d.capabilities()
            val grantedCount = capabilities.count { it.id() in grants[d.id()].orEmpty() }
            YHostedBottomSheet(
                title = d.name(),
                onDismiss = { manageSheetId = null }
            ) {
                Text(
                    d.version() + " · " + stringResource(R.string.plugin_permissions_title) + " " +
                        grantedCount + "/" + capabilities.size,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = yCommonCardGap().dp)
                )
                if (capabilities.isEmpty()) {
                    Text(
                        stringResource(R.string.plugin_manage_no_capabilities),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                YSection("") {
                    for (capability in capabilities) {
                        val granted = capability.id() in grants[d.id()].orEmpty()
                        YHostedActionRow(
                            title = capabilityLabel(capability.id()),
                            summary = capabilityPurpose(capability.id(), capability.purpose()),
                            value = stringResource(if (granted) R.string.granted else R.string.not_granted),
                            tone = if (granted) YHostedTone.SUCCESS else YHostedTone.WARNING,
                            icon = "status",
                            enabled = !busy && item.status() != "restart_required",
                            onClick = { capabilityPrompt = d.id() to capability.id() }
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

        YHostedScaffold(
            title = pageTitle,
            subtitle = pageSubtitle,
            onBack = backAction,
            actions = buildList {
                if (id == null && validPage == "plugins") {
                    add(
                        YHostedAction(
                            label = "",
                            icon = if (searching) "close" else "search",
                            onClick = Runnable {
                                searching = !searching
                                if (!searching) query = ""
                            }
                        )
                    )
                }
                add(
                    YHostedAction(
                        label = "",
                        icon = "refresh",
                        enabled = !busy,
                        onClick = Runnable { logRefresh++; task { } }
                    )
                )
            },
            busy = busy,
            banner = message?.let { text ->
                { YPlugsBanner(text = text, tone = YHostedTone.DANGER) }
            }
        ) {
            if (id != null) {
                YHostedPluginPage(
                    store = host.plugins,
                    id = id,
                    fallback = { message -> YEmptyState(message) },
                    chrome = YHostedPluginChrome(id, selectedName ?: id, pluginCategory)
                )
            } else {
                YPlugsNavigationShell(
                    items = destinations,
                    selectedId = validPage,
                    onSelect = { selected = null; manageSheetId = null; page = it.id }
                ) { current ->
                    when (current ?: validPage) {
                        "home" -> YPage {
                            YPlugsBanner(
                                text = stringResource(R.string.status_note),
                                tone = YHostedTone.NEUTRAL
                            )
                            YSection(stringResource(R.string.device_and_module)) {
                                YHostedActionRow(
                                    title = stringResource(R.string.root_permission),
                                    summary = rootLabel,
                                    icon = "shield",
                                    tone = if (permissions.root() == "authorized") YHostedTone.SUCCESS else YHostedTone.NEUTRAL,
                                    enabled = !busy,
                                    onClick = { task { host.services.probeRootExplicitly() } }
                                )
                                YHostedValueRow(
                                    stringResource(R.string.module_version),
                                    BuildConfig.VERSION_NAME + " · " + BuildConfig.VERSION_CODE
                                )
                                YHostedValueRow(
                                    label = "Common SDK",
                                    value = BuildConfig.YCOMMON_SDK_VERSION,
                                    tone = YHostedTone.INFO
                                )
                                YHostedValueRow(stringResource(R.string.device_model), deviceLabel)
                                YHostedValueRow(stringResource(R.string.android_version), androidLabel)
                            }
                            YSection(stringResource(R.string.overview)) {
                                TonalCollapsibleSection(
                                    title = stringResource(R.string.framework_sync),
                                    summary = frameworkLabel + " · " + syncLabel + " · " + stringResource(R.string.scope_targets) + " " + scopeCount,
                                    expanded = expandedStatusGroup == "framework",
                                    onToggle = { open -> expandedStatusGroup = if (open) "framework" else null }
                                ) {
                                    YHostedValueRow(
                                        label = "LSPosed API 102",
                                        value = frameworkLabel,
                                        tone = if (connected) YHostedTone.SUCCESS else YHostedTone.WARNING
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.sync_status),
                                        value = syncLabel,
                                        tone = if (synced) YHostedTone.SUCCESS else YHostedTone.WARNING
                                    )
                                    YHostedValueRow(stringResource(R.string.scope_targets), scopeCount.toString())
                                    YHostedValueRow(
                                        label = "Common SDK",
                                        value = BuildConfig.YCOMMON_SDK_VERSION,
                                        tone = YHostedTone.INFO
                                    )
                                }
                                YDivider()
                                TonalCollapsibleSection(
                                    title = stringResource(R.string.system_permissions),
                                    summary = stringResource(R.string.granted_count, systemGranted, 7),
                                    expanded = expandedStatusGroup == "system",
                                    onToggle = { open -> expandedStatusGroup = if (open) "system" else null }
                                ) {
                                    YHostedValueRow(
                                        label = "Root",
                                        value = rootLabel,
                                        tone = if (permissions.root() == "authorized") YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = "Shizuku",
                                        value = shizukuLabel,
                                        tone = if (permissions.shizuku().name == "AVAILABLE") YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.accessibility),
                                        value = stringResource(if (permissions.accessibility()) R.string.granted else R.string.not_granted),
                                        summary = if (permissions.accessibility()) {
                                            stringResource(if (permissions.accessibilityConnected()) R.string.accessibility_connected else R.string.accessibility_disconnected)
                                        } else "",
                                        tone = if (permissions.accessibility()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.overlay),
                                        value = stringResource(if (permissions.overlay()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.overlay()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.notification_listener),
                                        value = stringResource(if (notificationAccess) R.string.granted else R.string.not_granted),
                                        tone = if (notificationAccess) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.notifications),
                                        value = stringResource(if (permissions.postNotifications()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.postNotifications()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_install_packages),
                                        value = stringResource(if (permissions.installPackages()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.installPackages()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                }
                                YDivider()
                                TonalCollapsibleSection(
                                    title = stringResource(R.string.host_capabilities),
                                    summary = stringResource(R.string.granted_count, hostGranted, 5),
                                    expanded = expandedStatusGroup == "host",
                                    onToggle = { open -> expandedStatusGroup = if (open) "host" else null }
                                ) {
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_package_query),
                                        value = stringResource(if (permissions.packageQuery()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.packageQuery()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_internet),
                                        value = stringResource(if (permissions.internet()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.internet()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_network_state),
                                        value = stringResource(if (permissions.networkState()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.networkState()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_clipboard),
                                        value = stringResource(if (permissions.clipboard()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.clipboard()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_media_projection),
                                        value = stringResource(if (permissions.mediaProjection()) R.string.granted else R.string.not_granted),
                                        tone = if (permissions.mediaProjection()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                }
                                YDivider()
                                TonalCollapsibleSection(
                                    title = stringResource(R.string.plugin_stats),
                                    summary = "$enabledCount $enabledLabel · $issueCount ${stringResource(R.string.plugin_issues)} · $grantedCapabilities/$totalCapabilities",
                                    expanded = expandedStatusGroup == "plugins",
                                    onToggle = { open -> expandedStatusGroup = if (open) "plugins" else null }
                                ) {
                                    YHostedValueRow(stringResource(R.string.installed), plugins.size.toString())
                                    YHostedValueRow(stringResource(R.string.enabled), enabledCount.toString())
                                    YHostedValueRow(stringResource(R.string.disabled), disabledCount.toString())
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_issues),
                                        value = issueCount.toString(),
                                        tone = if (issueCount > 0) YHostedTone.WARNING else YHostedTone.NEUTRAL
                                    )
                                    YHostedValueRow(
                                        label = stringResource(R.string.plugin_capability_grants),
                                        value = grantedCapabilities.toString() + "/" + totalCapabilities,
                                        tone = if (totalCapabilities > 0 && grantedCapabilities == totalCapabilities) YHostedTone.SUCCESS else YHostedTone.NEUTRAL
                                    )
                                }
                            }
                            YSection(stringResource(R.string.quick_actions)) {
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
                            YSection(stringResource(R.string.diagnostics)) {
                                YHostedActionRow(
                                    title = stringResource(R.string.export),
                                    summary = stringResource(R.string.export_note),
                                    icon = "export",
                                    enabled = !busy,
                                    onClick = { export.launch("YPlugs-diagnostic.zip") }
                                )
                                YHostedActionRow(
                                    title = if (zh) "导出 YPlugs 完整日志" else "Export YPlugs complete log",
                                    summary = if (zh) "宿主运行日志、诊断信息、LSPosed 与 Root 日志" else "Host logs, diagnostics, LSPosed and root logs",
                                    icon = "export",
                                    enabled = !busy,
                                    onClick = { launchLogExport("yplugs", YPlugsLogs.rootExportName("YPlugs")) }
                                )
                            }
                        }
                        "plugins" -> {
                            YPage {
                                    if (searching) {
                                        YHostedSearchBar(query = query, onQueryChange = { query = it })
                                    } else {
                                        YSection("") {
                                            YHostedActionRow(
                                                title = stringResource(R.string.install_plugin),
                                                summary = stringResource(R.string.install_note),
                                                icon = "download",
                                                enabled = !busy,
                                                onClick = { install.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) }
                                            )
                                        }
                                    }
                                    val chipIds = buildList {
                                        add("all")
                                        add("enabled")
                                        add("disabled")
                                        if (issueCount > 0) add("issue")
                                    }
                                    val effectiveFilter = if (filter == "issue" && issueCount == 0) "all" else filter
                                    LaunchedEffect(issueCount) {
                                        if (issueCount == 0 && filter == "issue") filter = "all"
                                    }
                                    val chipLabels = buildList {
                                        add(stringResource(R.string.filter_all) + " " + plugins.size)
                                        add(enabledLabel + " " + enabledCount)
                                        add(disabledLabel + " " + disabledCount)
                                        if (issueCount > 0) add(stringResource(R.string.plugin_issues) + " " + issueCount)
                                    }
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(yCommonLabelGap().dp)
                                    ) {
                                        Box(Modifier.weight(1f)) {
                                            YHostedSegmented(
                                                labels = chipLabels,
                                                selected = chipIds.indexOf(effectiveFilter).coerceAtLeast(0),
                                                onSelect = { index -> filter = chipIds.getOrElse(index) { "all" } }
                                            )
                                        }
                                        YIconButton(
                                            icon = if (pluginViewMode == "grid") "menu" else "grid",
                                            contentDescription = stringResource(
                                                if (pluginViewMode == "grid") R.string.plugin_view_switch_to_list
                                                else R.string.plugin_view_switch_to_grid
                                            ),
                                            onClick = { pluginViewMode = if (pluginViewMode == "grid") "list" else "grid" },
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    val visible = plugins.filter { item ->
                                        val d = item.descriptor()
                                        val matchesQuery = query.isBlank() ||
                                            d.name().contains(query, true) ||
                                            d.id().contains(query, true) ||
                                            pluginCategory(d.id(), zh).contains(query, true)
                                        val matchesFilter = when (effectiveFilter) {
                                            "enabled" -> item.enabled()
                                            "disabled" -> !item.enabled()
                                            "issue" -> pluginHasIssue(item.status())
                                            else -> true
                                        }
                                        matchesQuery && matchesFilter
                                    }.sortedWith(
                                        compareByDescending<YHostedPluginStore.State> { pluginHasIssue(it.status()) }
                                            .thenByDescending { it.enabled() }
                                            .thenBy { it.descriptor().name().lowercase() }
                                    )
                                    if (visible.isEmpty()) {
                                        YSection("") { YEmptyState(stringResource(if (plugins.isEmpty()) R.string.no_plugins else R.string.no_results)) }
                                    } else if (pluginViewMode == "grid") {
                                        for (rowItems in visible.chunked(2)) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(yCommonCardGap().dp),
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                for (item in rowItems) {
                                                    val d = item.descriptor()
                                                    val capabilities = d.capabilities()
                                                    val grantedCount = capabilities.count { it.id() in grants[d.id()].orEmpty() }
                                                    val missingCount = capabilities.size - grantedCount
                                                    Box(Modifier.weight(1f)) {
                                                        YSection("") {
                                                            PluginCardHeader(
                                                                name = d.name(),
                                                                summary = d.version() + " · " + pluginStateLabel(item.status()),
                                                                openEnabled = item.enabled() && !busy,
                                                                onOpen = { selected = d.id() },
                                                                checked = item.enabled(),
                                                                onCheckedChange = { enable ->
                                                                    task { if (enable) host.plugins.start(d.id()) else host.plugins.stop(d.id()) }
                                                                },
                                                                switchEnabled = !busy && item.status() != "restart_required" &&
                                                                    item.status() != "legacy_update_required"
                                                            )
                                                            PluginManageTileRow(
                                                                title = stringResource(R.string.plugin_manage_row),
                                                                value = if (capabilities.isEmpty()) "" else grantedCount.toString() + "/" + capabilities.size,
                                                                tone = if (missingCount > 0) YHostedTone.WARNING else if (capabilities.isNotEmpty()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL,
                                                                enabled = !busy,
                                                                onClick = { manageSheetId = d.id() }
                                                            )
                                                            val logInfo = YPlugsLogs.info(this@MainActivity, d.id())
                                                            PluginManageTileRow(
                                                                title = stringResource(R.string.plugin_logs_row),
                                                                value = YPlugsLogs.formatSize(logInfo.size),
                                                                tone = if (logInfo.size > 0) YHostedTone.INFO else YHostedTone.NEUTRAL,
                                                                enabled = !busy,
                                                                icon = "archive",
                                                                onClick = { logSheetId = d.id() }
                                                            )
                                                            PluginManageTileRow(
                                                                title = stringResource(R.string.plugin_backup_row),
                                                                value = "",
                                                                tone = YHostedTone.NEUTRAL,
                                                                enabled = !busy,
                                                                icon = "restore",
                                                                onClick = {
                                                                    backupStatus = null
                                                                    backupSheetId = d.id()
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    } else {
                                        for (item in visible) {
                                            val d = item.descriptor()
                                            val capabilities = d.capabilities()
                                            val grantedCount = capabilities.count { it.id() in grants[d.id()].orEmpty() }
                                            val missingCount = capabilities.size - grantedCount
                                            YSection("") {
                                                PluginCardHeader(
                                                    name = d.name(),
                                                    summary = d.version() + " · " + pluginStateLabel(item.status()) + " · " + pluginCategory(d.id(), zh),
                                                    openEnabled = item.enabled() && !busy,
                                                    onOpen = { selected = d.id() },
                                                    checked = item.enabled(),
                                                    onCheckedChange = { enable ->
                                                        task { if (enable) host.plugins.start(d.id()) else host.plugins.stop(d.id()) }
                                                    },
                                                    switchEnabled = !busy && item.status() != "restart_required" &&
                                                        item.status() != "legacy_update_required"
                                                )
                                                YHostedActionRow(
                                                    title = stringResource(R.string.plugin_manage_row),
                                                    summary = when {
                                                        capabilities.isEmpty() -> stringResource(R.string.plugin_manage_no_capabilities)
                                                        missingCount > 0 -> stringResource(R.string.plugin_manage_missing_short, missingCount)
                                                        else -> ""
                                                    },
                                                    value = if (capabilities.isEmpty()) "" else grantedCount.toString() + "/" + capabilities.size,
                                                    icon = "shield",
                                                    tone = if (missingCount > 0) YHostedTone.WARNING else if (capabilities.isNotEmpty()) YHostedTone.SUCCESS else YHostedTone.NEUTRAL,
                                                    enabled = !busy,
                                                    onClick = { manageSheetId = d.id() }
                                                )
                                                val logInfo = YPlugsLogs.info(this@MainActivity, d.id())
                                                YHostedActionRow(
                                                    title = stringResource(R.string.plugin_logs_row),
                                                    summary = if (zh) "查看日志、导出完整日志或清空" else "View, export or clear logs",
                                                    value = YPlugsLogs.formatSize(logInfo.size),
                                                    icon = "archive",
                                                    tone = if (logInfo.size > 0) YHostedTone.INFO else YHostedTone.NEUTRAL,
                                                    enabled = !busy,
                                                    onClick = { logSheetId = d.id() }
                                                )
                                                YHostedActionRow(
                                                    title = stringResource(R.string.plugin_backup_row),
                                                    summary = if (zh) "单独备份或恢复此插件的配置与数据" else "Back up or restore this plugin's config and data",
                                                    icon = "restore",
                                                    enabled = !busy,
                                                    onClick = {
                                                        backupStatus = null
                                                        backupSheetId = d.id()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                        }
                        "permissions" -> YPlugsPermissionCenter(
                            groups = listOf(
                                YHostedPermissionGroup(
                                    title = "LSPosed API 102",
                                    items = listOf(
                                        YHostedPermissionItem(
                                            id = "framework",
                                            title = frameworkLabel,
                                            description = stringResource(R.string.scope_note),
                                            granted = connected,
                                            actionLabel = stringResource(R.string.scope_request),
                                            onAction = Runnable {
                                                if (busy) return@Runnable
                                                if (!connected) {
                                                    message = getString(R.string.lsposed_not_connected)
                                                } else {
                                                    val scopes = (host.hookService.desiredPackages() + recommendedScopes).distinct()
                                                    task { check(host.hookService.requestScope(scopes)) { getString(R.string.unavailable) } }
                                                }
                                            }
                                        )
                                    )
                                ),
                                YHostedPermissionGroup(
                                    title = stringResource(R.string.system_permissions),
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
                        "settings" -> YPage {
                            SettingsPage(locale)
                        }
                    }
                }
            }
        }
    }
}

private data class PluginRestoreCandidate(
    val pluginId: String,
    val raw: String,
    val metadata: YPlugsBackups.Metadata
)

@Composable
private fun PluginCardHeader(
    name: String,
    summary: String,
    openEnabled: Boolean,
    onOpen: () -> Unit,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchEnabled: Boolean
) {
    Row(
        Modifier.fillMaxWidth().padding(
            start = yCommonCardPaddingH().dp,
            end = yCommonCardPaddingH().dp,
            top = yCommonRowVertical().dp,
            bottom = yCommonRowVertical().dp
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier.weight(1f)
                .clickable(enabled = openEnabled, onClick = onOpen)
                .alpha(if (openEnabled) 1f else 0.55f)
                .padding(vertical = 2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                YIcon(
                    "chevron-right",
                    Modifier.padding(start = 2.dp).size(12.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        YCompactSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = switchEnabled,
            modifier = Modifier.padding(start = yCommonControlGap().dp)
        )
    }
}

@Composable
private fun PluginManageTileRow(
    title: String,
    value: String,
    tone: YHostedTone,
    enabled: Boolean,
    icon: String = "shield",
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.55f)
            .padding(horizontal = yCommonCardPaddingH().dp, vertical = yCommonRowVertical().dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        YIcon(icon, Modifier.size(18.dp), pluginToneColor(tone))
        Text(
            title,
            modifier = Modifier.weight(1f).padding(start = yCommonControlGap().dp),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (value.isNotBlank()) {
            Text(
                value,
                modifier = Modifier.padding(start = yCommonLabelGap().dp),
                style = MaterialTheme.typography.labelLarge,
                color = pluginToneColor(tone),
                maxLines = 1
            )
        }
        YIcon("chevron-right", Modifier.padding(start = 4.dp).size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun pluginToneColor(tone: YHostedTone): Color = when (tone) {
    YHostedTone.SUCCESS -> MaterialTheme.colorScheme.primary
    YHostedTone.WARNING -> MaterialTheme.colorScheme.tertiary
    YHostedTone.DANGER -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun YPlugsNavigationShell(
    items: List<YHostedNavItem>,
    selectedId: String?,
    onSelect: (YHostedNavItem) -> Unit,
    content: @Composable (String?) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= 720.dp
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(
                        Modifier.width(80.dp).padding(vertical = yCommonRowVertical().dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        items.forEach { item ->
                            val active = item.id == selectedId
                            Surface(
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.padding(yCommonLabelGap().dp).clickable { onSelect(item) }
                            ) {
                                val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                Column(
                                    Modifier.padding(horizontal = yCommonCardPaddingV().dp, vertical = yCommonRowVertical().dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    YIcon(item.icon, Modifier.size(yCommonIconSize().dp), tint)
                                    Text(item.title, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
                                    if (item.badge.isNotBlank()) Text(item.badge, style = MaterialTheme.typography.labelSmall, color = tint)
                                }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxSize()) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) { content(selectedId) }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) { content(selectedId) }
                }
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        items.forEach { item ->
                            val active = item.id == selectedId
                            val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            Column(
                                Modifier.weight(1f).clickable { onSelect(item) }.padding(vertical = yCommonRowVertical().dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                YIcon(item.icon, Modifier.size(yCommonIconSize().dp), tint)
                                Text(item.title, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
                                if (item.badge.isNotBlank()) Text(item.badge, style = MaterialTheme.typography.labelSmall, color = tint)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YPlugsPermissionCenter(
    groups: List<YHostedPermissionGroup>,
    onRefresh: (() -> Unit)? = null
) {
    YPage {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val all = groups.flatMap { it.items }
            Text(
                stringResource(R.string.permissions_tab) + " " + all.count { it.granted } + "/" + all.size,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium
            )
            if (onRefresh != null) {
                TextButton(onClick = onRefresh) { Text(stringResource(R.string.refresh)) }
            }
        }
        groups.forEach { group ->
            YSection(group.title) {
                group.items.forEachIndexed { index, item ->
                    if (index > 0) {
                        Box(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = yCommonCardPaddingH().dp)
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(
                            horizontal = yCommonCardPaddingH().dp,
                            vertical = yCommonRowVertical().dp
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.bodyLarge)
                            if (item.description.isNotBlank()) {
                                Text(
                                    item.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            stringResource(if (item.granted) R.string.granted else R.string.not_granted),
                            modifier = Modifier.padding(start = yCommonControlGap().dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (item.granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                        item.onAction?.let { action ->
                            TextButton(onClick = { action.run() }) {
                                Text(item.actionLabel.ifBlank { stringResource(R.string.refresh) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YPlugsBanner(text: String, tone: YHostedTone = YHostedTone.NEUTRAL) {
    val appearance = yCommonAppearance()
    val background = if (tone == YHostedTone.DANGER) {
        Color(appearance.danger).copy(alpha = 0.14f)
    } else MaterialTheme.colorScheme.surface
    val foreground = when (tone) {
        YHostedTone.DANGER -> MaterialTheme.colorScheme.error
        YHostedTone.WARNING -> MaterialTheme.colorScheme.tertiary
        YHostedTone.SUCCESS -> MaterialTheme.colorScheme.primary
        YHostedTone.ACCENT, YHostedTone.INFO -> MaterialTheme.colorScheme.primary
        YHostedTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(yCommonCardRadius().dp),
        color = background
    ) {
        Row(
            Modifier.padding(horizontal = yCommonCardPaddingH().dp, vertical = yCommonCardPaddingV().dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = foreground)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YPlugsPercentDialog(
    title: String,
    minimum: Int,
    maximum: Int,
    initial: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
    unit: String = "%"
) {
    val low = minOf(minimum, maximum)
    val high = maxOf(minimum, maximum)
    var value by remember(low, high, initial) { mutableStateOf(initial.coerceIn(low, high)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "$value$unit",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 34.dp) {
                    Slider(
                        value = value.toFloat(),
                        onValueChange = { value = it.toInt().coerceIn(low, high) },
                        valueRange = low.toFloat()..high.toFloat(),
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                        thumb = {
                            Box(Modifier.size(18.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        },
                        track = { state ->
                            val fraction = state.coercedValueAsFraction.coerceIn(0f, 1f)
                            Box(
                                Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(2.5.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(RoundedCornerShape(2.5.dp))
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value); onDismiss() }) {
                Text(stringResource(UiR.string.yc_hosted_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.yc_hosted_cancel)) }
        }
    )
}

private data class ExpandedToneColors(
    val header: Color,
    val body: Color,
    val title: Color,
    val summary: Color,
    val divider: Color
)

@Composable
private fun expandedToneColors(): ExpandedToneColors {
    val appearance = yCommonAppearance()
    val tone = UiPalette.expandedColors(appearance.surface, appearance.accent, appearance.secondary)
    val dividerRgb = blendRgb(tone.body, appearance.secondary, if (appearance.dark) .23f else .22f)
    return ExpandedToneColors(
        header = Color(0xFF000000.toInt() or tone.header),
        body = Color(0xFF000000.toInt() or tone.body),
        title = Color(0xFF000000.toInt() or tone.title),
        summary = Color(0xFF000000.toInt() or tone.summary),
        divider = Color(0xFF000000.toInt() or dividerRgb)
    )
}

private fun blendRgb(a: Int, b: Int, f: Float): Int {
    fun channel(shift: Int): Int = (((a shr shift and 0xFF) * (1 - f) + (b shr shift and 0xFF) * f).toInt() shl shift)
    return channel(16) or channel(8) or channel(0)
}

@Composable
private fun TonalCollapsibleSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: (Boolean) -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val tone = expandedToneColors()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .background(if (expanded) tone.header else Color.Transparent)
                .clickable { onToggle(!expanded) }
                .padding(horizontal = yCommonCardPaddingH().dp, vertical = yCommonCardPaddingV().dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (expanded) tone.title else MaterialTheme.colorScheme.primary
                )
                if (summary.isNotBlank()) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (expanded) tone.summary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            YIcon(
                "chevron-down",
                Modifier.padding(start = yCommonLabelGap().dp).size(yCommonSmallIconSize().dp)
                    .rotate(if (expanded) 180f else 0f),
                if (expanded) tone.summary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().background(tone.body)) {
                Box(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = yCommonCardPaddingH().dp)
                        .height(1.dp)
                        .background(tone.divider)
                )
                Column(Modifier.fillMaxWidth(), content = content)
            }
        }
    }
}

private data class SettingsMetric(
    val key: String,
    val label: String,
    val value: Int,
    val range: IntRange,
    val apply: (Int) -> Unit
)

private val nativeLanguageLabels = mapOf(
    "zh-Hans" to "简体中文",
    "zh-Hant" to "繁體中文",
    "en" to "English",
    "ja" to "日本語",
    "ko" to "한국어",
    "de" to "Deutsch",
    "fr" to "Français",
    "es" to "Español",
    "pt" to "Português",
    "ru" to "Русский"
)

private fun pluginHasIssue(status: String): Boolean =
    status == "restart_required" || status == "legacy_update_required" ||
        status == "startup_interrupted" || status == "start_failed"

private fun pluginCategory(id: String, zh: Boolean): String = when (id) {
    "ydiag", "ynotify" -> if (zh) "诊断与记录" else "Diagnostics & history"
    "ytaskmanager" -> if (zh) "性能与系统监控" else "System monitor"
    "yfiles", "ydownload" -> if (zh) "文件与传输" else "Files & transfer"
    "yparam", "ypower", "yentrycleaner" -> if (zh) "系统增强" else "System enhancement"
    "yfloat" -> if (zh) "悬浮交互" else "Floating interaction"
    "yminiguard" -> if (zh) "守护保活" else "Keep-alive"
    "ynfc" -> if (zh) "硬件与卡模拟" else "NFC & cards"
    else -> if (zh) "插件" else "Plugin"
}
