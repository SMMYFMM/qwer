# CarPerf 车机性能管家（Android 9 车机专用）

面向 **Android 9（API 28）横屏车机** 的性能监控与后台记录应用，针对 **1920×720 / 10.2 英寸** 屏幕做了专门布局与 DPI 自适应，视觉采用 2026 主流的深色玻璃拟态 + 高对比霓虹数据色风格。

- 安装包：[/workspace/CarPerf-1.3.1.apk](../CarPerf-1.3.1.apk) 或 [dist/CarPerf-1.3.1.apk](dist/CarPerf-1.3.1.apk)（约 2.4 MB，release 构建 + R8 压缩资源裁剪，使用 debug 密钥签名，可直接侧载）
- 包名：`com.carperf.monitor` · 版本：`1.3.1` · minSdk 28 · targetSdk 34 · compileSdk 35

---

## 一、功能总览

### 1. 悬浮窗 HUD（实时看性能消耗）
- 三种形态，设置页内可实时预览：
  - **极简条**：348×52dp 胶囊条，CPU / 内存 / 温度 / 上下行速率一屏速览，适合不遮挡导航。
  - **胶囊**：去掉顶部标题栏，CPU / 内存 / 温度三列大数字 + 每核负载百分比与进度条 + 大号网络速度。
  - **仪表盘**：去掉顶部标题栏，三环仪表 + 每核负载面板 + 大号网络速度，整体信息更大更清晰。
- 可拖动、边界自动吸附，位置持久化；单击悬浮窗回到主界面；支持「锁定并穿透点击」避免遮挡车机操作。
- 可调不透明度（40–100%）、缩放（70–200%）、每核负载/网络速度开关；告警时对应指标变红。
- 悬浮窗刷新与采样同步（默认 1 秒），全部自绘 Canvas，内存分配极少，适合车机低性能 SoC。

### 2. 主界面（1920×720 横屏三栏布局）
- **左侧导航栏**：实时监控 / 历史记录 / 设置；顶栏常驻「悬浮窗开关」「记录状态计时」「开始/停止记录」。
- **实时监控**：
  - 处理器卡片：270° 圆环 + 平均频率 + 每核心占用柱状条 + 平均负载。
  - 内存卡片：使用率圆环 + 已用/总计/交换。
  - 温度卡片：SoC 温度圆环 + 正常/偏高/过热状态 + 电池温度/电压。
  - 实时趋势：CPU / 内存 / 温度三线趋势图（最近 3 分钟），带温度阈值虚线。
  - 系统状态：网络类型与上下行、存储占用与剩余、GPU、系统负载。
- **历史记录**：
  - 时间范围：10 分钟 / 1 小时 / 6 小时 / 24 小时 / 7 天；最近 15 个录制会话一键切换。
  - 统计摘要：平均 CPU、峰值 CPU、平均内存、峰值内存、最高温度、样本数。
  - 趋势总览图（自动降采样，任何时间范围最多约 240 个点，查询流畅）。
  - **应用占用排行**：录制时每 5 秒采集一次，按 CPU / 内存 / 前台分别取 Top 合并；显示各应用 CPU 均值与峰值（换算为整机占比）、内存均值与峰值（PSS）、前台时长、上下行流量。需通过无线 ADB 执行授权命令（见第三节），未授权时仍可正常记录整机指标。
  - 告警事件列表（温度/内存超阈值与恢复、严重级别着色）。
  - 导出 CSV 并支持系统分享 / 复制路径。
- **设置**：
  - 采集与记录：采样间隔 1/2/5 秒、开机自动记录、历史保留 1/3/7/30 天、界面缩放、清空历史。
  - 悬浮窗：开关、样式、实时预览、不透明度、缩放、每核负载/网络开关、锁定穿透（v1.3.1 起胶囊与仪表盘移除顶部英文标题栏和底部迷你趋势曲线，改为更大的指标字号、每核负载百分比 + 进度条与大号网络速率）。
  - 告警阈值：温度 60–95°C、内存 70–95%。
  - 权限与保活：悬浮窗、通知（Android 13+）、存储（Android 9）、电池优化白名单、应用详情入口；**本机一键授权（无线 ADB）** 无需电脑即可自动授予悬浮窗、应用占用与常驻权限，也可一键复制 ADB 命令。
  - 设备信息与诊断：CPU 型号、屏幕参数、GPU/温度传感器节点探测结果、数据库位置与体积、当前配置，可一键复制。

