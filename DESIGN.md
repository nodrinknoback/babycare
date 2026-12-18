---
version: "alpha"
name: BabyCare
description: "极简为底、参考 iOS、行为保持 Android 的婴儿生活记录设计系统：浅灰页底配白卡，主题色只给可点的东西，类别色只画浅底圆形里的线条图标和图表。"
colors:
  primary: "#2A74B8"
  on-primary: "#FFFFFF"
  primary-foreground: "#1F5F99"
  primary-container: "#D9EAF8"
  primary-inverse: "#86C5F4"
  page: "#F2F2F7"
  card: "#FFFFFF"
  fill: "#E9E9EE"
  separator: "#D9D9DE"
  control-border: "#8E8E93"
  text-primary: "#1C1C1E"
  text-secondary: "#5E5E66"
  text-tertiary: "#6E6E73"
  danger: "#D00014"
  warning: "#B25000"
  toast: "#2C2C2E"
  on-toast: "#F5F5F7"
  feeding: "#BA560F"
  feeding-bg: "#FAF0E6"
  sleep: "#5E5CE6"
  sleep-bg: "#E9E9F9"
  diaper: "#0D8079"
  diaper-bg: "#E1F3F2"
  care: "#2B6CC4"
  care-bg: "#E6EFFA"
  activity: "#9442B8"
  activity-bg: "#F3E8F8"
  health: "#D63744"
  health-bg: "#FCE7E9"
  growth: "#28843E"
  growth-bg: "#E4F2E7"
  milestone: "#9E7600"
  milestone-bg: "#FDF5DC"
  other: "#6C6C74"
  other-bg: "#EEEEF0"
typography:
  large-title:
    fontFamily: "sans-serif"
    fontSize: "30px"
    fontWeight: 700
    lineHeight: "38px"
  timer:
    fontFamily: "sans-serif-light"
    fontSize: "56px"
    fontWeight: 300
    lineHeight: "60px"
    fontFeature: "tnum"
  display1:
    fontFamily: "sans-serif-medium"
    fontSize: "40px"
    fontWeight: 600
    lineHeight: "46px"
    fontFeature: "tnum"
  display2:
    fontFamily: "sans-serif-medium"
    fontSize: "26px"
    fontWeight: 600
    lineHeight: "32px"
    fontFeature: "tnum"
  heading1:
    fontFamily: "sans-serif-medium"
    fontSize: "20px"
    fontWeight: 600
    lineHeight: "26px"
  heading2:
    fontFamily: "sans-serif-medium"
    fontSize: "17px"
    fontWeight: 600
    lineHeight: "24px"
  heading3:
    fontFamily: "sans-serif-medium"
    fontSize: "16px"
    fontWeight: 500
    lineHeight: "22px"
  body1:
    fontFamily: "sans-serif"
    fontSize: "16px"
    fontWeight: 400
    lineHeight: "24px"
  body2:
    fontFamily: "sans-serif"
    fontSize: "15px"
    fontWeight: 400
    lineHeight: "21px"
  label:
    fontFamily: "sans-serif"
    fontSize: "13px"
    fontWeight: 400
    lineHeight: "18px"
  caption:
    fontFamily: "sans-serif"
    fontSize: "12px"
    fontWeight: 400
    lineHeight: "16px"
  tag:
    fontFamily: "sans-serif-medium"
    fontSize: "13px"
    fontWeight: 600
    lineHeight: "18px"
  action:
    fontFamily: "sans-serif-medium"
    fontSize: "17px"
    fontWeight: 600
    lineHeight: "22px"
  action-secondary:
    fontFamily: "sans-serif"
    fontSize: "17px"
    fontWeight: 400
    lineHeight: "22px"
rounded:
  segment-thumb: "8px"
  input: "10px"
  group: "16px"
  card: "22px"
  dialog: "24px"
  toast: "24px"
  sheet: "28px"
  full: "999px"
spacing:
  xs: "4px"
  sm: "8px"
  md: "12px"
  page: "16px"
  group: "24px"
  group-title: "6px"
