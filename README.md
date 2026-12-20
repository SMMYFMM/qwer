# CarPerf 车机性能记录

本仓库只保留两个最新版本的**源码**：完整版 **v1.3.1** 与精简版 **Lite 1.0.4**。仓库中不包含 APK、签名文件、第三方 AppKey 或在线下载地址。

## 目录

| 目录 | 说明 |
| --- | --- |
| `carperf/` | 完整版源码（v1.3.1，包名 `com.carperf.monitor`） |
| `carperf-lite/` | 精简版源码（Lite 1.0.4，应用名「车机性能显示」，包名 `com.carperf.lite`） |

## 完整版 v1.3.1（`carperf/`）

悬浮窗实时显示 CPU / 内存 / 温度 / 每核负载 / 网络，后台每秒采样并写入 SQLite，支持整机峰值 / 均值、历史趋势、应用占用排行（需 ADB 授权）、告警、CSV 导出。详细说明见 [`carperf/README.md`](carperf/README.md)。

- 包名：`com.carperf.monitor`
- 版本：1.3.1（versionCode 5），minSdk 28 / targetSdk 34 / compileSdk 35
- 构建：`cd carperf && gradle assembleRelease`（需 JDK 17 与 Android SDK 35）

## 精简版 Lite 1.0.4（`carperf-lite/`）

只保留悬浮窗功能：去掉实时主页、历史记录、数据库、应用占用统计、ADB 授权与 CSV 导出，仅保留悬浮窗服务（前台常驻）及必要设置。

- 应用名：车机性能显示；包名：`com.carperf.lite`（可与完整版共存）
- 三种样式（长条 / 胶囊 / 仪表盘）统一字号体系，长条模式分两行显示 CPU / 内存 / 温度 / 上下行网速与 6 核负载
- 主界面开关顺序：开机自动显示悬浮窗、显示悬浮窗依次相邻排列
- 性能刷新频率支持 1–5 秒可选，默认 2 秒
- 首次启动免责声明弹窗，同意后才会初始化友盟统计；主界面顶部有「免责声明」按钮
- 左侧设置区超出时显示「↓ 向下滑动查看更多」提示
- 支持 `BOOT_COMPLETED` / 覆盖升级后自动恢复悬浮窗
- 集成友盟+ U-App 统计 SDK（`com.umeng.umsdk:common:10.0.2`、`asms:1.8.7.2`），**AppKey 不保存在仓库中**
- 版本：1.0.4（versionCode 5），minSdk 28 / targetSdk 34 / compileSdk 35

### 构建配置

仓库不包含任何密钥，构建前请在本机 `carperf-lite/local.properties`（已被 `.gitignore` 忽略）中提供：

```properties
sdk.dir=/path/to/android-sdk
umeng.appKey=你的友盟应用AppKey
```

也可以使用环境变量 `UMENG_APP_KEY` 提供友盟 AppKey。未提供时 App 仍可正常编译运行，但不会初始化友盟统计。构建命令：

```bash
cd carperf-lite && gradle assembleRelease
```
