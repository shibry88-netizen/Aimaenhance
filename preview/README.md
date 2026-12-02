# HUD 离线预览器（不用手机、不用车，直接出图）

**用途**：把 `HudView` 的绘制代码在 VPS 上直接渲染成 PNG —— 调布局、验字号、看有没有越界重叠，全都不用上车。

## 原理

`android.jar` 是空壳（方法体全是 `Stub!`），跑不起来。所以 `shim/` 里用 **Java2D** 实现了一套最小 `android.graphics` 垫片：

| 垫片 | 对应实现 |
| :-- | :-- |
| `android.graphics.Canvas` | 包一层 `Graphics2D`；`save/restore` 用 Graphics 栈；`scale` 用 translate-scale-translate |
| `android.graphics.Paint` | 颜色 / 字号 / 线宽 / 对齐；`ascent/descent/measureText` 走 `FontMetrics` |
| `LinearGradient` / `RadialGradient` | 映射到 `LinearGradientPaint` / `RadialGradientPaint` |
| `Path` | 记录命令表，绘制时重建成 `Path2D` |
| `android.view.View` | 只要 `getWidth/getHeight/invalidate/post`，`onDraw` 由子类暴露 |
| `Handler/Looper/SystemClock` | `post` 空实现（预览只要一帧，不要动画） |
| `Context/BroadcastReceiver/Intent/IntentFilter/BatteryManager` | 空壳 + 常量 |

字体：`Fonts.pickCjk()` 会优先挑一个**能显示中文**的族（Noto Sans CJK SC / 思源 / 文泉驿），按 `sans-serif-thin/light/medium` 映射到 Java2D 的 `TextAttribute.WEIGHT` 权重。VPS 上要 `apt install fonts-noto-cjk`。

## 用法

在 VPS 上：

```bash
# 1) 先把最新源码放好（出包流程的第 c 步会做这件事）
#    源码在 /opt/aima/app/src/com/aima/enhance/

# 2) 渲染
bash /opt/aima/hudpreview/render.sh
# 产物：
#   /opt/aima/hud-demo.png      1024x400  无真数据（示例态）
#   /opt/aima/hud-live.png      1024x400  模拟真数据
#   /opt/aima/hud-live-2x.png   2048x800  2 倍图（给模型之眼看细节）
```

模拟真数据的内容写在 `HudPreview.java` 的 `feed("live")` 里：车速 28、电量 76%、导航剩余 5090m/577s、路名淮河路、引导语"右转进入解放路"、限速 25、3 条通知、探针计数。**改这里就能造任意测试场景。**

## 部署到新机器

```bash
tar czf preview-src.tgz shim HudPreview.java render.sh
# 拷到目标机 /opt/aima/hudpreview/ 解开，然后 bash render.sh
```

`render.sh` 会自动把 `/opt/aima/app/src/com/aima/enhance/{HudView,DataHub}.java` 复制进来一起编译，所以只要主源码是新的，出的图就是新的。

## 它抓到过什么

- **v0.6.4**：转向气泡显示"右转进入解放路"（7 字）时超出 190px 气泡、撞进旁边距离气泡 → 加了**按可用宽度逐档缩字号 + 裁剪**兜底。
- 地图右下角那两行调试小字（数据真假标注 + 探针计数）在 5 寸屏上完全不可读 → 改成**前 2 分钟且还有通道没接真时**才显示，并把探针计数从屏幕移除（日志里已有）。

## 自动化检查（模型之眼用不了时的替代）

```bash
bash /opt/aima/hudpreview/check.sh /opt/aima/hud-live-2x.png "淮河路" "右转进入解放路" "5.1km"
```

输出四段：

1. **OCR 原文**（直接识别，`tesseract -l chi_sim+eng`）
2. **OCR 原文**（预处理：灰度反转 + 放大 250% + 拉对比 → 小字识别率更高）
3. **关键文字命中检查** —— 传入期望文字，逐条 ✅/❌。❌ 就是"被裁断 / 没画出来 / OCR 读不出"
4. **客观像素指标** —— 六个区域（顶部条/电量/歌词/通知/地图/底部气泡）的「有内容%」和「高亮%」，用来判断某块是不是空的

依赖：`tesseract-ocr tesseract-ocr-chi-sim imagemagick python3-pil`

实测：v0.6.5 的渲染图能正确读出 `28 km/h` / `淮河路` / `76%` / 歌词三行 / 三条通知 / `剩余 耗时 到达` / `右转进入解放路` / `320m`。

> 注意：诊断标注「车速·真 / 电量·车 / 导航·真」在**三路都接真时会自动隐藏**，所以 OCR 读不到它是**预期行为**，不是 bug。