components:
  app-background:
    backgroundColor: "{colors.page}"
    textColor: "{colors.text-primary}"
  large-title:
    textColor: "{colors.text-primary}"
    typography: "{typography.large-title}"
    padding: "16px"
  group-title:
    backgroundColor: "{colors.page}"
    textColor: "{colors.text-secondary}"
    typography: "{typography.label}"
    padding: "16px"
  grouped-list:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.group}"
  list-row:
    textColor: "{colors.text-primary}"
    typography: "{typography.body1}"
    height: "48px"
    padding: "16px"
  list-row-current:
    backgroundColor: "{colors.primary-container}"
    textColor: "{colors.primary-foreground}"
    typography: "{typography.body1}"
  list-separator:
    backgroundColor: "{colors.separator}"
    height: "0.5px"
  status-tag:
    backgroundColor: "{colors.fill}"
    textColor: "{colors.text-secondary}"
    typography: "{typography.tag}"
    rounded: "{rounded.full}"
    padding: "8px"
  avatar:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    rounded: "{rounded.full}"
    size: "32px"
  form-row-value:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-secondary}"
    typography: "{typography.body1}"
  card:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.card}"
    padding: "16px"
  button-filled:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    typography: "{typography.action}"
    rounded: "{rounded.full}"
    height: "50px"
    padding: "24px"
  button-tinted:
    backgroundColor: "{colors.primary-container}"
    textColor: "{colors.primary-foreground}"
    typography: "{typography.action}"
    rounded: "{rounded.full}"
    height: "50px"
    padding: "24px"
  button-plain:
    backgroundColor: "{colors.card}"
    textColor: "{colors.primary-foreground}"
    typography: "{typography.action}"
  button-destructive:
    backgroundColor: "{colors.fill}"
    textColor: "{colors.danger}"
    typography: "{typography.action}"
    rounded: "{rounded.full}"
    height: "50px"
  button-icon:
    backgroundColor: "{colors.fill}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.full}"
    size: "34px"
  segmented-track:
    backgroundColor: "{colors.fill}"
    rounded: "{rounded.input}"
    height: "40px"
  segmented-thumb:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.segment-thumb}"
  switch-track-on:
    backgroundColor: "{colors.primary}"
  switch-track-off:
    backgroundColor: "{colors.fill}"
  chip-selected:
    backgroundColor: "{colors.primary-container}"
    textColor: "{colors.primary-foreground}"
    typography: "{typography.body2}"
    rounded: "{rounded.full}"
    height: "36px"
    padding: "14px"
  chip-unselected:
    backgroundColor: "{colors.fill}"
    textColor: "{colors.text-primary}"
    typography: "{typography.body2}"
    rounded: "{rounded.full}"
    height: "36px"
    padding: "14px"
  control-outline:
    backgroundColor: "{colors.control-border}"
  sheet:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.sheet}"
  alert:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.dialog}"
    padding: "24px"
  action-menu:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    typography: "{typography.body1}"
    rounded: "{rounded.group}"
  snackbar:
    backgroundColor: "{colors.toast}"
    textColor: "{colors.on-toast}"
    typography: "{typography.body2}"
    rounded: "{rounded.toast}"
  snackbar-action:
    backgroundColor: "{colors.toast}"
    textColor: "{colors.primary-inverse}"
    typography: "{typography.action}"
  status-banner-warning:
    backgroundColor: "{colors.card}"
    textColor: "{colors.warning}"
    typography: "{typography.body2}"
    rounded: "{rounded.group}"
  status-banner-danger:
    backgroundColor: "{colors.card}"
    textColor: "{colors.danger}"
    typography: "{typography.body2}"
    rounded: "{rounded.group}"
  timer-ring:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-primary}"
    typography: "{typography.timer}"
    size: "240px"
  chart-axis:
    backgroundColor: "{colors.card}"
    textColor: "{colors.text-tertiary}"
    typography: "{typography.caption}"
  category-icon-feeding:
    backgroundColor: "{colors.feeding-bg}"
    size: "32px"
  category-icon-sleep:
    backgroundColor: "{colors.sleep-bg}"
    size: "32px"
  category-icon-diaper:
    backgroundColor: "{colors.diaper-bg}"
    size: "32px"
  category-icon-care:
    backgroundColor: "{colors.care-bg}"
    size: "32px"
  category-icon-activity:
    backgroundColor: "{colors.activity-bg}"
    size: "32px"
  category-icon-health:
    backgroundColor: "{colors.health-bg}"
    size: "32px"
  category-icon-growth:
    backgroundColor: "{colors.growth-bg}"
    size: "32px"
  category-icon-milestone:
    backgroundColor: "{colors.milestone-bg}"
    size: "32px"
  category-icon-other:
    backgroundColor: "{colors.other-bg}"
    size: "32px"
  chart-feeding:
    backgroundColor: "{colors.feeding}"
  chart-sleep:
    backgroundColor: "{colors.sleep}"
  chart-diaper:
    backgroundColor: "{colors.diaper}"
  chart-care:
    backgroundColor: "{colors.care}"
  chart-activity:
    backgroundColor: "{colors.activity}"
  chart-health:
    backgroundColor: "{colors.health}"
  chart-growth:
    backgroundColor: "{colors.growth}"
  chart-milestone:
    backgroundColor: "{colors.milestone}"
  chart-other:
    backgroundColor: "{colors.other}"