### 3. 后台记录
- 前台服务（`specialUse` 类型，常驻低优先级通知）+ SQLite（WAL）落库，支持进程异常后自动收口会话。
- 开机自动恢复录制（`BOOT_COMPLETED`）、前台服务粘性重启；录制期间持有 Partial WakeLock（12 小时超时兜底），避免息屏休眠导致采样断档；应用退到后台且无录制/悬浮窗任务时自动退出服务。
- 应用切后台、锁屏、划掉最近任务后仍可继续录制（取决于车机后台策略，见适配章节）。
- 告警阈值边沿触发 + 回差解除，不重复刷事件；默认采样 1 秒约 10–15 MB/天，默认保留 3 天。
- CSV 导出字段：时间、时间戳、CPU%、频率、SoC 温度、内存%、可用内存、交换、电池电量/温度/电压/状态、GPU%、GPU 频率、上下行字节/秒、存储%、负载、每核占用与网络类型（extra）。
- 应用占用另存 `app_samples` 表（每 5 秒最多 12 个应用），不影响原有 1 秒整机采样节奏。

---

## 二、采集指标与数据来源（无 Root；应用占用可选 ADB 授权）

| 指标 | 来源 | 说明 |
|---|---|---|
| CPU 整机与每核占用 | `/proc/stat` 差分 | 自动适配核心数，离线核心显示 0 |
| CPU 平均频率 | `/sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq`，失败回退 `cpuinfo_cur_freq` | 不可读时显示 `--` |
| 内存 / 交换 | `/proc/meminfo`（优先 `MemAvailable`） | KB → GB 展示 |
| SoC / 电池温度 | `/sys/class/thermal/thermal_zone*`（自动识别毫度/十分度，自动挑选 CPU/SoC/GPU 类节点取最高值）；回退电池广播温度 | 异常值自动过滤 |
| 电池电量 / 温度 / 电压 | `ACTION_BATTERY_CHANGED` 粘性广播 | 车机无电池数据时显示 `--` |
| GPU 负载 / 频率 | 高通 KGSL（`/sys/class/kgsl/kgsl-3d0/*`）与 `/sys/class/devfreq/*` 自动探测 | 内核未开放节点时显示 `N/A`（设置页可看探测结果） |
| 网络上下行 | `TrafficStats` 总流量差分 | 同时识别 Wi-Fi / 以太网 / 蜂窝 |
| 存储 | `StatFs(/data)` 每 5 秒缓存 | 已用比例与剩余空间 |
| 系统负载 | `/proc/loadavg` | 与核心数一起显示 |
| 各应用 CPU | `dumpsys cpuinfo`（ADB 授予 DUMP） | 按核心数换算为整机占比 0–100% |
| 各应用内存 | `dumpsys meminfo`（ADB 授予 DUMP） | 取 PSS，换算为 MB |
| 各应用前台时长 | `UsageStatsManager`（ADB appops `GET_USAGE_STATS`） | 每 5 秒窗口累计前台秒数 |
| 各应用流量 | `TrafficStats` 按 uid 差分 | 系统不支持时自动省略 |
| 界面 FPS | 未采集 | Android 9 第三方应用无法获取系统级帧率，不做假数据 |

> 所有 `/proc`、`/sys` 读取均做了容错和降级。不同车机厂商内核开放节点不同，**温度与 GPU 是最可能出现差异的两项**，设置页「设备信息与诊断」会直接显示实际读到的节点与数值，方便确认。

---

## 三、安装与首次配置（车机）

### 1. 安装
```bash
adb install -r CarPerf-1.3.1.apk
# 或把 APK 拷到 U 盘，用车机文件管理器打开安装（需允许未知来源）
```

### 2. 必要权限
1. 打开应用 → 顶栏点「悬浮窗 关」或进入 **设置 → 悬浮窗** 打开开关 → 跳转系统「显示在其他应用上层」授权；部分车机隐藏该入口，直接使用下面 ADB 命令即可。
2. Android 9 导出 CSV 到公共目录需要存储权限：首次点击「导出 CSV」时授权，或在设置页点「存储权限 → 去开启」。
3. 建议开启电池优化白名单（设置 → 权限与保活）。

### 3. 本机一键授权（无需电脑，v1.2.0+）
车机已开启 **无线 ADB / ADB 网络调试**（默认端口 5555）时，直接打开 CarPerf → **设置 → 权限与保活 → ADB 快速授权 → 本机一键授权（无线 ADB）**：

1. App 内置极简 ADB 客户端，会连接本机 `127.0.0.1:5555` 的 adbd，自动依次尝试 5555–5560 端口。
2. 首次连接时车机会弹出系统对话框「允许 USB 调试吗？」，勾选 **始终允许** 并确定（生成的 RSA 密钥保存在应用私有目录，之后无需再次确认）。
3. 授权成功后自动执行并授予：悬浮窗（`SYSTEM_ALERT_WINDOW`）、应用占用（`GET_USAGE_STATS` + `DUMP`）、存储（Android 9）、电池优化白名单。
4. 完成后弹窗会逐项显示是否生效；`INTERNET` 权限仅用于连接本机 `127.0.0.1`，不访问外部网络。

