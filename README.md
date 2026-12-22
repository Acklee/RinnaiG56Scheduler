# RinnaiG56Scheduler（林内 G56 定时助手）

一款面向林内壁挂炉 **G56 系列**（产品型号 `0F06000C` / `0F06001B`）的轻量级 Android 伴侣应用，用于在不修改官方「林内智家」客户端的前提下，在手机端实现**不同运行模式按时间自动切换**与相关温控联动。

> **免责声明**：本项目为面向个人设备的非官方第三方工具，仅用于个人自动化控制研究与日常使用，请在确认自身设备兼容的前提下自行承担使用风险。

## 主要功能

- **多模式定时切换**：支持按时间与重复规则自动切换以下目标模式：
  - 普通采暖（`NORMAL_HEATING`）
  - 节能采暖（`ECO_HEATING`）
  - 外出防冻模式（`OUTDOOR_MODE`）
  - 仅生活热水 / 关闭采暖（`HOT_WATER_ONLY`）
  - 关机（`POWER_OFF`）
- **状态校验后执行**：执行前先通过林内云端接口拉取设备列表、实时运行参数（`V1/device/processParameter`）与原厂预约状态（`G56_HEAT_OVEN`），经状态机拆解目标动作后下发 MQTTS 指令并等待回执确认。
- **共存友好**：`RinnaiMqttClient` 默认关闭 `JA4` 抢占广播（`sendJa4Broadcast = false`），减少对官方 App 登录态的影响。
- **可选联动控制**：支持按规则附带快速采暖、原厂采暖预约开关以及采暖 / 生活热水目标温度设定。
- **本地保活调度**：基于 `AlarmManager` 精确闹钟、前台服务（`RuleExecutionService`）与开机/时间变更广播（`BootCompletedReceiver`）维持定时触发，并在首页提供精确闹钟、通知权限与电池优化状态检查。

## 目录结构

```text
app/src/main/java/com/rinnai/g56scheduler/
├── data/        # 本地配置、规则与执行记录模型
├── rinnai/      # HTTP 客户端、MQTTS 客户端、Hex/MD5 编解码、状态机与执行器
├── scheduler/   # 闹钟调度、执行前台服务与系统重启恢复接收器
└── ui/          # 主界面、规则编辑弹窗与列表适配器
```

## 构建与测试

### 环境要求

- JDK 17
- Android SDK（`compileSdk = 34`, `minSdk = 26`, `targetSdk = 34`）
- Gradle 8.x（AGP `8.7.3`，Kotlin `1.9.25`）

### 编译与单测

在项目根目录创建 `local.properties`（指定本机 `sdk.dir`）或配置 `ANDROID_HOME` 后运行：

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```