---

## Overview

BabyCare 的产品理念是不可改变且具有最高优先级的基础：记录婴儿生活，服务持续记录婴儿生活习惯的家长，帮助家长理解孩子的喂养、睡眠、尿布、健康与成长规律，并基于记录预测孩子后续可能的活动，从而减轻父母带娃难度，让孩子更健康地成长。交互逻辑和 UI 设计都先服务这一理念。

设计语言是 **极简为底，参考 iOS，行为保持 Android**。底子是浅灰页底、白卡、浅底圆形里的线条图标和充足留白；从 iOS 只取让界面更安静的部分：字号层级与大号数字、分组圆角列表、细分隔线、同心圆角、弹簧动效和触感。半透明只用在顶栏的滚动底，面板和卡片都不透明。

- **极简优先**：每屏只放回答当下问题的内容。首页是状态卡、最近记录、「今天的记录」三组；同一个入口不出现两次，层级靠字号和留白。
- **大标题与分组列表**：二级页面以大标题开头，滚动后收成顶栏小标题；设置、资料、抽屉、备份都用圆角分组列表。
- **颜色只表达含义**：浅灰底配白卡；主题色只给可点的东西；类别色只画浅底圆形里的线条图标和图表；导航、设置里的图标用中性灰。
- **数字是主角**：计时、距上次、预测时间用大号等宽数字，说明文字退到第二层。
- **有弹性、有触感**：按下缩小、松开回弹；开始、换侧、保存、撤销各有触感；系统关闭动画时改为直接切换。
- **夜里也好用**：深色模式是纯黑 OLED 底；深夜护眼是计时页的定时调光（降亮度 + 浅暖滤镜 + 放大按钮，浅色模式下这一页改用深色资源），不建第三套主题。调光时计时页的主按钮用暖琥珀 #9C5C21 配暖白字 #FFF5EB（4.92:1），只由计时页引用，不进主题 overlay。

保留 Android 的地方：系统返回与预测性返回（顶栏左侧只放向上图标，不加「‹ 返回」文字，不做边缘右滑返回）；侧滑抽屉导航，不做底部标签栏；edge-to-edge，三键导航时保留系统半透明底；通知、小组件、快捷方式、磁贴、权限弹窗按 Android 规范；字号用 sp 并跟随系统到 200%，触控区 48dp；组件以 MDC 为引擎，只换外观。

不照搬：SF 字体与 SF Symbols（许可只限 Apple 平台）；iOS 的二级文字色与系统色（白底对比度不够，我们按 WCAG 重调）；设置页每行一个彩色方块、浮动标签栏、多色节律条；Apple 品牌元素和 App 图标的玻璃质感。

改 UI 的目标是整屏舒适、协调、信息清楚、操作自然。先看真实页面的主次、分组、视觉重心、颜色和留白，再决定局部组件怎么改；尺寸一致、测试通过或单个控件合规，都不能证明整体合理。

## Colors

颜色只维护浅色、深色（纯黑 OLED）两套，值在 `common/src/main/res/values/colors.xml` 与 `values-night/colors.xml`，布局通过语义属性引用。上方 tokens 是浅色模式、海蓝主题下的值。对比度按 WCAG 2.2 计算，除特别说明外是对卡片底的结果。

### 中性色

| 角色 | 浅色 | 深色 | 用途与对比度 |
|---|---|---|---|
| 页面底 `colorBackground` | #F2F2F7 | #000000 | 白卡对页面底 1.12:1，分区靠底色差、留白和组标题 |
| 卡片 `colorSurface` | #FFFFFF | #1C1C1E | 卡片、分组列表、面板、提示框 |
| 填充 `colorFill` | #E9E9EE | #2C2C2E | 分段轨道、进度槽、圆形图标按钮、未选中 chip |
| 分组面板底 `colorSheetGroupedBackground` | #F2F2F7 | #1C1C1E | 里面放卡片的面板（其他记录、一键尿布、动作面板）的底：浅色同页面底，深色抬到卡片色，压在纯黑页面上也分得开 |
| 分组面板卡片 `colorSheetGroupedSurface` | #FFFFFF | #2C2C2E | 这类面板里的卡片和方块：浅色同卡片，深色再亮一档，和面板底拉开层次 |
| 分隔线 `colorSeparator` | #D9D9DE | #38383A | 0.5dp 细线，只作装饰，不承担控件边界 |
| 控件描边 `colorControlBorder` | #8E8E93 | #7C7C82 | 需要边界的控件（未选中的单选圈、输入框），3.3 / 4.1:1 |
| 主文字 `colorTextPrimary` | #1C1C1E | #F5F5F7 | 17.0 / 15.6:1 |
| 二级文字 `colorTextSecondary` | #5E5E66 | #A1A1A9 | 6.4 / 6.6:1（浅色页面底上 5.8:1） |
| 三级文字 `colorTextHint` | #6E6E73 | #85858C | 5.1 / 4.6:1，提示文字、图表刻度等辅助信息 |