若车机没有弹授权框、无线 ADB 端口不是 5555，或 ROM 限制了本机回环连接，仍可用下方电脑 ADB 命令完成授权。

### 4. 电脑 ADB 快速授权（备用，支持无线 ADB）
先通过无线 ADB 连接车机（例如 `adb connect 192.168.x.x:5555`），再执行：
```bash
adb shell appops set com.carperf.monitor SYSTEM_ALERT_WINDOW allow
adb shell pm grant com.carperf.monitor android.permission.WRITE_EXTERNAL_STORAGE
adb shell dumpsys deviceidle whitelist +com.carperf.monitor
# 应用占用：前台时长 / 流量
adb shell appops set com.carperf.monitor GET_USAGE_STATS allow
# 应用占用：各应用 CPU / 内存（DUMP 为开发权限，pm grant 可直接授予）
adb shell pm grant com.carperf.monitor android.permission.DUMP
adb shell am start -n com.carperf.monitor/.ui.MainActivity
```
应用内 **设置 → 权限与保活 → ADB 快速授权** 也提供「复制命令」，可直接粘贴到手机/电脑终端。极少数车机 ROM 会限制第三方进程执行 `dumpsys`，此时应用占用会自动降级为只显示前台时长与流量；设置页诊断信息会显示两项权限的授权状态。

### 5. 车机保活建议（厂商 ROM 差异较大）
- 在车机「设置 → 应用管理 → CarPerf」中允许 **自启动 / 后台运行 / 关联启动**。
- 在车机最近任务中**锁定 CarPerf**（加锁图标），防止一键清理被杀。
- 开启 **设置 → 开机自动记录**；若车机没有标准 `BOOT_COMPLETED` 广播，可让车机自带的「开机启动管理」把 CarPerf 加入白名单。
- 若车机把屏幕密度设为 160 dpi：应用首次启动会自动把界面缩放到 125%、悬浮窗缩放到 160%；仍不合适可在设置里用「界面缩放 / 悬浮窗缩放」微调。

---

## 四、视觉与风格（2026 深色车机 HMI）
- 背景 `#070B10`，卡片为 22dp 大圆角渐变玻璃（`#17222E → #0E151E`，1px 高光描边）。
- 主色电光青 `#2DE2C4`、辅色电光紫 `#8C7BFF`、温度琥珀 `#FFB454`、告警红 `#FF5E6C`。
- 等宽数字特性（`tnum`）保证采样跳动不抖动；信息层级采用中英双语微标签（`LIVE TELEMETRY` / `COLLECTION` 等）。
- 所有图表（圆环、核心柱状、多序列趋势、悬浮窗）均为自绘 Canvas，无第三方图表库、无 Compose 运行时开销，APK 仅约 2.4 MB。
- 自适应 1920×720 横屏及任意 DPI；支持 80%–150% 界面缩放。

---

## 五、工程结构

```
carperf/
├── app/build.gradle                 # AGP 8.10.1 / compileSdk 35 / minSdk 28 / targetSdk 34
├── app/src/main/java/com/carperf/
│   ├── App.java
│   ├── monitor/                     # 采集与服务
│   │   ├── CpuReader.java           # /proc/stat + cpufreq
│   │   ├── MemReader.java           # /proc/meminfo
│   │   ├── ThermalReader.java       # thermal_zone 自动识别
│   │   ├── GpuReader.java           # KGSL / devfreq 自动探测
│   │   ├── NetReader.java           # TrafficStats
│   │   ├── BatteryParser.java       # 电池广播解析（纯函数）
│   │   ├── Sampler.java             # 聚合快照、存储/负载
│   │   ├── AppUsageCollector.java   # 应用占用：dumpsys CPU/内存 + UsageStats + TrafficStats
│   │   ├── LocalAdbClient.java      # 极简 ADB 协议客户端（本机 127.0.0.1 握手 + 执行 shell）
│   │   ├── LocalAdbAuthorizer.java  # 本机一键授权：RSA 密钥托管 + 授权脚本
│   │   ├── MonitorService.java      # 前台服务、定时采样、落库、告警、通知
│   │   └── BootReceiver.java        # 开机自启
│   ├── data/
│   │   ├── DbHelper.java            # SQLite 表结构（sessions/samples/events/app_samples）
│   │   └── MetricsStore.java        # 实时环 + 落库 + 聚合查询 + 导出游标
│   ├── overlay/
│   │   ├── OverlayView.java         # 三种 HUD 自绘 + 拖动/点击手势
│   │   └── OverlayController.java   # WindowManager 管理、位置/缩放/锁定
│   ├── ui/
│   │   ├── MainActivity.java        # 导航、顶栏、权限、导出、文件分享
│   │   ├── DashboardPanel.java      # 实时监控
│   │   ├── HistoryPanel.java        # 历史趋势/会话/事件/导出
│   │   └── SettingsPanel.java       # 设置/预览/权限/诊断
│   ├── widget/                      # RingGaugeView / TrendChartView / CoreBarsView / SegmentedControl
│   ├── model/                       # MetricSnapshot / SeriesPoint / RangeStats / SessionInfo / EventInfo / AppSample / AppUsageInfo
│   └── util/                        # Prefs / Formatters / CsvExporter / SystemInfo / ProcFiles
├── app/src/main/res/                # 布局、矢量图标、玻璃/胶囊/分段控件 drawable、Material3 主题
└── app/src/test/java/               # 20 个纯逻辑单元测试（含本地 ADB 协议模拟握手）
```

