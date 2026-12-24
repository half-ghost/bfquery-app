# bf查询 (bfquery-app)

一款基于 Jetpack Compose 与 Material Design 3 的《战地风云》（Battlefield）系列玩家战绩查询 Android 应用。

> 本应用为第三方个人数据查询工具，与 Electronic Arts (EA) 或 DICE 无隶属关系。

> 本应用绝大部分由ai编写

## 主要功能

- **EA 账号登录与个人主页（「我的」）**
  - 通过内置 WebView 登录 EA 账号，会话与账号数据缓存于应用私有存储目录。
  - 支持下拉刷新与多平台切换（PC / PlayStation / Xbox），展示个人头像、昵称及战地 1 / 4 / 5 的概览战绩（等级、游玩时长、击杀数、K/D、KPM、局数）。

- **玩家战绩查询（「查询」）**
  - 支持按玩家 ID / 昵称搜索，覆盖 **战地 1（BF1）**、**战地 4（BF4）**、**战地 5（BFV）** 三款游戏及 **PC / PlayStation / Xbox** 三个平台。
  - **头部信息**：玩家头像、图章（BF1 / BF4）、Persona ID、等级与总游玩时长。
  - **综合战绩（16 项）**：击杀、KD、KPM、SPM、步战 KD、步战 KPM、爆头击杀、爆头率、精准率、胜率、游戏局数、维修数、最远爆头、最高连杀、复活数、总治疗量。
  - **武器与载具排行**：按击杀数排序展示武器与载具详细数据及图片，各分区支持吸顶与折叠展开。

- **关于（「关于」）**
  - 展示应用版本、支持游戏列表、数据接口说明与免责声明。

## 技术栈

- **语言与界面**：Kotlin、Jetpack Compose、Material Design 3（支持动态配色 Dynamic Color）
- **网络与图片**：OkHttp 4、Coil Compose
- **接口**：EA Gateway (JSON-RPC)、EA PlayerSearch (gRPC)、EA Juno GraphQL
- **构建环境**：AGP `9.5.3`、JDK `25`、`minSdk 24`、`compileSdk / targetSdk 35`（`platforms;android-35`）

## 构建方式

1. 确保本地已安装 **JDK 25** 与 **Android SDK Platform 35**（`platforms;android-35`）。
2. 在项目根目录执行：

```bash
./gradlew :app:assembleDebug
```

Windows PowerShell：

```powershell
.\gradlew.bat :app:assembleDebug
```

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。
