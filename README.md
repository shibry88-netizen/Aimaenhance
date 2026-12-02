# AimaEnhance

爱玛 S360 电动车仪表 HUD —— 一个 LSPosed 模块，把爱玛出行（`com.adb.useroperation`）投到仪表上的画面，换成我们自己画的界面。

不是独立 App：路线是「寄生在爱玛出行进程里」，复用 EasyConn 已经建好的投屏链路（虚拟屏 → H.264 硬编 → Wi-Fi Direct），只替换"往那块画布上画什么"。

## 目录

```text
app/
  src/com/aima/enhance/
    AimaModule.java          入口：hook 虚拟屏 / 编码器 / Presentation，挂 HUD，模式与自动投屏状态机
    HudView.java             自绘 HUD：mode=hud 走液态玻璃，mode=theme 走主题仪表整屏
    DataHub.java             进程内数据总线 + Trip 行程统计（极速/均速/里程/时长，落盘）
    MainActivity.java        控制台（仪表台 UI）
    ModePanel.java           底部三档开关 + 14 套主题缩略图网格
    ThemeCard.java           主题卡（琥珀选中态 + 取景框角标）
    ThemePreview.java        后台串行渲染主题缩略图并缓存
    Ui.java                  设计令牌（配色 / 字号 / 字体族）
    MediaReader.java         媒体信息读取
  kt-src/                    Kotlin 主题包（从 NinebotDash 抽取的渲染层，GPL-3.0 衍生）
    com/aima/themepack/      AimaThemePack —— 唯一对外入口（Java 友好）
    com/zyfzsi/ninebotdash/  core + renderer + generated（14 套主题，约 1.1 万行）
  res/values/strings.xml
  META-INF/xposed/           libxposed API 102 的模块清单
    module.prop              minApiVersion=102 / targetApiVersion=102 / staticScope=true
    java_init.list           入口类
    scope.list               作用域：com.adb.useroperation
  AndroidManifest.xml
  build.sh                   完全自包含构建（javac + kotlinc + D8）
captures/                    上机抓包（系统侧证据）
keystore/ama.keystore.enc    加密后的签名密钥（见 docs）
release/                     已构建的 APK
docs/                        文档
```

## 已确认的技术事实

| 项 | 值 |
| --- | --- |
| 仪表画面 | 私有虚拟屏 `ext-display0`，**1024×400** @212dpi，displayId 每次会话递增 |
| 画布承载 | `Presentation`（window type 2030 = `TYPE_PRIVATE_PRESENTATION`） |
| 编码 | `c2.qti.avc.encoder`，H.264 1024×400 / 36 fps / ≈155 kbps |
| 传输 | Wi-Fi Direct `p2p0`（手机 192.168.43.2 → 仪表 .1） |
| 投屏实现方 | 第三方 SDK **EasyConn CarMan**（`net.easyconn.carman`） |
| HUD 注入点 | Presentation 的 decorView（已验证：加进去的 View 会出现在仪表上） |

## 功能

### 三种显示模式

| 模式 | 说明 |
| --- | --- |
| `hud` | 原液态玻璃 HUD，保留中间地图洞（透出真实百度地图） |
| `theme` | 主题仪表，整屏 1024×400 矢量绘制，14 套主题 |
| `media` | 手机播放界面（不接管画面） |

切换方式：模块内 `ModePanel` 三档开关，或发广播 `com.aima.enhance.MODE` / `com.aima.enhance.THEME`（`--es mode theme --es theme cyber`）。

### 14 套主题

`apex` `blade` `cockpit` `cyber` `daylight` `hyper` `kinetik` `lightdots` `moon` `motosport` `navhud` `pocketarcade` `track` `warp`

主题层来自 NinebotDash（作者 @Fancy，GPL-3.0）的 Swift 渲染代码，经其自带 `Tools/sync_themes.py` 转译为 Kotlin 后接入。渲染是纯函数：`render(snapshot, theme, screenProfile) → Bitmap`，不碰传输层。

### 自动投屏