### 数据流
```
ScheduledExecutor(采样线程)
  └─ Sampler.collect() → MetricSnapshot
       ├─ MetricsStore.publish() → 主线程环形缓冲(180点) → Dashboard / Overlay / 设置预览
       ├─ 正在录制 → 单线程写入队列 → SQLite samples
       └─ 阈值判定 → SQLite events（边沿触发 + 回差）
Activity 打开历史 → 后台线程执行聚合 SQL → 主线程更新图表/统计
```

### 数据库
- `sessions(id, start_ts, end_ts, label, interval_ms)`
- `samples(id, session_id, ts, cpu_pct, cpu_freq_mhz, cpu_temp, mem_pct, mem_avail_mb, swap_pct, batt_pct, batt_temp, batt_mv, batt_status, gpu_pct, gpu_freq_mhz, net_rx_bps, net_tx_bps, storage_pct, load1, extra)`，索引 `(ts)` 与 `(session_id, ts)`
- `events(id, ts, session_id, type, level, message)`
- `app_samples(id, session_id, ts, pkg, label, cpu_pct, mem_mb, fg_sec, rx_bytes, tx_bytes)`，索引 `(ts)` 与 `(session_id, ts)`；数据库版本 v2（旧版自动升级，不丢历史）
- 路径：`/data/data/com.carperf.monitor/databases/carperf.db`（WAL 模式）
- 导出目录：Android 9 为 `/sdcard/CarPerf/exports/`；Android 10+ 为应用专属外部目录。

---

## 六、构建与验证

环境要求：JDK 17、Android SDK（platform 35 + build-tools 35.0.0）、Gradle 8.14.x。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
gradle assembleDebug testDebugUnitTest
# 产物: app/build/outputs/apk/debug/app-debug.apk
```
如本机需要代理，可在 Gradle 命令后追加：
`-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=18080 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=18080`

已在当前环境完成：
- `assembleDebug` / `assembleRelease` 构建成功，APK 已生成（release 精简版约 2.4 MB，组件类名、签名与权限经 `aapt2 dump badging`、`apksigner verify`、`dexdump` 核对）。
- `testDebugUnitTest` 20 项全部通过（CPU 解析/占用、meminfo、温度归一化、GPU 归一化、电池解析、loadavg、格式化、CSV 转义、应用占用 dumpsys 解析、本地 ADB 握手/签名/公钥结构模拟测试）。
- `lintDebug` 通过（无 error，仅中文硬编码、小字号、未使用资源等 warning）。

> 当前环境无 Android 模拟器/车机，**尚未做真机运行验证**。装机后请优先确认：悬浮窗权限是否可授予、设置页诊断里的温度/GPU 节点是否可读、开机自启是否被车机 ROM 拦截。

---

## 七、已知限制与可选增强
- **系统级 FPS**：Android 9 第三方应用无法获取，故未伪造数据。
- **应用占用**：CPU / 内存依赖 `dumpsys`，需 ADB 授予 `android.permission.DUMP`；前台时长需 `appops GET_USAGE_STATS`。若车机 ROM 禁止第三方执行 `dumpsys` 或权限被回收，会自动降级为仅显示前台时长/流量，不崩溃、不影响整机采样。
- **应用占用历史数据**：仅在新版本录制时写入（每 5 秒一次）；升级前录制的旧会话没有应用明细，但整机统计仍保留。
- **本机一键授权**：依赖车机已开启无线 ADB 且 adbd 监听默认端口 5555–5560；部分 ROM 通过非默认端口或禁用本机回环连接时无法使用，需用电脑执行 ADB 命令。
- **GPU 负载**：仅在内核开放 KGSL/devfreq 节点时可用，否则显示 `N/A`。
- **温度**：不同厂商 thermal zone 命名与数量差异大；当前取 CPU/SoC 类节点最高值，诊断页可看到全部节点。
- **车机无电池**：电量/电压/电池温度显示 `--`，不影响其余指标。
- **debug 签名**：当前 APK 为 debug 签名，适合自用车机侧载；如需正式分发，请配置自己的 release keystore。
