# 鸣潮画质助手（Wuthering Visuals）

鸣潮画质助手是一款面向 Android 的《鸣潮》画质配置工具。它能识别已安装的游戏区服，通过 Shizuku 或 Root 应用本地配置预设，也支持通过 Root 和 LSPosed 调整游戏内画质与帧率。项目为独立社区项目。

[获取源码](https://github.com/Droprains-hub/wuthering-visuals/releases) · [反馈问题](https://github.com/Droprains-hub/wuthering-visuals/issues) · [参与开发](CONTRIBUTING.md)

## 版本与支持范围

| 项目 | 当前版本 |
| --- | --- |
| 助手版本 | `v3.8.6.2`（`versionCode 3862`） |
| 应用包名 | `com.wuwa.config.manager` |
| 系统要求 | Android 7.0（API 24）及以上，目标 Android 16（API 36） |
| 界面 | 简体中文，支持手机和平板布局，提供极光和 MD3 浅色主题 |
| GitHub Release | GitHub 生成的源码 ZIP 和 TAR.GZ |

| 游戏区服 | Android 包名 |
| --- | --- |
| 国服 | `com.kurogame.mingchao` |
| 哔哩哔哩服（B 服） | `com.kurogame.mingchao.bilibili` |
| 国际服 | `com.kurogame.wutheringwaves.global` |

助手根据包名识别安装状态。设备同时装有多个区服时，请在配置页确认目标后再操作。

## 两套配置方案

| 方案 | 所需权限 | 应用方式 |
| --- | --- | --- |
| 免 Root 方案 | 已启动并授权的 Shizuku，或已授权的 Root | 选择低、中、高预设，写入所选区服的配置文件，再从助手启动游戏。 |
| Root 方案 | Root 和已启用的 LSPosed 模块 | 调整游戏内画质档位、渲染参数与帧率设置，确认保存后查看模块状态。 |

### 免 Root

1. 启动 Shizuku 并授权助手。在首页点击权限状态卡可重新检测连接。
2. 打开配置页，选择目标区服和「免 Root 方案」，选定档位后应用预设。
3. 用助手里的「启动游戏」进入对应区服。该入口会等待配置操作完成，并在启动前处理当前档位的 `UE4CommandLine.txt`。

预设按档位提供 `Engine.ini`、`DeviceProfiles.ini`、`UE4CommandLine.txt`，并共享一份 `GameUserSettings.ini`。仓库内置文件是用于验证文件写入流程的测试占位预设。

### Root 与 LSPosed

1. 授予助手 Root 权限，在 LSPosed 中启用助手模块，并选中当前使用的游戏区服。
2. 在配置页切换到「Root 方案」，设置画质档位、画面参数或帧率，然后点「确认修改」。
3. 重新启动游戏，并在助手内查看模块状态。原生模块面向 `arm64-v8a`，源码中的实现基于《鸣潮》3.8.0 构建。游戏更新后需重新确认兼容性。

「渲染与性能」中的近距反虚化可跟随当前角色、绑定已登记角色，或对全局生效。全局模式可能影响 NPC 的淡入与溶解效果。此功能已在《鸣潮》国服 3.8.1（ARM64）实测，其他版本与区服的兼容性待验证。

配置页的「清除修改」会在二次确认后清理助手写入所选区服的配置、启动参数和模块文件。首页还可查看权限、设备和游戏版本，诊断日志可由用户主动导出。

## 从源码构建

### 准备环境

- JDK 17 或 21
- Android SDK Platform 36
- Android Gradle Plugin 8.13.2 和 Gradle 8.13（仓库已配置 Gradle Wrapper）
- Android NDK r26d，仅在构建可选的 ARM64 原生模块时需要

用 Android Studio 打开仓库根目录即可同步项目。使用 Windows 命令行时，从仓库根目录运行：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
.\gradlew.bat :app:assembleDebug
```

Debug 安装包在本地 `app/build/outputs/apk/debug/` 生成。若 Gradle 找不到 Android SDK，请用 Android Studio 配置 SDK，或在本机 `local.properties` 中设置 `sdk.dir`。

### 构建可选原生模块

安装 NDK 后，将实际安装路径传给构建脚本。先生成原生资产，再运行 `assembleDebug`：

```powershell
.\tools\build-hook-lib.ps1 -Ndk '<Android NDK r26d 路径>'
.\gradlew.bat :app:assembleDebug
```

脚本将产物写入本地 `app/src/main/assets/hook/arm64-v8a/`。编译时所需的 libxposed API 102 由 Maven Central 提供，运行时由 LSPosed 提供。省略原生模块时仍可构建 Debug 版并验证本地配置流程。

### 自定义预设与远程配置

如需使用自备预设，将完整预设放入本机 `app/config-private/`，按 `app/config-source/presets/` 的结构组织。目录齐全时 Gradle 会采用整套自备预设。Release APK 的本地构建还需要配置 HTTPS 公告主地址，字段与示例见[公告与更新配置](docs/REMOTE_NOTICE.md)。

## 权限与数据

| 项目 | 使用方式 |
| --- | --- |
| 游戏配置 | 通过 Root 或 Shizuku 访问 Android 游戏配置目录。文件在设备本机处理。 |
| 诊断日志 | 在本机记录，由用户主动导出。反馈问题前请清理其中的设备标识和个人信息。 |
| 公告与版本更新 | 构建时配置 HTTPS 服务后启用。仓库的默认服务地址为空。 |
| 活跃统计 | 构建配置启用后，最多每日成功上报一次，字段包括安装标识哈希、应用版本、Android 版本、设备品牌和所选区服。仅配置公告主地址时，构建会派生同源统计地址。 |

## 项目结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/java/` | 界面、设备与权限检测、配置读写及 LSPosed 入口 |
| `app/src/main/res/` | 界面资源、本地文本与默认远程配置模板 |
| `app/src/main/cpp/` | ARM64 原生模块源码 |
| `app/config-source/presets/` | 用于验证写入流程的测试预设 |
| `app/src/test/` | 配置脚本、参数模型、权限和公告等单元测试 |
| `docs/` | 公告接口、示例清单及第三方许可 |
| `tools/build-hook-lib.ps1` | Windows 本地原生模块构建脚本 |

## 反馈与许可

提交 Issue 时，建议一并提供助手版本、游戏区服与版本、Android 版本、使用的配置方案、操作步骤和预期结果。开发贡献见 [CONTRIBUTING.md](CONTRIBUTING.md)，安全问题见 [SECURITY.md](SECURITY.md)。

项目代码采用 [Apache License 2.0](LICENSE)。界面字体为 Noto Serif SC 子集，适用 [SIL Open Font License 1.1](docs/licenses/NotoSerifSC-OFL.txt)。其余第三方许可见应用内「关于与支持」页面。
