---
name: Ride Ledger
description: 旅行账本 Android 双主题设计规范
colors:
  page: "#F4F6F9"
  page-glow: "#EAEFF5"
  glass: "#B8FFFFFF"
  nested: "#7AFFFFFF"
  ink: "#0F172A"
  muted: "#64748B"
  primary: "#111827"
  on-primary: "#FFFFFF"
  pending-dot: "#BA772B"
  danger: "#B94450"
colors-night:
  page: "#090B0E"
  page-glow: "#12161D"
  glass: "#A3181C24"
  nested: "#0DFFFFFF"
  ink: "#F8FAFC"
  muted: "#94A3B8"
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
---

# 旅行账本 · Android 双主题

记账时首先看到金额和保存操作，复盘时首先看到支出和余额。对照 [0.2.18 模拟器界面](docs/android-0.2.18/README.md) 查看两套主题及紧凑布局。

## 主题与材质

应用使用 Android 原生 Java View。两套同名颜色资源见 [浅色](app/src/main/res/values/colors.xml) 和 [深色](app/src/main/res/values-night/colors.xml)。八位颜色值采用 Android 的 `#AARRGGBB` 顺序。尺寸、排版和控件工厂见 [LedgerStyle](app/src/main/java/com/rideledger/LedgerStyle.java)。

- 默认跟随系统。用户在「旅行」页选择外观后，[LedgerActivity](app/src/main/java/com/rideledger/LedgerActivity.java) 在创建页面前应用本机偏好。系统栏前景随明暗模式调整。
- 画布使用冷色渐变和低对比度环境光。静态卡片叠加半透明表面、细边与顶部高光，滚动列表共用一层玻璃背景。
- Android 12 及以上设备允许跨窗口模糊时，底部面板开启原生背景模糊。浅色半径为 24dp，深色为 28dp。系统关闭模糊时提高面板不透明度，保持文字可读。
- 主操作使用高对比墨黑或雾白，次级操作使用半透明底。琥珀点表示待确认，具体状态在同步详情中查看。危险操作收在更多菜单中，删除前再次确认。小票查看器始终用深色背景。

## 金额与布局

- 金额使用 `tnum` 等宽数字。金额在前，币种代码在后。报表按币种分行并右对齐，现金余额按成员展示。同一笔混合币种支出只显示一个记录入口。
- 页面内容宽度上限 600dp，表单宽度上限 560dp。旅行名和金额按可用宽度调整字号。大字体、长成员名和超宽金额优先换行或调整列宽，保留数字、币种和操作。
- 触控目标至少 44dp，常规控件高度 48dp。底部导航避开系统手势区和键盘，短屏表单可滚动。图标按钮提供可读名称，选中项保留形状和字重反馈。

## 导航与操作

| 区域 | 主要交互 |
| --- | --- |
| 记账 | 点旅行名切换账本。金额与币种并排，付款人菜单含多人付款。分摊方式使用滑块，备注内放相机，分类标签可反选。 |
| 现金管理 | 同一行放现金入账、成员还款和换汇。三项使用统一的线性图标与中性底色。 |
| 复盘 | 总支出和现金余额按币种展示。横向筛选记录，列表左侧展示类型、成员和时间，右侧展示金额、小票和确认状态。 |
| 全部旅行记录 | 左上角返回，右侧导出和更多菜单。搜索、筛选和多选保留独立状态。 |
| 旅行 | 右上角切换外观或新建旅行。卡片直达报告。备份、成员、小票及组队入口按用途分组。 |
| 表单 | 底部面板提供拖拽把手，取消和主要操作固定在下方。金额、币种和自由文本分别使用适合的键盘。 |

[SelectionTrack](app/src/main/java/com/rideledger/SelectionTrack.java) 负责底栏和分段控件的选中滑块。按压反馈在 150 毫秒内缩至 97%，松开或取消时复原。保存和状态反馈在页顶短暂显示。

## 检查场景

修改公共组件时，检查浅色、深色、跟随系统、系统关闭模糊、窄屏、大字号及键盘弹出状态。核对旅行切换后草稿是否保留、批量删除取消后选择是否正确，以及小票和待确认记录是否仍能识别。
