# TourTab · Android 0.2.19

[下载 0.2.19.apk](https://github.com/eurTy/ride-ledger/releases/download/v0.2.19/0.2.19.apk) · [安装包校验值](../../downloads/0.2.19.apk.sha256) · [双 T 矢量图标](../../preview/ride-ledger-icon.svg)

以下画面来自 Android 模拟器，使用示例旅行。点图可查看原始尺寸。

## 开屏

[浅色开屏录屏](splash-light.mp4) · [从双 T 图标启动的深色录屏](splash-dark.mp4)

双 T 标志上移，底部显示「TourTab · 随行旅账」，随后淡入记账页。下图为放慢系统动画后截取的中间帧。默认速度下应用的退出过渡为 460 毫秒。

<p>
  <img src="splash-light.png" width="33%" alt="浅色开屏">
  <img src="splash-dark.png" width="33%" alt="深色开屏">
</p>

## 记账与复盘

两台模拟器的示例小队中有 300 笔记录，涉及 12 种货币。复盘先汇总支出，再按币种查看现金余额。统计报告里的金额按原币种展示，可另行计算换算结果。

<p>
  <img src="entry-light.png" width="36%" alt="浅色记账">
  <img src="entry-dark.png" width="36%" alt="深色记账">
</p>

<p>
  <img src="review-light.png" width="36%" alt="浅色复盘">
  <img src="review-dark.png" width="36%" alt="深色复盘">
</p>

<p>
  <img src="report-light.png" width="36%" alt="浅色统计报告">
  <img src="report-dark.png" width="36%" alt="深色统计报告">
</p>

## 旅行与小队

旅行卡独立滚动。「备份与管理」在上，「同行与同步」在下。组织者和成员可用的操作不同，缓存用量和待确认数量随当前旅行变化。

<p>
  <img src="trips-light.png" width="36%" alt="浅色我的旅行">
  <img src="trips-dark.png" width="36%" alt="深色我的旅行">
</p>

<p>
  <img src="create-light.png" width="36%" alt="浅色新建旅行">
  <img src="create-dark.png" width="36%" alt="深色新建旅行">
</p>

<p>
  <img src="join-light.png" width="36%" alt="浅色加入旅行">
  <img src="join-dark.png" width="36%" alt="深色加入旅行">
</p>

## 背景模糊

打开「换汇」后，记账页虚化。再点换汇人，成员菜单保持清晰，下方表单进入背景。返回时依次恢复表单和记账页。

<p>
  <img src="exchange-light.png" width="23%" alt="浅色换汇">
  <img src="member-light.png" width="23%" alt="浅色成员菜单">
  <img src="exchange-dark.png" width="23%" alt="深色换汇">
  <img src="member-dark.png" width="23%" alt="深色成员菜单">
</p>

## 屏幕适配

从左至右分别为 720×1280、640×1280 配合 135% 字号，以及关闭系统跨窗口模糊后的应用内虚化。下方为 1192×1580 宽屏布局。

<p>
  <img src="small.png" width="30%" alt="紧凑屏幕">
  <img src="large-text.png" width="27%" alt="窄屏大字体">
  <img src="blur-fallback.png" width="30%" alt="系统模糊关闭后的缓存确认框">
</p>
<p>
  <img src="wide-light.png" width="46%" alt="浅色宽屏">
  <img src="wide-dark.png" width="46%" alt="深色宽屏">
</p>

## 版本验证

同版本键盘补丁在 Android 16 模拟器上验证了连续加减、跨运算符回删、长按清空和直接保存。输入 `36 + 71` 后，金额栏显示 `107`，测试账本读回 `107.00`。换汇的两栏可分别计算。开启系统软键盘后，输入金额、币种及连续点「下一项」均未唤起系统键盘，直接点备注仍可输入文字。

补丁首次整套回归沿用了有临时旅行的测试应用，空账本和两个热点用例未通过。全新安装独立测试包后，这三项均通过。键盘专项测试现会清理自己创建的临时旅行，并已复测清理结果。

最终一轮[安卓回归测试](../../tests/README.md)共通过 **106 项**，失败 0 项，验证 5 个 TCP 数据帧。测试包含多人多币种付款、换汇结算、原记账时间、报告、草稿和小票、备份导入、热点双向收发及端口恢复。10,051 次操作的账本中断后可以续传，重复同步不再传输相同账目。落库后、回执发出前强制结束进程的恢复检查也已通过。

- 包名为 `com.rideledger`，版本为 `0.2.19`，版本代码为 `37`。桌面保留「旅行账本」名称。沿用原调试证书，APK v2 和 v3 签名验证通过。
- 两台 1080×2400 演示模拟器均覆盖安装成功。分别读取已安装应用的 APK，其 SHA-256 与发布文件一致。
- 另用 Android 16 测试模拟器检查浅色与深色启动、桌面图标、窄屏和宽屏，以及系统模糊开启和关闭时的弹窗。
- 首次回归时同一模拟器的演示应用占用了热点监听端口 45872。关闭该实例后在独立测试包中完整重跑，保留端口占用恢复用例。
- 回归还发现，组织者离开建队页时可能要等页面退出动画结束才释放临时监听。现在页面确认退出时立即释放，增加了退出时与页面销毁后的两次检查。
- 本次没有用两台实体手机重新验证厂商桌面、相机及无线环境。Android 系统接管的启动首帧和图标外形可能随系统主题与桌面变化。
