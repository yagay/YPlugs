# YPlugs
Single Android host and single LSPosed 102 entry for YCommon hosted plugins. No YSuite dependency or business plugins in the APK. The old independent APK/Messenger extension protocol is removed. The new host admits signed .yplugin bundles via YCommon, renders a trusted plugin's Compose hosted page (YHostedComposePlugin through YHostedPluginPage) inside its own Activity, and publishes explicit target plugin configuration and observation requests to LSPosed via YCommon. No direct framework access is given to dynamically loaded code.

The Common runtime supports signed single-DEX packages, target-process DEX transport and framework-neutral hook callbacks; V2 additionally supports isolated host resource APKs, assets and ARM64 native libraries. New target code requires process restart, while disabling or changing generation bypasses existing callbacks after successful publication. Native replacement and target-process delivery of resources are not guaranteed. The eleven business plugins from YPlugins have been migrated to Compose-only hosted pages; migration audit reports all eleven complete. Core hosted flows for YNotify, YTaskManager and YPower (including hosted target-process DEX delivery) have been exercised on device, while remaining plugin pages and OEM-specific paths still require per-device verification. Old APK extensions are not compatible. Previously enabled plugins are restored on a host worker with interrupted-start recovery and explicit previous-package rollback; post-start native/target crashes still need further work. The host does not request Root or other privileged access merely by installing a package.

Plugin capability grants and host system permissions are separate. Tapping a capability row opens a dialog with a compact plugin-capability switch that only grants or revokes that plugin capability; it never triggers a system permission request. If YPlugs itself lacks the matching system permission, the dialog points to the Status permission center, where Root, Shizuku, accessibility, overlay, notification listener and other host permissions are requested. Plugin permission pages open the capability dialog directly and route system-permission rows to the same Status center.


The host now uses the full Common 1.0.0-rc.40 hosted SDK profile; its resolved
fourteen-module classpath (including optional files/sync/security/package)
is exported and checked in CI. YCommon owns permission state, explicit Root/Shizuku authorization, overlay,
notification/accessibility metadata bridges, hosted file/transfer/device
services, capability broker/client transport, configuration, cache, HTTP,
event bus, locale and crash logs. The host
manifest explicitly opts in to accessibility node access and event publishing
for the hosted accessibility service; plugins still need both the capability
grant and the Android accessibility connection.

The manager uses the Compose-only hosted UI layer from YCommon rc.40:
adaptive navigation shell, hosted scaffold and banners, metric grid, hosted
search bar with filter chips, hosted switch/action/value rows, permission
center, diagnostic center and confirm dialogs, with the shared palette/density,
icon registry, settings, YHostedPluginPage plugin container and language
picker. Plugins render their own Compose pages through YHostedComposePlugin;
no native View page container remains. Five destinations separate overview,
installed plugins, permission center, diagnostics and settings. Plugin
capabilities include host events, clipboard, accessibility, media projection,
post notifications, package query, install packages and network state in
addition to the original root/documents/target/overlay/internet set. The legacy
YSuite framework is not a dependency.