### 主题色：4 种，只用在可点的东西上

主按钮、保存按钮、强调文字、开关、选中态、进度条和宝宝头像底色用主题色。主题色由 `ThemeManager` 在 Activity 创建前把 overlay（`ThemeOverlay.BabyCare.Ocean` / `Rose` / `Sage` / `Graphite`）叠到 `AppTheme` 上，默认跟随宝宝性别：男孩和性别未知用海蓝，女孩用玫瑰。不开壁纸动态取色，`android:forceDarkAllowed` 保持 false。

| 主题 | 浅色：按钮 / 强调字 / 选中底 | 深色：按钮 / 强调字 / 选中底 | 对比度 |
|---|---|---|---|
| 海蓝 | #2A74B8 / #1F5F99 / #D9EAF8 | #2A74B8 / #86C5F4 / #1B3550 | 白字 4.90；强调字 6.66（白卡）、9.16（深卡） |
| 玫瑰 | #B8526C / #94394F / #FADBE1 | #B8526C / #F0AFC0 / #4A2130 | 白字 4.71；强调字 7.10、9.40 |
| 鼠尾草 | #4A7361 / #3A5C4D / #DCEBE3 | #4A7361 / #A9D1BC / #22382E | 白字 5.36；强调字 7.45、10.15 |
| 石墨 | #4B5563 / #374151 / #CDD3DB | #64707F / #C9CFD8 / #3F4652 | 白字 7.56（深色 5.04）；强调字 10.31、10.86 |

石墨本身是中性灰，选中底比填充色深一档（深色模式浅一档），否则选中 chip 和未选中只差字色；深色按钮提亮到 #64707F，保证按钮对深卡的边界 ≥3:1。

每个 overlay 只覆盖 6 个属性：`colorBrand`（实色底）、`colorBrandForeground`（强调字、图标、文字按钮）、`colorBrandContainer`（选中底、浅色按钮底）、`colorBrandHighlight`（30% 文字选中高亮）、`colorBrandRipple`（水波纹）、`colorBrandInverse`（深色胶囊上的动作字）。光标与选择手柄（`colorControlActivated`）、文字选中高亮、水波纹和外接键盘焦点环（2dp `colorBrand`）都跟着变。

同一含义只有一种选中样式：选中底配强调字，选中项加粗；分组列表和选项面板里的单选在行尾打勾。不用描边、底部色条或白字实色块表达选中。`colorBrand` 实色底配 `colorOnBrand` 白字只给主按钮和保存按钮。

### 类别色：9 个，只画图标线条和图表，不随主题变

| 类别 | 浅色：线条 / 浅底 | 深色：线条 / 浅底 |
|---|---|---|
| 喂养 | #BA560F / #FAF0E6 | #E6AA7E / #53331E |
| 睡眠 | #5E5CE6 / #E9E9F9 | #B2ACE6 / #37325D |
| 尿布 | #0D8079 / #E1F3F2 | #82C4B9 / #194140 |
| 护理 | #2B6CC4 / #E6EFFA | #96B4DC / #2A374A |
| 活动 | #9442B8 / #F3E8F8 | #CA9FD0 / #402E43 |
| 健康 | #D63744 / #FCE7E9 | #EB9B9B / #562828 |
| 成长 | #28843E / #E4F2E7 | #93C492 / #2E402E |
| 里程碑 | #9E7600 / #FDF5DC | #E8C970 / #544824 |
| 其他 | #6C6C74 / #EEEEF0 | #B6B0AE / #38383C |