打开爱玛出行后自动拉起投屏，不用每次手点。六道闸（开关 / 车辆在线 / 未在投 / 冷却 / 尝试上限 / 前台）后才动手，重试间隔 13s（必须大于 12s 节流）。底层入口靠反射探测 + 运行期自学习有效方法名，因此**上限等于手动"试一次投屏"能打通的入口**；若 ROM 改了 EasyConn 内部方法名，自动链路会退化为手动。

### 行程统计

极速 / 均速 / 里程 / 时长全部来自 `DataHub.Trip`：

- 里程用梯形积分，静止死区 2 km/h，单帧上限 5 s
- 极速带物理约束（`15 km/h × 秒 + 3`），单帧毛刺直接拒收
- 断档超 30 min 自动开新行程
- 落盘 `AimaEnhance_trip.txt`，重启模块不丢
- 手动重置：控制台按钮，或广播 `com.aima.enhance.TRIP_RESET`

## 构建

沙盒/构建机**完全自包含**：

```bash
cd app
bash build.sh
```

`build.sh` 会自动：装工具链（openjdk / aapt / zipalign / apksigner）→ 下依赖（android.jar API33、r8、libxposed API 102、kotlinc 2.0.21）→ `kotlinc` 编 `kt-src` → `javac` 编 `src` → 合并 kotlin-stdlib → `d8` → `aapt` → 注入 `META-INF/xposed/*` → 对齐 → 签名。

> 注意：aapt 用的是 Debian 包（Android 10 时代），**只能读 API 33 的 android.jar**，换成 API 34/35 会报 `Entry offset ... points outside the Type's boundaries`。

> Kotlin 产物必须与 stdlib 一起进 dex（`merged/` 步骤），漏了会在运行期 `NoClassDefFoundError: kotlin.jvm.internal.Intrinsics`。

> **签名密钥**：仓库不存放私钥。构建前把 `aima.keystore` 放到 `app/` 下（或 `export AIMA_KS_B64=$(base64 -w0 aima.keystore)`），脚本缺密钥会直接报错退出，不再自动生成——自动生成会让每次构建签名都不同，旧版无法覆盖升级。

## 使用

1. 安装 `release/` 里的 APK（当前 `AimaEnhance-theme-1.2.apk`）
2. LSPosed 里勾选 **AimaEnhance**，作用域**只勾「爱玛出行」**
3. **强制停止**爱玛出行 → 重新打开 → 点投屏
4. 日志关键字 `AimaEnhance`（LSPosed 管理器 → 日志，或 `adb logcat -s AimaEnhance`）

## 版本

| 版本 | 内容 |
| --- | --- |
| v0.1 | 观察钩子 + 覆盖层验证（已上机确认"画面可控"成立） |
| v0.2 | 液态玻璃 HUD 首版（半透明蒙层，数据为示例） |
| v0.3 | HUD 改为全屏不透明 + 右上角手机电量 + 自绘地图区 |
| v0.4–v0.6 | 接 EasyConn 真实数据、GPS 速度、电量/功率/歌词/通知，逐步补齐 |
| **v1.0** | **接入 14 套主题仪表（Kotlin 主题包）；控制台改版为仪表台 UI + 主题卡网格** |
| **v1.1** | **补完自动投屏状态机（此前开关空转）；hook `Dialog.dismiss` 正确感知投屏结束** |
| **v1.2** | **修极速/均速/里程/时长（此前极速硬编码 120，其余从未赋值）；新增 Trip 落盘与重置** |

## 红线

- **不碰** EasyConn 的 License / 试用校验（`MirrorLicenseHelper` / `TrueMirrorPayManager`）——那是第三方商业授权。
- **不写**车辆控制类指令，只写显示类内容。
- 只针对自己的车；骑行中不使用。

## 许可

`app/kt-src/com/zyfzsi/ninebotdash/` 源自 NinebotDash，遵循 **GPL-3.0**；该目录的修改与衍生同样按 GPL-3.0 分发。其余部分见仓库许可说明。
