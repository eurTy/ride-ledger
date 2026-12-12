---
name: Ride Ledger
description: 旅行账本 Android 双主题设计规范
colors:
  page: "#F2F5F7"
  page-glow: "#E1E8EE"
  glass: "#CFF9FCFD"
  glass-end: "#CAEDF2F7"
  nested: "#7AFFFFFF"
  ink: "#0F172A"
  muted: "#526070"
  primary: "#111827"
  on-primary: "#FFFFFF"
  pending-dot: "#BA772B"
  danger: "#B94450"
colors-night:
  page: "#0E1013"
  page-glow: "#1B1F23"
  glass: "#EA45484C"
  glass-end: "#E024272C"
  nested: "#0DFFFFFF"
  ink: "#F8FAFC"
  muted: "#B2BCC9"
  primary: "#F8FAFC"
  on-primary: "#111827"
  pending-dot: "#D9A45F"
  danger: "#D65865"
typography:
  display: { fontFamily: "sans-serif-medium", fontSize: "52sp" }
  trip: { fontFamily: "sans-serif", fontSize: "28sp", fontWeight: 700 }
  headline: { fontFamily: "sans-serif", fontSize: "24sp", fontWeight: 700 }
  title: { fontFamily: "sans-serif", fontSize: "18sp", fontWeight: 700 }
  body: { fontFamily: "sans-serif", fontSize: "15sp" }
  label: { fontFamily: "sans-serif-medium", fontSize: "14sp" }
  caption: { fontFamily: "sans-serif", fontSize: "13sp" }
rounded:
  control: "16dp"
  card: "24dp"
  sheet: "28dp"
  pill: "64dp"
spacing:
  item-gap: "4dp"
  control-gap: "8dp"
  section-gap: "14dp"
  card-inset: "16dp"
  page-inset: "16dp"
  amount-currency-gap: "20dp"
  feedback-inset-start: "18dp"
  feedback-action-inset-end: "12dp"
  feedback-action-inset-vertical: "9dp"
---

# 旅行账本 · Android 双主题

记账时首先看到金额和保存操作，复盘时首先看到支出和余额。对照 [0.2.19 模拟器界面](docs/android-0.2.19/README.md) 查看两套主题及紧凑布局。

## 图标与开屏

[TourTab 标志](preview/ride-ledger-icon.svg) 的两条矢量路径同时用于桌面图标和开屏。桌面保留黑曜底，开屏按主题选择底色和双 T 颜色。标志位于可视高度约 45% 处，下方为 TourTab 和「随行旅账」。[启动过渡](app/src/main/java/com/rideledger/TourTabLaunch.java) 在标准动画速度下用时 460 毫秒，未设置强制停留时间。返回前台、页面重建和系统关闭动画时不追加开屏。

## 主题与材质

应用使用 Android 原生 Java View。两套同名颜色资源见 [浅色](app/src/main/res/values/colors.xml) 和 [深色](app/src/main/res/values-night/colors.xml)。八位颜色值采用 Android 的 `#AARRGGBB` 顺序。尺寸、排版和控件工厂见 [LedgerStyle](app/src/main/java/com/rideledger/LedgerStyle.java)。

- 默认跟随系统。用户在「旅行」页选择外观后，[LedgerActivity](app/src/main/java/com/rideledger/LedgerActivity.java) 在创建页面前应用本机偏好。系统栏前景随明暗模式调整。
- 画布使用冷色渐变和低对比度环境光。静态卡片叠加半透明表面、细边与顶部高光，滚动列表共用一层玻璃背景。
- [LedgerGlass](app/src/main/java/com/rideledger/LedgerGlass.java) 共用渐变、弧边反光和半透明轮廓。「查看报告」等按钮将胶囊内收，保留 48dp 触控区。
- [LedgerBlur](app/src/main/java/com/rideledger/LedgerBlur.java) 管理弹窗背景。Android 12 及以上优先用系统跨窗口模糊。关闭该功能时，硬件加速窗口改为对下层视图应用模糊。较早系统及静态二级页仅在内存里缩小并柔化背景，不写入磁盘，无法获取背景时保留纯色底。文字、二维码、取景画面和小票原图绘制在清晰的前景层。
- 主操作使用高对比墨黑或雾白，次级操作使用半透明底。琥珀点表示待确认，具体状态在同步详情中查看。危险操作收在更多菜单中，删除前再次确认。小票查看器始终用深色背景。