- 类别色只进浅底圆形里的线条图标和图表（计时环算图表）。按钮、选中态和强调文字一律用主题色，即使同屏的类别色和主题色色相相近（护理与海蓝、成长与鼠尾草、健康与玫瑰）。
- 线条对浅底 3.82–4.75:1、对白底图表 4.16–5.63:1；深色下对深底圆 5.45–5.65:1、对深卡 7.60–10.55:1。不做 Material harmonize，类别色不随主题漂移。
- 不只靠颜色区分类别：列表与选择器都是图标形状 + 文字标签 + 类别色三重编码；24 小时作息图用形状区分（睡眠实心圆角横条、喂奶竖刻度线）。
- 界面上统一叫「尿布」「成长」，不用「排泄」「生长」；WHO 标准保留正式名称「儿童生长标准」。

### 状态色：2 个，只用于警示

| 角色 | 浅色 | 深色 | 用在哪里 |
|---|---|---|---|
| 危险 `colorDanger` | #D00014 | #FF6961 | 破坏性按钮的红字、校验错误、高烧；白卡 5.69:1、填充色 4.70:1，深卡 6.03:1 |
| 提醒 `colorWarning` | #B25000 | #FFB340 | 待核对、过敏、体温偏低与低烧；白卡 5.20:1，深卡 9.54:1 |

危险色比方案稿的 #D70015 略深，因为危险按钮是填充色底上的红字，原值只有 4.45:1。提示条用卡片底加状态色的图标和文字，不铺大面积色块；不借用健康红（类别色）。

## Typography

字号只用 `TextAppearance.BabyCare.*`，缺层级时扩展它，布局里不写 `android:textSize`。中英文和数字都用系统 sans-serif，不打包字体文件。行高写在 TextAppearance 里（MDC 1.14 的 MaterialTextView 会读取）；字重用 `android:textFontWeight`（API 28+），系统没有对应字重时回落到最近一档，中文粗细以实机截图为准。

| 样式 | 字号 / 行高 | 字重 | 默认颜色 | 用途 |
|---|---|---|---|---|
| LargeTitle | 30 / 38 | 700 | 主文字 | 二级页面大标题 |
| Timer | 56 / 60 | 300，等宽数字 | 主文字 | 计时环中央 |
| Display1 | 40 / 46 | 600，等宽数字 | 主文字 | 状态卡大数字 |
| Display2 | 26 / 32 | 600，等宽数字 | 主文字 | 统计 KPI |
| Heading1 | 20 / 26 | 600 | 主文字 | 面板、卡片、提示框标题 |
| Heading2 | 17 / 24 | 600 | 主文字 | 面板顶栏标题、列表主行强调 |
| Heading3 | 16 / 22 | 500 | 主文字 | 列表主行 |
| Body1 | 16 / 24 | 400 | 主文字 | 正文、表单行标签 |
| Body2 | 15 / 21 | 400 | 二级文字 | 二级信息、chip 文字 |
| Label | 13 / 18 | 400 | 二级文字 | 组标题、辅助说明、时间 |
| Caption | 12 / 16 | 400 | 三级文字 | 只用于图表刻度 |
| Tag | 13 / 18 | 600 | 二级文字 | 状态标签（如抽屉里的「计时中」） |
| Action | 17 / 22 | 600 | 强调字 | 按钮文字、面板「确定」 |
| ActionSecondary | 17 / 22 | 400 | 二级文字 | 面板「取消」等次要动作 |

数字一律开 `fontFeatureSettings="tnum"`，计时跳动时宽度不变。正文最小 15sp，12sp 只给图表刻度。Android 14 起大字号非线性放大，56sp 的计时数字在 200% 下不会翻倍，但其余文字要能到 200% 不截断主内容。

## Layout

- 4dp 网格；页面左右 16dp（`page_horizontal_padding`）；卡片内边距 16dp，紧凑 12dp；分组之间 24dp（`group_spacing`）；组标题到组 6dp（`group_title_gap`）。
- 列表行最低 48dp，首页记录行 ≥56dp；图标到文字 12dp（`icon_text_gap`）；触控区 ≥48dp。
- 二级页面：大标题 + 一行副标题（日期、月龄）开头，下面是分组列表；滚动后收成顶栏居中小标题。首页不用大标题，顶部是宝宝名字和月龄，下面三组：状态卡、最近记录、「今天的记录」入口。
- 页面铺满窗口（edge-to-edge），系统栏、挖孔和键盘由各 View 自己避让；贴底的滚动内容给导航栏留出 padding。
- 宽窗口用居中的最大宽度内容列，面板限宽 560dp 居中贴底；按实际可用宽度重排，不按「手机 / 平板」分支。窗口 ≥840dp 时抽屉常驻左侧 280dp；统计页够宽时左右两栏（日视图起始栏 42%，周 / 月 / 年 54%）。
- 间距是设计手段，不是评分：同组紧、组间清楚，不为统一而机械增高控件或扩大留白。

