# YPlugs
Single Android host and single LSPosed 102 entry for YCommon hosted plugins. No YSuite dependency or business plugins in the APK. The old independent APK/Messenger extension protocol is removed. The new host admits signed .yplugin bundles via YCommon, renders a trusted plugin's native View inside its own Activity, and publishes explicit observation requests to LSPosed via YCommon. No direct framework access is given to dynamically loaded code.

This is the first hosted runtime integration. V1 supports signed single-DEX packages and exact no-argument observation rules. Full Hook mutation, native library/resources, process isolation, the eleven ports from YPlugins are not implemented or validated by this change. Old APK extensions are not compatible. Previously enabled plugins are restored on a host worker with interrupted-start recovery and explicit previous-package rollback; post-start target crashes still need further work. The host does not request Root or other privileged access merely by installing a package.

The host now uses the full Common hosted SDK profile; its resolved nine-module
classpath is exported and checked in CI. YCommon owns permission state,
explicit Root/Shizuku authorization, overlay, notification/accessibility metadata
bridges, configuration, cache, HTTP, event bus, locale and crash logs. These
are shared capabilities, not evidence of a completed business-plugin port.

The manager uses the Common dashboard, shared palette/density, icon registry,
cards, settings, search, native page container and language picker. Four pages
separate overview, installed plugins, status/permissions/diagnostics and settings.
The legacy YSuite framework is not a dependency.
