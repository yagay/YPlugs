# YPlugs
Single Android host and single LSPosed 102 entry for YCommon hosted plugins. No YSuite dependency or business plugins in the APK. The old independent APK/Messenger extension protocol is removed. The new host admits signed .yplugin bundles via YCommon, renders a trusted plugin's native View inside its own Activity, and publishes explicit target plugin configuration and observation requests to LSPosed via YCommon. No direct framework access is given to dynamically loaded code.

The Common runtime supports signed single-DEX packages, target-process DEX transport and framework-neutral hook callbacks; V2 additionally supports isolated host resource APKs, assets and ARM64 native libraries. New target code requires process restart, while disabling or changing generation bypasses existing callbacks after successful publication. Native replacement and target-process delivery of resources are not guaranteed. The eleven business ports from YPlugins are not yet complete or device-validated. Old APK extensions are not compatible. Previously enabled plugins are restored on a host worker with interrupted-start recovery and explicit previous-package rollback; post-start native/target crashes still need further work. The host does not request Root or other privileged access merely by installing a package.

The host now uses the full Common hosted SDK profile; its resolved nine-module
classpath is exported and checked in CI. YCommon owns permission state,
explicit Root/Shizuku authorization, overlay, notification/accessibility metadata
bridges, configuration, cache, HTTP, event bus, locale and crash logs. These
are shared capabilities, not evidence of a completed business-plugin port.

The manager uses the Common dashboard, shared palette/density, icon registry,
cards, settings, search, native page container and language picker. Four pages
separate overview, installed plugins, status/permissions/diagnostics and settings.
The legacy YSuite framework is not a dependency.