## Elevation & Depth

- 卡片、列表项、输入区、统计模块都不加阴影，层级靠页面底与卡片的底色差、留白和组标题表达；卡片不加描边，0.5dp 分隔线只作装饰。
- 只有浮层有阴影：底部面板、胶囊提示、提示框、长按菜单，统一由 `components` 提供，页面 XML 不单独声明 elevation。
- 浮层不透明，背后用标准遮罩压暗，不做跨窗口模糊（`FLAG_BLUR_BEHIND` 在部分设备和省电模式下会被关掉）。

| 位置 | 浅色 | 深色 | 实现 |
|---|---|---|---|
| 顶栏（滚动后） | 卡片色 88%，下缘 16dp 渐隐，不画分隔线 | #1C1C1E 88%，同样渐隐 | `BaseToolbar` 大标题模式 |
| 底部面板 | 不透明白卡（分组面板用页面底色，里面放白卡），背后压暗 24% | 不透明深卡，压暗 45% | `BabyCareSheet`，`scrim_sheet`；分组面板 `groupedSurface = true` |
| 提示框 | 不透明，背后压暗 28% | 不透明，压暗 48% | `BabyCareAlertDialog`，`scrim_alert` |

## Shapes

- 分段滑块 8dp；输入行、分段轨道 10dp；分组列表 16dp；卡片 22dp；提示框、胶囊提示 24dp；底部面板顶部 28dp、底部贴边；按钮、chip、头像全圆角。
- 类别图标是浅底圆形：列表里 32dp、面板里 44dp，图形 18 / 22dp。
- 嵌套时内圆角 = 外圆角 − 间距，保持同心。用标准圆角（ShapeAppearance / XML shape），不做连续曲率。

## Motion & Micro-interaction

弹簧参数参照 iOS 的预设，换算为刚度 = (2π ÷ 时长)²、阻尼比 = 1 − 回弹，集中在 `components` 的 `BabyCareMotion`：

| 名称 | 刚度 / 阻尼比 | 参照 | 用在 |
|---|---|---|---|
| SMOOTH | 158 / 1.0 | .smooth，0.5 秒无回弹 | 页面切换、面板升起 |
| SNAPPY | 158 / 0.85 | .snappy，0.5 秒小回弹 | 分段滑块、开关 |
| QUICK | 439 / 0.85 | 0.3 秒，回弹 0.15 | 按下缩到 0.97、松开回弹 |
| BOUNCY | 158 / 0.7 | .bouncy，0.5 秒较大回弹 | 保存成功的对勾、里程碑 |

- 系统「移除动画」打开时，弹簧和位移都改为直接切换（`BabyCareMotion.areAnimationsEnabled`）。
- 页面转场用 AndroidX Transition 或 animator 资源，系统预测性返回才能跟手。

触感统一走 `BabyCareHaptics`（`ViewCompat.performHapticFeedback`，低版本自动降级，遵守系统触感开关），每种触感只用于它的本意：

| 时机 | 常量 | iOS 对应 |
|---|---|---|
| 开始计时、保存成功 | CONFIRM | success |
| 撤销、删除、校验失败 | REJECT | error |
| 换侧、分段切换 | SEGMENT_TICK | selectionChanged |
| 开关 | TOGGLE_ON / TOGGLE_OFF | — |
| 滚轮每经过一格 | CLOCK_TICK | selectionChanged |
| 长按出菜单 | LONG_PRESS | impact |

## Voice & Content Strategy

文案只从多语言 Excel 生成，流程见 `AGENTS.md`「硬约束」。带数字的文案一律用资源占位符拼接，中文界面不出现「9h 5m」这类英文缩写。

- 中文数字和紧跟的中文单位之间不加空格（「13分钟前」「9小时5分」）；中文词和数字之间留一个空格（「今日 6次」）；拉丁单位前加空格（「680 ml」「6.9 kg」）。
- 时长：1 小时以上「9小时5分」，不到 1 小时「42分钟」；计时中显示数字时钟「12:41」，满 1 小时「1:25:08」；计时结果「12分08秒」。
- 相对时间「13分钟前」；预测倒计时「38分钟后 / 现在 / 已过预计时间」；尿布「3湿 2脏」（湿 = 小便 + 混合，脏 = 大便 + 混合）；统计 KPI 平均值保留一位小数，整数不带「.0」。
- 提示框按钮写明确动词（「删除」「恢复」「放弃」），不写「确定」；胶囊提示只有一个动作（「撤销」或「继续计时」）。
- 界面文字不用 emoji。

