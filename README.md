# YPlugs

独立 Android 插件管理器，仅一个 `:app`。参考 [YSuite main 的宿主管理器](https://github.com/yagay/YSuite/tree/3fe59c48f8fbab4956165e58008a0bc5cfeb84b2/suite/YSuite)，
尤其是 ExtensionManager / ExtensionPageClient、管理首页、权限与诊断设计。
本工程不打包任何业务插件，不依赖 YSuite，不维护插件名单，不复制其公共库。

- 自动发现符合管理器协议的独立 APK，按包名、插件 ID、版本和安装 epoch 识别。
- 安装和更新：SAF 选择 APK，私有缓存有大小限制，验证协议、签名、组件边界和防降级；由 Android 确认。
- 独立卸载：Android 系统确认；启停是管理器会话授权，禁用不等同于 Android 强制停止第三方进程。
- 原生 Compose 页面：限长 Messenger 消息，签名权限、发送 UID、nonce、超时验证，插件代码不进入宿主进程。
- 包更新/替换、重新安装、移除会刷新列表和废弃旧页面；插件页面调用失败后禁用，允许手动恢复。不是对正在运行的 DEX/Hook 的热替换。
- 独立权限页：安装权限、用户主动 Root 检测（YCommon 固定 id -u 命令）。不自动请求 LSPosed、Shizuku、无障碍等未使用权限。
- 公共日志：初始化 YCommon SDK，记录管理操作、异常和扫描事件、导出受限 ZIP。无插件页面内容或诊断内容通过 IPC 返回给插件。
- 仅 manager APK 使用 `com.yagay.yplugs`，没有 preview 包名、内置插件或兼容桥。

## 构建

JDK 17、Gradle 9.4.1、AGP 9.2.1、API 37，min API 31。CI 只构建 arm64 Debug，纯 Kotlin/Java APK 本身无需原生 ABI。
YCommon 采用锁定的 1.0.0-rc.2 Maven BOM + core。无源码镜像，无 YSuite libs。
在相邻的 YCommon 仓库 checkout `ycommon.lock.json` 指定提交，执行

```sh
gradle -p ../YCommon/common-build publishSdk
gradle :app:testDebugUnitTest :app:assembleDebug
# 可通过 -PycommonRepository=/absolute/path 修改 Maven SDK 位置
```

GitHub Actions 自动构建和上传 Debug APK。没有提交发布密钥；不同 CI 的默认 Debug 签名不能假定一致。
将来插件 APK 与管理器必须使用相同可信签名，正式发布时配置独立的长期签名策略。

## 新插件协议（仅文档，当前无插件源码）

- Application ID 由插件自行选择，不允许与管理器重复。
- 单独 APK、无 launcher / Activity / receiver / provider / 请求的 Android 权限 / LSPosed 元数据。
- 唯一 exported Service：action `com.yagay.yplugs.plugin.BIND`，permission `com.yagay.yplugs.permission.BIND_PLUGIN`。
- Service metadata: `com.yagay.yplugs.plugin.ID` (正则 `[a-z][a-z0-9_-]{1,63}`)，`com.yagay.yplugs.plugin.PROTOCOL` (整数 1)。
- Messenger 请求 what=1，replyTo，data nonce、locale；响应 what=2，data nonce（原值）、title（非空 ≤100 字符）、body（≤4000 字符）、可选 host_action（仅 diagnostics.export）。服务端还必须独立验证调用方包名、UID 和签名。
- 现有 YSuite extension 的 action/签名权限/宿主身份不同，普通独立 App 也不符合该协议。需要以后单独接入 YPlugs；没有声称原 APK 可以直接运行。
- 暂无业务插件、插件市场、在线仓库、任意原生控件层次嵌入或通用特权代理。后续按实际业务协议添加受授权的能力接口，不让插件任意调用管理器的 Root 或系统权限。