## 金额与布局

- 金额使用 `tnum` 等宽数字。金额在前，币种代码在后。报表按币种分行并右对齐，现金余额按成员展示。同一笔混合币种支出只显示一个记录入口。
- 页面内容宽度上限 600dp，表单宽度上限 560dp。旅行名和金额按可用宽度调整字号。大字体、长成员名和超宽金额优先换行或调整列宽，保留数字、币种和操作。
- 触控目标至少 44dp，常规控件高度 48dp。底部导航避开系统手势区和键盘，短屏表单可滚动。图标按钮提供可读名称，选中项保留形状和字重反馈。
- 先设置背景，再由组件设置内容内边距。弹出菜单的背景自带 4dp 留白，提示条统一调用 `LedgerStyle.feedbackSurface`。带操作时文字距起始边 18dp，按钮距末端 12dp，上下各留 9dp，文字与按钮至少隔 12dp。
- 记账和复盘共用 `tripTitleRow`。标题上下分别留 10dp、12dp，短屏收至 6dp、8dp。记账页币种固定在金额行末端，金额与币种至少相隔 20dp。长金额先调整字号，超长输入可在原位置横向滚动。

## 导航与操作

| 区域 | 主要交互 |
| --- | --- |
| 记账 | 旅行名只作标题。付款人菜单含多人付款。分摊方式使用滑块，备注内放相机。分类标签同底同文字色，选中时仅增加 1dp 轮廓，再点取消。 |
| 现金管理 | 同一行放现金入账、成员还款和换汇。三项使用统一的线性图标与中性底色。 |
| 复盘 | 顶栏连接图标和文字直接置于页面背景上，无底色和描边，保留 48dp 高的触控区。点按重连，长按查看同步详情。总支出和现金余额按币种展示。横向筛选记录，列表左侧展示类型、成员和时间，右侧展示金额和小票。待确认微点固定在每条记录右上角。 |
| 全部旅行记录 | 左上角返回，右侧导出和更多菜单。搜索、筛选和多选保留独立状态。 |
| 旅行 | 点卡片切换旅行，点「查看报告」打开报告。卡片列表单独滚动，底部始终先显示「备份与管理」，再显示「同行与同步」。按首张卡片的实测高度预留空间，短屏收紧间距，极矮窗口允许工具组在自己的区域滚动。 |
| 表单 | 点输入框外收起键盘，点击其他字段直接换焦点。点击底部面板外的遮罩时先收键盘，下一次点击才关闭面板。拖动和滚动不触发收起。 |

[SelectionTrack](app/src/main/java/com/rideledger/SelectionTrack.java) 负责底栏和分段控件的选中滑块。按压反馈在 150 毫秒内缩至 97%，松开或取消时复原。快速记账的撤销栏及撤销结果显示在底部导航上方，提示栏拦截落在其上的点击。

[现金余额币种栏](app/src/main/java/com/rideledger/CashCurrencyStrip.java) 每屏最多 5 格，每格至少 48dp，字号变大时按可用宽度减少格数。点击可直选，拖动高亮块时只预览，松手后吸附并更新余额。超出一屏时可从其他币种上横滑浏览，停稳后对齐整格。边缘反馈每次手势至多一次。

## 检查场景

修改公共组件时，检查浅色、深色、跟随系统、系统关闭模糊、窄屏、大字号及键盘弹出状态。核对旅行切换后草稿是否保留、批量删除取消后选择是否正确，以及小票和待确认记录是否仍能识别。

在 720×1280、1080×2400 和 1.35 倍字体下检查长金额、5 种及更多币种、多旅行滚动和输入中断。在 [界面回归测试](tests/android/QuickEntryRegressionChecks.java) 与 [小队页面测试](tests/android/PeerUiChecks.java) 中保留边距、固定位置、静态标题和待同步标记的检查。平台设计参考 [Android Design Guidelines](https://github.com/ehmo/platform-design-skills/tree/38dad6e1e3c7f0c430a87903b3237f52922e0f4c/skills/android)。