## Components

MDC 只当引擎，外观都在 `common` 的 `Widget.BabyCare.*` 样式和 `components` 的控件里。用法见 `docs/ui-guidelines.md`；改通用组件后在 Debug 组件展示页逐项核对。

| 组件 | 外观 | 实现 |
|---|---|---|
| 主按钮 | 胶囊，高 50dp，主题色实色底白字；一屏最多一个 | `Widget.BabyCare.Button.Filled` |
| 浅色按钮 | 胶囊，选中底 + 强调字 | `Widget.BabyCare.Button.Tinted` |
| 文字按钮 | 无底，强调字 | `Widget.BabyCare.Button.Plain` |
| 危险按钮 | 胶囊，填充色底 + 危险色字 | `Widget.BabyCare.Button.Destructive` |
| 圆形图标按钮 | 34dp 填充色圆，触控区 48dp | `Widget.BabyCare.Button.Icon` |
| 分段控件 | 灰轨 + 白滑块（深色为灰滑块），最多 5 段、等宽、只放文字 | `SegmentedControlView` |
| 开关 | 胶囊开关，打开时轨道主题色；只放在列表行里 | `Widget.BabyCare.Switch` |
| 选项 chip | 胶囊；选中为选中底 + 强调字；放不下时一行横滑 | `Widget.BabyCare.Chip` + `DirectionLockHorizontalScrollView` |
| 加载指示器 | 主题色圆形进度环；超过 300ms 才出现 | `Widget.BabyCare.Progress` |
| 分组列表 | 圆角组、从文字处开始的分隔线、首尾行圆角裁切水波纹；行数固定的页面用静态分组卡片 | `GroupedInsetDecoration`、`GroupLayout` |
| 表单行 | 左标签右数值，点开编辑；数字后可带单位；错误写在行下；大字号可纵排 | `FormRowView` |
| 列表行 | 线条图标 + 标题 / 副标题 + 数值 + 行尾箭头、对勾或开关；当前页面的入口用选中底 + 强调字 | `ListRowView` |
| 状态标签 | 填充色胶囊 + 二级文字，只写状态（如「计时中」），不用主题色或类别色 | `Widget.BabyCare.Tag` |
| 头像 | 圆底一个字：中日韩名字取最后一个字，其他取首字母；底色按宝宝性别取主题色；还没有名字时是中性灰底宝宝图标 | `AvatarView` |
| 底部面板 | 抓手、「取消 · 标题 · 确定」顶栏、顶部 28dp 圆角、底色铺到导航栏后面；两档高度；手指在滚轮或列表上时不响应下拉 | `BabyCareSheet` |
| 选项面板 | 分组列表式单选，标签靠起始边，选中行尾打勾；选了马上能看到效果的设置点选即生效、不显示「确定」；选项可带单色或对半双色色块 | `BabyCareChoiceSheet` |
| 动作面板 | 分组面板上 2–4 个圆角卡片方块，点按即执行，可带类别图标和一行提示 | `BabyCareActionSheet` |
| 日期时间面板 | 日期 chip + 时、分两列滚轮；另有只选时间等模式 | `BabyCareDateTimeSheet` |
| 长文本面板 | 抓手 + 居中标题 + 可滚动正文，先半屏、上拉全高；隐私政策、开源许可 | `BabyCareTextSheet` |
| 提示框 | 只用于不可逆操作；标题左对齐，按钮全宽上下排列，破坏性按钮红字 | `BabyCareAlertDialog` |
| 长按菜单 | 卡片底、16dp 圆角、浮层阴影的一列动作，贴着条目靠行尾弹出，放不下时翻到上方；破坏性动作红字 | `BabyCareActionMenu` |
| 胶囊提示 | 深色胶囊 + 一个动作，停留 4–5 秒，出现在导航栏上方 | `BabyCareSnackbar` |
| 大标题顶栏 | 大标题 ↔ 顶栏小标题，滚动底半透明 + 下缘渐隐 | `BaseToolbar.bindLargeTitle` |
| 类别图标 | 浅底圆形 + 类别色线条图形 | `CategoryIconView` |
| 首页记录行 | 类别图标 + 等高双行（距上次 + 今日总量）+ 48dp「+」 | `item_dashboard_record_row` |
| 计时环 | 60 秒呼吸圆环 + 大号等宽数字；未开始、进行中、已暂停、待保存四种外观 | `TimerRingView` |
| 状态提示条 | 卡片底 + 状态色图标与文字 + 可选一个动作（如待核对的「核对」） | `StatusBannerView` |
| 页面状态 | 加载圈；出错与空态是线性图标 + 一句说明 + 一个浅色按钮 | `PageStateView` |
| 图表 | 卡片底；刻度 Caption 三级文字，网格线分隔线色；数据用类别色，参考带用中性灰；点按出填充色气泡，其余数据变淡；每个数据点有读屏节点 | `ScheduleChartView`、`StatisticsBarChartView`、`StructureBarView`、`GrowthChartView` |

### 图标

- 用 Lucide + Lucide Lab（ISC，许可声明在 `common/src/main/assets/licenses/lucide.txt`），库里没有的婴儿图形按同一网格补画。全 App 只用一种风格：24 画布、2 描边、圆头圆角，没有填充款；选中态用浅底和对勾表达。
- 应用内图标 `ic_cat_*`（9 个类别）与 `ic_sym_*`（通用）：路径统一写中性黑 #FF000000，由调用方 tint；矢量里不写 `?attr/`。导航和设置里的图标用中性灰，类别图标放进 `CategoryIconView`。
- 系统表层图标由 SystemUI 或桌面在 App 主题之外加载：`ic_stat_*`（通知小图标）、`ic_qs_*`（磁贴）是纯白单色轮廓、24dp、不能靠 tint；`ic_shortcut_*`（快捷方式）是 44dp 浅灰圆底 + 启动图标品牌色图形，颜色直接写进矢量。
- 向前、向后类图标（chevron-left、chevron-right、rotate-ccw）设 `android:autoMirrored="true"`。

| 类别 | 类别图标 | 子类图形 |
|---|---|---|
| 喂养 | bottle-baby（Lab） | 母乳 自绘；配方奶 bottle-baby；混合 自绘；辅食 soup；其他 milk |
| 睡眠 | moon | 醒着 sun；睡着 moon |
| 尿布 | diaper（Lab） | 小便 droplet；大便 自绘；混合 自绘；干净 sparkles |
| 健康 | heart-pulse | 体温 thermometer；用药 pill；疫苗 syringe；就医 stethoscope；症状 clipboard-plus |
| 成长 | sprout | 体重 weight；身高 ruler；头围 自绘 |
| 里程碑 | star | 翻身、坐、爬、站 自绘同比例姿态；走 footprints；第一个词 speech；第一颗牙 自绘；自定义 sparkles |
| 护理 | bath | 洗澡 bath；剪指甲 scissors；护肤 droplets；按摩 hand-heart；清洁鼻子 自绘；清洁耳朵 ear |
| 活动 | sun | 户外 trees；趴卧练习 自绘；游泳 waves-horizontal；玩耍 toy-brick |
| 其他 | ellipsis | 拍嗝 自绘；哭闹 face-slightly-frowning；吐奶 自绘；自定义 pencil |

### 启动图标

遵循 Android 自适应图标规范：108dp 画布、16.67% inset、图形在 66dp 安全圆内；`<monochrome>` 层是纯 alpha、无底色无阴影；不按性别与深浅色区分。图形是 `docs/product-audit-2026-12-15/launcher-candidates.html` 里的候选 C「脚丫」（固定鼠尾草绿底、白色脚印）；`ic_stat_babycare`、`ic_qs_babycare` 与快捷方式图标都从同一轮廓提取。

## Do's and Don'ts

Do:

- 用语义属性取色：`?attr/colorSurface`、`?attr/colorTextPrimary`、`?attr/colorBrand`、`?attr/colorBrandForeground`、`?attr/colorDanger` 等；新颜色同时提供 `values` 与 `values-night`。
- 用分组列表、大标题和留白建立层级；改动前后在相同窗口、字号、主题和数据下看整屏截图，没看过的页面和状态标为未验证。
- 深色模式和 4 种主题色逐一验证，不从浅色海蓝推断。
- 不可逆操作才弹提示框；瞬时新增、编辑和删除用胶囊提示提供撤销。
- 自绘控件提供读屏语义（虚拟节点或 AccessibilityDelegate），类别同时给图标形状和文字。

Don't:

- 不用描边、底部色条或白字实色块表达选中；不给卡片加描边或阴影。
- 不把类别色用在按钮、选中态或文字强调上，也不让类别色跟随主题色。
- 不加浮动工具条、每行一个彩色方块的设置图标或多色节律条。
- 不在布局里写 `#RRGGBB`、`android:textSize`、用户可见的硬编码文本或裸 dp 数值。
- 不用 emoji 作为图标或界面文字；不在矢量路径里写 `?attr/`。
- 不把尺寸达标、无溢出或自动化检查通过当成视觉验收通过。
