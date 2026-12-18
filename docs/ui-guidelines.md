# BabyCare Android UI 开发规范

视觉源头是根目录 `DESIGN.md`（颜色、字阶、形状、动效、组件外观）；本文写 Android 上怎么落地：用哪个属性、样式和组件，交互和无障碍怎么做，页面有哪些不能破坏的行为。资源以 `common` 的 theme、color、style、dimen 为准；模块边界、MVVM 分层与多语言流程见 `AGENTS.md`，本文不重复。

## 视觉判断与审查顺序

UI 修改的目标是整屏舒适、协调，信息清楚，操作自然。每个受影响页面按这个顺序检查：

1. 先看真实的整屏画面：主任务、信息主次、分组、视觉重心、颜色关系和留白。单个控件和数值放回所在页面判断。
2. 针对看到的问题调整，保留原本清楚自然的部分；不从一个局部问题推出全 App 统一增高、放大、去色或套卡。
3. 在相同窗口、字号、主题和数据下对比改前改后的整屏；长页同时看首屏和后面的内容。原型标明是原型，没看过的页面和状态标为「未验证」。
4. 实际操作，检查可读性、大字号和读屏。构建、测试和数值检查只能发现具体问题，不能代替视觉判断。

尺寸与间距是设计手段，不是评分：不机械统一输入、选择和操作的高度，不为了凑尺寸放大图标、背景或留白。报告里分别写规范修订、代码实现和实际画面验证。

## 主题与颜色

`ThemeManager.applyTheme` 在 Activity 创建前先 `setTheme(AppTheme)`，再把主题色 overlay（`ThemeOverlay.BabyCare.Ocean` / `Rose` / `Sage` / `Graphite`）叠上去。主题色全局一个，默认跟随当前宝宝性别（男孩和性别未知用海蓝，女孩用玫瑰）；用户在设置里固定一种后（`setFixedColor`）不再跟随。不新增主题、不开动态取色。

- 宝宝切换或设置改动后调用 `ThemeManager.updateAppliedColor(gender)`，返回 true 才需要重建；重建用 `ThemeSwitchTransition.recreateWithFade(activity)`：把当前画面截图盖在新 Activity 上 200ms 淡出，系统关闭动画或窗口尺寸变化时直接重建。抽屉打开时等它关上再重建。
- 只需要某个宝宝的颜色（头像底色）用 `ThemeManager.colorFor(gender)`，不读当前主题。

布局只用语义属性取色：

| 用途 | 属性 |
|---|---|
| 页面底 / 卡片、面板 | `?attr/colorBackground` / `?attr/colorSurface` |
| 分组型底部面板底 / 面板内卡片与磁贴（浅色灰底配白卡，深色深灰底配次级深灰卡） | `?attr/colorSheetGroupedBackground` / `?attr/colorSheetGroupedSurface` |
| 填充（分段轨道、圆形图标按钮、未选中 chip、进度槽） | `?attr/colorFill` |
| 装饰分隔线 / 需要边界的控件描边 | `?attr/colorSeparator` / `?attr/colorControlBorder` |
| 文字：主 / 二级 / 三级（提示、刻度） | `?attr/colorTextPrimary` / `?attr/colorTextSecondary` / `?attr/colorTextHint` |
| 主按钮与保存按钮的实色底、上面的白字 | `?attr/colorBrand`、`?attr/colorOnBrand` |
| 强调文字、文字按钮、选中字 | `?attr/colorBrandForeground` |
| 选中底、浅色按钮底 | `?attr/colorBrandContainer` |
| 深色胶囊提示里的动作字 | `?attr/colorBrandInverse` |
| 危险 / 提醒（`colorError` 指向危险） | `?attr/colorDanger` / `?attr/colorWarning` |
| 图标着色：中性 / 二级 / 强调 | `?attr/iconColorPrimary` / `?attr/iconColorSecondary` / `?attr/iconColorBrand` |

- 类别色是固定颜色资源 `@color/category_<类别>`（线条）与 `@color/category_<类别>_bg`（浅底），9 个类别：feeding、sleep、diaper、care、activity、health、growth、milestone、other。只给 `CategoryIconView` 和图表用，代码里通过 `CategoryIconView.Tone` 取，不跟随主题。
- 光标、选择手柄、文字选中高亮、水波纹和焦点环都由主题映射到品牌色，控件不要单独覆盖。
- 页面 XML 不写 `#RRGGBB`。需要新颜色时先判断它是中性、主题、类别还是状态，放进 `common` 的 `values/colors.xml` 与 `values-night/colors.xml`，在浅色、深色 × 4 种主题色下都核对；只在一个模式下碰巧对的现有颜色不要复用，新增语义明确的资源。
- 同一含义只有一种选中样式：`colorBrandContainer` 底 + `colorBrandForeground` 字，选中项加粗；分组列表和选项面板里的单选在行尾打勾。不用描边、底部色条或白字实色块表达选中，未选中的 chip 也不加描边。

## 文字、尺寸与形状

- 字号只用 `TextAppearance.BabyCare.*`，布局里不写 `android:textSize`；缺层级时扩展 TextAppearance，不新增 `sp_N`。字阶见 `DESIGN.md`「Typography」。
- 数字用带 `tnum` 的样式（Timer、Display1、Display2），或给 TextView 设 `android:fontFeatureSettings="tnum"`；时间、时长、数量跳动时宽度不变。
- 二级页面大标题用 `Widget.BabyCare.LargeTitle`，分组标题用 `Widget.BabyCare.GroupTitle`。
- 尺寸先用 `common/src/main/res/values/dimens.xml` 的语义 dimen：`page_horizontal_padding`、`card_padding`、`group_spacing`、`group_title_gap`、`list_row_min_height`、`record_row_min_height`、`icon_text_gap`、`min_touch_target`、`button_height`、`chip_height`、`separator_width`、`radius_*`、`category_icon_list` / `category_icon_panel` 等。从设计稿还原且没有可复用语义的几何尺寸用 `dp_N`（如 `@dimen/dp_28`）；同一数值在多个页面出现时提为语义 dimen。
- 形状用 `ShapeAppearance.BabyCare.*` 与 `radius_*`：分段滑块 8、输入与分段轨道 10、分组 16、卡片 22、提示框与胶囊提示 24、面板 28；按钮、chip、头像全圆角。

## 层级与浮层

- 普通页面的卡片、列表项、输入区、统计模块不加阴影（不写 `android:elevation`、`translationZ`、非零 `cardElevation`），也不加描边；层级靠页面底与卡片的底色差、留白和组标题。
- 阴影和遮罩只出现在 `components` 提供的浮层上：`BabyCareSheet` 系列、`BabyCareAlertDialog`、`BabyCareSnackbar`。页面不自建 Dialog、PopupWindow 或带阴影的浮动条；遮罩深浅由 `scrim_sheet`、`scrim_alert` 控制。
- 浮层不透明，不做背景模糊。顶栏的半透明底和下缘渐隐由 `BaseToolbar` 大标题模式负责，页面不再画顶栏分隔线。

## 组件用法

MDC 1.14 是引擎，外观来自 `Widget.BabyCare.*` 和 `components` 的控件。改了通用组件就打开 Debug 组件展示页核对（见本节末尾）。

### 按钮、开关、chip、加载

- 按钮四款：`Widget.BabyCare.Button.Filled`（主按钮，一屏最多一个，保存也用它）、`.Tinted`（次要操作）、`.Plain`（文字按钮）、`.Destructive`（破坏性操作）。按钮文字写动词。
- 步进按钮 `Widget.BabyCare.Button.Icon.Stepper`：视觉 42dp 圆（比图标按钮大一档）、触控区 48dp，到边界时禁用变灰；`contentDescription` 写「增加 10 ml」，数值所在的容器设为读屏实时区域，步进后念出新值。
- 小号次按钮 `Widget.BabyCare.Button.Tinted.Small`：视觉 36dp 胶囊、Body2 字、行尾 16dp 箭头（`app:icon` 配 `ic_sym_chevron_right`），触控区仍是 48dp；放在面板标题行右侧、表单时间行这类「当前值 ›」入口（如一键尿布的「现在 ›」）。
- 圆形图标按钮用 `Widget.BabyCare.Button.Icon`：视觉 34dp，布局宽高写 `@dimen/min_touch_target`（48dp），不要 `wrap_content`，否则会被拉成横向胶囊；必须有 `contentDescription`。
- 按下缩小回弹：`BabyCareMotion.attachPressFeedback(view)`，用在卡片、记录行这类整块可点的区域，按钮自带水波纹，不再叠加。
- 开关用 `Widget.BabyCare.Switch`，只放在列表行里，开关与行标题用 `labelFor` 关联，整行可点。
- 选项 chip 用 `Widget.BabyCare.Chip` + `ChipGroup`（`singleSelection`）。一行放不下时外面包 `DirectionLockHorizontalScrollView` 横滑，不折成多行；横向 RecyclerView 调 `HorizontalNestedScrollTouchDelegate.attachTo`。原理见 `docs/tech/horizontal-nested-scroll-conflict.md`。
- 加载指示器用 `Widget.BabyCare.Progress`，超过 300ms 才出现（`PageStateView.showLoading(msg, delayMillis)`）。

### 分段控件

`SegmentedControlView`：`setSegments` 设文字，`setSelectedIndex(index, animate, notify)` 改选中，`onSegmentSelected` 收回调。最多 5 段、等宽、只放文字；切换动画、触感和「单选组」读屏已内置。不要用 RadioGroup 或 TabLayout 拼分段效果。

### 分组列表与表单行

- 行数由数据决定的分组列表（抽屉、备份报告）用 RecyclerView（`baby_recyclerview`）+ `GroupedInsetDecoration(context, groupKeyOf)`：同一 key 的连续行画成一组，首尾圆角、组间 24dp、分隔线从文字处开始。行背景透明，按压用 `?attr/selectableItemBackground`；数据变化导致首尾行改变时调用 `invalidateItemDecorations()`。卡片默认离列表左右各一个页面边距；列表放在已有页面边距的内容列里（备份页）时传 `horizontalInset = 0`。
- 行数固定的静态分组（设置、宝宝资料、备份操作）用 `GroupLayout` 包住各行：卡片底色 + 分组圆角，只在相邻的可见行之间画 0.5dp 分隔线（从文字处开始），隐藏某一行不会留下多余的线；页面不再手写分隔线 View。
- 组标题是独立的行，用 `Widget.BabyCare.GroupTitle`；组下方的说明用 `Widget.BabyCare.GroupFooter`，和组标题同样缩进、二级文字色。
- 只作用于这一组的操作（如备份页导入报告的「清空」）放在组标题行右侧，用 `Widget.BabyCare.Button.Plain` + Label 字号：按钮保持 48dp 触控高度，标题行上移、下方列表上移同样距离，组标题仍是组间距 24dp、到卡片 6dp；没有可操作的内容时按钮设为 INVISIBLE，标题位置不跳。
- 导航和设置行用 `ListRowView`：`rowIcon`（24dp 线条图标）、`rowTitle`、`rowSubtitle`、`rowValue` 与行尾 `rowAccessory`（`NONE` / `CHEVRON` 进入下一页 / `CHECK` 单选已选 / `TOGGLE` 开关）。开关行整行可点，开关本身不单独接收点击，读屏按开关朗读状态；`isCurrent = true` 表示「就是当前页面」（抽屉里的当前入口），用选中底 + 强调字，不再放箭头。禁用用 `isEnabled = false`（38% 透明）。只展示、不可点的行（睡眠分段明细）设 `isStatic = true`：不画水波纹，读屏把整行当一段文字读。`rowValue` 在行尾最宽 160dp，一行放不下（大字号下的「20:00–07:00」）时自动移到标题下面整行显示，不在数字中间折行；页面不用自己处理。
- 状态标签用 `Widget.BabyCare.Tag`（中性填充胶囊 + `TextAppearance.BabyCare.Tag`），只写状态文字（如「计时中」），不用主题色或类别色，也不单靠颜色表达。
- 表单字段用 `FormRowView`：`SELECT` 模式左标签右数值、点开面板编辑；`INPUT` 模式直接输入（`editText` 暴露给页面）。空值显示提示色的 `hint`，错误用 `setError` 写在行下，大字号时标签和值可以纵排。数字后的单位用 `suffix`（`formSuffix`），有值或正在输入时才显示，空着时不出现「未填写 kg」。不用假输入框 EditText 或原生 Spinner。

### 底部面板与提示框

- 所有面板都继承 `BabyCareSheet`（`BottomSheetDialogFragment`）：子类实现 `hasContent()` 与 `onCreateSheetView()`，用 `bindHeader` 生成「取消 · 标题 · 确定」顶栏，通过 `showIn(context)` 显示。回调只存在内存里，系统重建恢复出来的实例会自己关掉，页面重建后按状态重新弹出。app 模块的页面专属面板也继承它。
- 旋转、分屏和窗口尺寸变化都会重建页面，弹窗不能因此消失。由 ViewModel 状态驱动的弹窗（备份导入确认、失败说明、欢迎页恢复）本来就会重放；其余页面级面板和提示框用 `DialogRestorer`：弹出时 `show(key) { … }`，`onSaveInstanceState` 里 `save`，initView 里 `restore` 按 key 重新弹出（需要先有数据的，等内容渲染或表单恢复后再弹），`onDestroyView` 里 `dismiss`。只记仍在显示的弹窗，选完立即重建的面板（主题色、深色模式）不会再弹出；面板里再打开的下一层用 `argsProvider` 写进参数（如调光时段面板里的时间面板）。页面不要在 `onPause` 里关页面级弹窗：旋转时 `onPause` 早于保存状态。
- 面板高度：`Detent.FIT` 按内容高度；`Detent.LARGE` 先停半屏、可上拉到全高，长内容放在面板内的 NestedScrollView 里滚动。
- 面板里有滚轮、可滚列表等需要竖向拖动的内容时，用 `protectFromSheetDrag(view)` 包起来，手指在上面时面板不跟着下拉，只能拖抓手和顶栏关闭。
- 单选用 `BabyCareChoiceSheet.show(context, title, options, selectedValue, onSelected)`：分组列表式选项、行尾打勾、标签靠起始边。默认先选再点「确定」；选了马上能看到效果的设置（主题色、深色模式、统计的作息起点）传 `instantSelect = true`，不显示「确定」，点选即生效并收起。选项可带色块圆点：`ChoiceOption.swatchColor` 画单色，再给 `secondarySwatchColor` 就画对半双色（「跟随性别」的海蓝 / 玫瑰）；带色块时分隔线从文字处开始。
- 二到四个互斥动作、点一下就执行（如「从哪一侧开始」）用 `BabyCareActionSheet.show(context, title, actions, columns, onSelected)`：分组面板（`groupedSurface = true`）上的圆角卡片方块，可带类别图标和一行提示（如「上次」），点按即关闭并执行，没有「确定」。有当前值的设置项用选项面板，它能在行尾标出当前选中项。
- 整页阅读的长文本（隐私政策、开源许可）用 `BabyCareTextSheet.show(context, title, body)`：抓手 + 标题 + 可滚动正文，先停半屏、上拉全高，不用提示框。
- 时间用 `BabyCareDateTimeSheet.show(context, title, initialTime, mode, minTime, maxTime, …)`。记录时间默认 `DateTimeMode.DAY_CHIP_TIME`（今天、昨天等日期 chip + 时、分两列滚轮）；只选时间用 `TIME`。结束时间用 `minTime` 限制不早于开始，不在确认后再报错。
- 列表条目的长按菜单用 `BabyCareActionMenu.show(anchor, items)`：贴着条目靠行尾弹出一列动作（「编辑」「删除」，删除用 `destructive = true` 红字），放不下时翻到条目上方，带长按触感；它是一次性的，旋转后不恢复，页面在 `onDestroyView` 里调用返回值的 `dismiss()`。不用整页对话框或 `ListPopupWindow`。
- 提示框只给不可逆操作：`BabyCareAlertDialog.showConfirm(…)`，破坏性操作传 `isDestructive = true`，`confirmText` 写明确动词（「删除」「恢复」「放弃」），不写「确定」；纯说明用 `showAlert`。
- 宽窗口里面板限宽 `picker_sheet_max_width` 居中贴底；面板底色会铺到导航栏后面，页面不要再给面板加底部 padding 色块。

### 胶囊提示

`BabyCareSnackbar.show(anchor, message, actionText, onAction, onDismissed)` 替代 Toast：只有消息时停留 4 秒，带动作时 5 秒，只能有一个动作（「撤销」或「继续计时」）。它出现在导航栏上方，TalkBack 会朗读。延迟提交的删除在 `onDismissed(actionTaken = false)` 时才真正落库。

记录的新增、删除、编辑和计时保存不直接调它，统一走 app 的 `RecordFeedback`（`home/record/RecordFeedback.kt`）：`showAdded`、`showDeleted`、`showEdited`、`showTimerSaved`。提示挂在 Activity 内容区上，记录页保存后立刻出栈，「撤销」仍留在回到的页面上；反向操作由 `RecordUndoRunner` 在进程级作用域里执行，页面重建或出栈都不影响，失败时再弹一条说明。记录的简短称呼（「小便」「配方奶 140 ml」「睡眠 1小时5分」）用 `RecordLabels`，时长用 `common` 的 `DurationText`。

### 页面骨架

- Toolbar 用 `BaseToolbar`。二级页面开大标题模式：布局里放 `Widget.BabyCare.LargeTitle` 的标题和副标题，调用 `bindLargeTitle(largeTitle, scrollingView)`，滚动后收成顶栏居中小标题；页面销毁时由 BaseToolbar 自己解绑。
- 页面级加载、错误和可恢复空态用 `PageStateView`：`showLoading`、`showMessage`（一个线性图标 + 一句说明 + 一个浅色按钮）、`hide`；页面只按 `UiState` 切换并转发重试事件。
- 局部失败或需要用户处理的状态用 `StatusBannerView`：`tone` 选 `WARNING` / `DANGER`，`setIcon`、`text`、`setAction`（最多一个动作，如待核对的「核对」）。

### 头像

`AvatarView`：圆底 + 一个字。中日韩名字取最后一个字，其他取首个字母或数字并大写；还没有名字（资料页新建）时画 `?attr/colorFill` 圆底和中性灰宝宝线条图标，不出现空的主题色圆。底色用 `ThemeManager.colorFor(gender)`，字用 `?attr/colorOnBrand`。尺寸用 `avatar_size_list`（列表，32dp）、`avatar_size_header`（首页顶栏，40dp）、`avatar_size_profile`（资料页，72dp）。头像只是装饰，读屏读旁边的名字。

### 类别图标、记录行与计时环

- `CategoryIconView.bind(tone, glyph)`：浅底圆形 + 类别色线条图形；列表里 `category_icon_list`（32dp），面板里 `category_icon_panel`（44dp），图形大小自动切换。旁边必须有类别文字。
- 首页记录行 `item_dashboard_record_row`：类别图标 + 等高双行（距上次、今日总量）+ 48dp「+」图标按钮；大字号或英文下第二行最多折成两行，这一行变高也不截断总量。「+」的 `contentDescription` 要带类别名（如「记录尿布」），不能所有行都读「添加」。
- `TimerRingView`：`setState(state, elapsedMillis)` 切换 `NOT_STARTED`、`RUNNING`、`PAUSED`、`PENDING_SAVE`；`tone` 选类别，`sideLabel` 写侧别。运行时 60 秒走一圈（第 1 分钟长满、第 2 分钟收回，交替进行），暂停变中性灰并停住，待保存画满一圈；数字放不下时自动缩小。系统关闭动画时每秒跳一格，不连续移动。
- `home/record/timer/TimerSectionView`：计时页的上半部分，喂奶、睡眠、活动共用。`render(snapshot, interactive)` 画一份 Room 快照（为空即未开始）：待核对提示条、计时环、「开始于 22:31 ›」（待保存时是「19:43–21:43 ›」）、`showSides` 时的左右两块侧别、`longThresholdMs` 超出时的「已计时 3小时，时间对吗？」+「调整结束时间」。侧别块：正在计时的一侧用选中底（`bg_timer_side`）+ 强调字并写「正在计时」，另一侧写「点一下换到右侧」，暂停时写「点一下继续」，未开始时写「点一下开始」，上次最后喂的一侧标「· 上次」；待保存时只显示时长、不可点。命令写库中 `interactive` 为 false：点击不响应，但不变灰。
- `home/record/timer/TimerTimesSheet`：待保存的「调整时间」和待核对的「核对」共用面板，开始、结束两行各自弹滚轮、改完立即写库；核对时多一段说明和「时间没问题」（`acknowledgeReview`）。开始不能晚于第一段的结束，结束不能早于最后一段的开始、不能晚于现在。
- `home/record/formula/AmountStepperRowView`：混合喂养的紧凑单行奶量「奶量 − 0 ml +」，从 0 开始，0 保存为空（不记 0）；编辑历史时没动过就原样保存，oz 换算不改旧值。
- `home/record/solid/SolidFoodFormView`：辅食表单「9 大类横滑 chip → 二级子类 chip → 食物名 / 自动单位的数量 / 首次尝试开关」；选了具体食物、开了「首次」且 `SolidFoodType.isAllergenRisk` 为真时，在开关下方内联提醒色的过敏提示。

### 图表

- 统计和成长的图表是 app 内的自绘 View：`statistics/widget/ScheduleChartView`（24 小时作息图）、`StatisticsBarChartView`（趋势柱状图）、`StructureBarView`（构成堆叠条）、`growth/widget/GrowthChartView`（成长曲线），共用 `statistics/widget/ChartPaints` 的画笔和基线工具。
- 图表放在卡片里；刻度文字用 `TextAppearance.BabyCare.Caption`（三级文字色），网格线用 `?attr/colorSeparator`，数值刻度写在右侧，最上面一格带单位。数据用类别色，参考带和参考线只用中性灰（`?attr/colorFill`、`?attr/colorSeparator`、`?attr/colorControlBorder`）。
- 点按数据出气泡：填充色胶囊 + `Label` 文字 + 一条细竖线指向数据，其余柱子变淡；再点同一处或别处空白收起。点按热区至少半个 `min_touch_target`。
- 每个数据点、柱子或作息行都是 `ExploreByTouchHelper` 虚拟节点，读屏读完整日期和数值，键盘可逐个聚焦（2dp 主题色焦点环）。数据变化时只要数据点身份和纵轴范围没变，就保留选中的气泡。

### Debug 组件展示页

debug 包桌面上有「组件展示」入口（`app/src/debug/.../ComponentShowcaseActivity`），列出全部按钮、分段、开关、chip、分组列表、表单行、记录行、类别图标、全部图标、计时环、提示条、页面状态和各类浮层。顶部两排分段切换 4 种主题色和深浅色，也可以用命令直接打开指定组合：

```bash
adb shell am start -n com.zero.babycare/.debug.ComponentShowcaseActivity --es overlay sage --es night dark
```

`overlay` 取 `ocean` / `rose` / `sage` / `graphite`，`night` 取 `system` / `light` / `dark`。改通用组件、颜色或图标后，至少在浅色、深色 × 改动涉及的主题色下滚动截图核对；图标网格加载失败会在 logcat 的 `BabyCareShowcase` 里打印数量。

## 图标

- 应用内图标都在 `common/src/main/res/drawable`：`ic_cat_*` 是 9 个类别图标，`ic_sym_*` 是通用符号。新代码只用这两类，旧页面里的老图标随 P2–P5 迁移替换，不再新增引用。
- 来源是 Lucide 与 Lucide Lab（ISC，`common/src/main/assets/licenses/lucide.txt`），库里没有的婴儿图形按同一网格补画。新增图标时保持 24×24 viewport、`strokeWidth="2"`、`strokeLineCap` 与 `strokeLineJoin` 为 `round`、不填充；路径颜色写 `#FF000000`，文件头注释写明来源图标名。矢量里不写 `?attr/`。
- 着色交给调用方：`app:tint` / `imageTintList` 用 `?attr/iconColorPrimary`、`?attr/iconColorSecondary`、`?attr/iconColorBrand`；类别图标交给 `CategoryIconView`。导航和设置里的图标不加底、用中性灰。
- 方向性图标（chevron-left、chevron-right、rotate-ccw 等）加 `android:autoMirrored="true"`。
- 系统表层图标在 App 主题之外加载，不能靠 tint：通知小图标 `ic_stat_*`、磁贴 `ic_qs_*` 用纯白单色轮廓；快捷方式 `ic_shortcut_*` 把颜色直接写进矢量。提醒和计时通知按类别用 `ic_stat_feeding` / `ic_stat_sleep`，6 种活动计时复用 `ic_stat_babycare`。
- 纯装饰图标 `contentDescription="@null"`；可点击图标必须有描述。界面不用 emoji 当图标。

## 交互

### 确认与撤销

| 操作 | 反馈 |
|---|---|
| 瞬时新增（一键尿布等） | 不弹确认；胶囊「撤销」= 删除这条记录 |
| 删除单条记录 | 不弹确认；胶囊「撤销」= 校验宝宝仍在、没有被备份覆盖后，按原实体快照和原 ID 重新插入，并经 `BabyRecordChangeBus` 刷新提醒与小组件 |
| 编辑记录 | 不弹确认；胶囊「撤销」= 回滚到编辑前的完整快照 |
| 计时「结束并保存」 | 胶囊只给「继续计时」：同一事务里确认该宝宝同一计时槽位没被新计时占用，再把记录改回计时中并换新的 sessionId，保存到点「继续计时」之间算暂停；提示还在时同一槽位开始了新计时，提示立即关闭，不再提供这个动作；万一点下时才被占用，提示「已经有一个在计时，没法接着计」 |
| 删除宝宝、恢复备份、清除全部数据、放弃进行中的计时 | 必须用提示框确认，破坏性按钮红字 |

- 删除入口以长按菜单（`BabyCareActionMenu`）和编辑页底部为主，避开右边缘返回手势；列表记录同时用 `ViewCompat.addAccessibilityAction` 注册「编辑」「删除」，点按的读屏动作名改成「编辑」。
- 离开页面：计时进行中或暂停中直接离开、不弹窗（状态已落库，首页和通知能回来）；编辑历史记录或宝宝资料并且真的改了字段，才弹「放弃这次修改？」（按钮「放弃」红字）。只是点了 Tab、没改值不算修改。没改过时 `interceptsSystemBack()` 返回 false，交给页面栈跟手返回；改动让这个结果变化时调用 `MainActivity.onBackInterceptionChanged()` 重新决定由谁处理返回。
- 一键尿布、开始 / 结束计时、保存统一 500ms 防抖 + 提交中锁，防止半夜双击写出重复记录。通知、小组件、磁贴写入 Room 后经 `BabyRecordChangeBus` 和 Room Flow 同步前台页面。

### 时间输入与校验

- 时间默认「现在」，快捷 chip：现在、5、15、30 分钟前；日期 chip：今天、昨天。精确调整用时、分两列滚轮，不再有秒列。
- 没有手动改过的时间戳保留原有的秒级精度；编辑不足 1 分钟的计时记录时，不因分钟截断误判「结束早于开始」。
- 时间输入未完成时不能沿用旧时间戳；原始文本随草稿恢复，保存时定位到出错字段。
- 校验错误写在字段下方并说明怎么改。ViewModel 指定出错字段，保存时聚焦并滚动到该字段，重复保存仍能定位；改正输入或切换类型后清掉旧错误。左右喂养时长这类相同提示的输入分别关联语义标签，读屏能区分。

### 键盘与滚动

- 每个输入框都设 `imeOptions`：中间字段 `actionNext`，单字段或最后一项 `actionDone` 并直接提交。体温、成长、用药等数值小面板打开即聚焦并弹数字键盘。
- 输入框被键盘遮挡的处理见 `docs/tech/keyboard-safe-scroll.md`；贴底的保存键用 `applyNavigationBarOrImeMargin()`。
- 滚动到边界不显示发光、拉伸或回弹：Fragment 的滚动容器由 `BaseFragment` 统一关闭；独立滚动容器和面板里的滚动列表写 `android:overScrollMode="never"`。
- 横向 chip 行和横向列表嵌在纵向页面或面板里时，按上文接方向锁。

### 反馈、动效与触感

- 反馈用胶囊提示 + 字段下的行内错误 + 触感，不用 Toast。
- 动效走 `BabyCareMotion`：`animate` / `springValue` 用预设弹簧（SMOOTH、SNAPPY、QUICK、BOUNCY），系统关闭动画时直接设值；不用固定时长的补间做弹性效果。页面转场用 AndroidX Transition 或 animator 资源，系统预测性返回才能跟手。
- 触感走 `BabyCareHaptics.perform(view, Moment.X)`，每种触感只用于 `DESIGN.md`「Motion & Micro-interaction」表里的时机。分段控件已内置。
- 页面切换调用 `MainViewModel.navigateTo(NavTarget.X)`，回上一页调用 `navigateBack()`。系统返回默认交给页面栈，预测返回时页面跟手滑出；只有需要先确认（如编辑后要放弃修改）时才实现 `BackPressHandler`，并且只在确实需要时让 `interceptsSystemBack()` 返回 true，否则会失去跟手动画。不自定义边缘滑动返回，顶栏左侧只放向上图标。
- 页面栈下层的页面是 hide 而不是销毁，重新显示时走 `onHiddenChanged(false)`；出栈的页面才销毁。保存、导入这类离开页面后还要做完的任务，放在不随页面销毁的作用域里。

## 无障碍

- 触控区 ≥48dp；字号跟随系统到 200% 不截断主内容，不全局禁用字体缩放，也不改 DisplayMetrics 让界面整体变小。窄窗口和大字号靠换行与重排适配，可复用 `AdaptiveRowLayout`、`AdaptiveTrailingLayout`；「前面几项靠起始边、最后一项靠末端」放得下就一行、放不下就纵排的，用 `InlineOrStackLayout`。
- 可点击图标必须有 `contentDescription`；表单标签用 `labelFor` 关联输入；选中项同步原生 checked / selected 状态，局部刷新保留当前焦点。
- 自绘视图（计时环、分段控件、日历、24 小时作息图、成长曲线、柱状图）用 `ExploreByTouchHelper` 虚拟节点或 `AccessibilityDelegate` 提供语义，例如计时环读作「左侧，8分20秒，进行中」。开始、暂停、保存等状态变化要朗读。
- 外接键盘和大屏：所有可交互元素和虚拟节点都能用 Tab 与方向键到达，焦点环 2dp `?attr/colorBrand`。标准控件的焦点环由 `components/base/KeyboardFocusRing` 统一画在窗口 overlay 上（离控件 2dp、圆角跟控件走、触摸模式不显示），Activity、BottomSheet、提示框和长按菜单的窗口都已安装，新加别的窗口类型时调用 `KeyboardFocusRing.install`；自绘虚拟节点的控件实现 `DrawsOwnFocusRing`，自己画节点上的焦点环。
- 不只靠颜色表达含义：类别同时有图标形状和文字；作息图用横条与竖线区分睡眠和喂奶；选中有对勾或加粗；体温预警图文并呈。

## 页面规则

### 首次启动

- 没有宝宝时根页面是欢迎页，有了宝宝但通知没开时根页面是「打开通知」，都由 `OnboardingFlow` 按宝宝列表决定（删掉最后一个宝宝也回到欢迎页）；页面自己不跳转，根页面换掉时截图淡出。冷启动在宝宝列表读出来前先不画第一帧（最多 1.5 秒），不会闪一下首页。
- ① 欢迎：居中的品牌图标、App 名、一句说明和三条离线承诺（中性灰线条图标 + 正文），底部主按钮「创建宝宝」和文字按钮「已有备份？从文件恢复」。恢复复用备份页的导入流程，新手机上直接按合并导入，只用一个提示框确认各类条数；导入成功跳过第 ② 步。
- ② 添加宝宝：资料页的首次启动版本，大标题下写「第 2 步，共 3 步」，出生档案收成一行「补充出生档案（可选）」，点开才展开；名字必填，其余可空，顶栏「完成」。
- ③ 打开通知：步骤、圆底铃铛、标题和一段说明（锁屏计时与预测提醒），底部「允许通知」和「暂不开启」。Android 13 起弹系统权限框，更早的系统通知被关时按钮改成去系统通知设置，回来时已打开才离开；在这里允许通知同时打开记录提醒。
- 内容列限宽 `onboarding_content_max_width`，宽窗口居中，按钮不拉满整屏；欢迎页和通知页没有顶栏，系统返回直接退出。

### 首页

- 一屏三组：状态卡、最近记录、「今天的记录」入口；只在有第二条没结束的计时（含 6 种活动 / 护理）时，在状态卡下出现紧凑的计时横条，点按直达对应计时页。不加浮动快速记录条，同一入口不出现两次。
- 顶部用 `BaseToolbar.showIdentityTitle(name, age, actionLabel)`：头像、名字和月龄，点按打开抽屉；不用大标题，右上不放图标。抽屉常驻（≥840dp）时传 `showAvatar = false`、不可点；顶栏和内容列同宽居中（`dashboard_content_max_width`），名字和卡片左边对齐。
- 状态卡上部：左上状态（「醒着 · 16:12 醒来」「睡着 · 21:40 入睡」「喂奶中 · 左侧」「喂奶 · 已暂停」「睡眠 · 待保存」「喂奶 · 待核对」），右上固定「今日已睡」；中央大号等宽时长；下方全宽主按钮（开始睡觉 / 醒了 / 结束 / 去保存 / 去核对）。点上部主体进对应记录页。暂停、待保存、待核对必须有文字说明，不能只靠数字停住。
- 大号时长：进行中用原生 `Chronometer` 走秒，基准是扣除暂停后的虚拟起点；暂停、待保存、待核对停在已计时长；醒着和「距上次喂奶」按分钟刷新，数字大、单位用 Body2 小一号，满一天改按天。一条记录都没有时这里换成「记第一次喂奶」按钮。
- 主按钮在提交中只执行一次，半夜连点不会产生重复记录。「结束 / 醒了」直接保存并给胶囊提示（「已保存 母乳 12分08秒」）；喂奶超过 2 小时、需要核对或时间不合法时不静默保存，改为打开记录页。
- 预测带在状态卡底部：0.5dp 细线下用 `AdaptiveRowLayout` 分两列（大字号或窄屏时上下排），每列是类别色 6dp 圆点 + 名称、等宽区间、倒计时；只剩一项时用 `InlineOrStackLayout` 排成单行。某类有没结束的计时时隐藏这一类；进入窗口写「现在」，过了窗口写「已过预计时间」，窗口结束 3 小时后不再显示（区间只写时分，隔天的旧窗口会被误读成今天），不把旧区间顺延成新预测；按月龄估算或规律还不稳定时用一句说明代替倒计时；还没有任何预测时显示一行灰字引导。点预测带弹出依据面板：依据、规律稳定程度和「不是医疗建议」。
- 「最近」三行：喂奶、尿布是等高双行（「喂奶 · 13分钟前」/「今日 6次 · 1小时11分」，当天有瓶喂时显示带单位的奶量「680 ml」）加 48dp「+」，「其他记录」行尾是箭头。喂奶「+」按 `FeedingQuickStartPolicy` 跟随上次的喂养方式：母乳或混合弹左 / 右选择后直接开始计时；配方奶打开配方奶面板（预填上次奶量，点「保存」即记下，首页出现「已记录 配方奶 120 ml · 撤销」）；辅食、其他打开喂奶页对应方式的表单；正在计时就回到计时页。
- 尿布行和它的「+」都打开一键尿布面板 `DiaperQuickSheet`：标题右侧「现在 ›」改时间（日期 chip + 时分滚轮，不晚于现在）；小便、大便、混合、干净四个大按钮排成 2 × 2（44dp 类别图标 + 名称 + 「上次 2小时前」，从没记过的不写），同一行等高；点一下即保存并收起，首页出现「已记录 小便 · 撤销」；长按（读屏动作「补充详情」）打开尿布小表单补充颜色、性状和量，选过的时间带过去。面板底部一行灰字说明这两种用法。选好的时间和时间滚轮是否开着随旋转、分屏恢复。
- 首页没有打开抽屉时不拦截系统返回，让系统预览真实的返回目的地。

### 抽屉

- 只从首页顶栏的宝宝头像打开；二级页面锁住抽屉（`LOCK_MODE_LOCKED_CLOSED`），屏幕左缘只留给系统返回手势。
- 三组分组列表：宝宝（切换、行尾铅笔编辑、添加宝宝）、记录（今天、统计、成长）、管理（数据备份、设置），底部一行「数据只保存在这台手机上」。当前宝宝行尾打勾；其他宝宝有计时在进行时显示灰色「计时中」标签，切换前就能看到。当前页面的入口用 `ListRowView.isCurrent`。
- 点宝宝先关抽屉再切换数据，主题色变化时等抽屉关上后截图淡出重建；切到同一个宝宝只关抽屉。
- 抽屉打开时系统返回先关抽屉；API 34+ 由 `DrawerPredictiveBack` 让抽屉跟手位移，取消回弹。
- 窗口宽度 ≥840dp（`layout-w840dp/activity_main.xml`，没有 DrawerLayout，`MainActivity.permanentDrawer`）抽屉常驻左侧 280dp，内容一样，入口行不画箭头：
  - 选中项按栈里第一层的顶层视图算（从统计打开的记录页仍选中「统计」），不在顶层视图下时选中「今天」。
  - 点入口用 `MainViewModel.openSection` 替换当前视图，栈里只留「今天」和它；顶层视图用 `showBackUnlessTopLevel` 不显示返回键，从页面里再打开的二级页照常有返回键。系统返回从顶层视图回到「今天」，在「今天」退出。
  - 当前页面有没保存的修改（`BackPressHandler.interceptsSystemBack()`）时，点入口或换宝宝先交给页面确认「放弃这次修改？」，这一下不切换。换宝宝回到「今天」。
  - 首次启动的页面（欢迎、添加宝宝、开启通知）不显示侧栏；页面容器起始一侧贴着侧栏，不再加系统栏 inset（`applyHorizontalSystemBarPadding(includeStart = false)`）。

### 记录与计时

- 计时规则与数据模型见 `docs/timer-rules-and-data-model-proposal-2026-09-20.md`，本节只写界面表现。
- 点计时控件后等持久状态写入成功，再切换运行 / 暂停的显示。运行时显示有效累计时长；暂停和结束不再增长；结束后显示待保存，没有普通的继续入口。保存或恢复期间禁用重复命令。
- 保存期间冻结该会话的输入与计时，导航照常；重建或重新进入时先核验提交结果：已提交只清理原会话，未提交恢复完整输入并允许继续，恢复种子不覆盖用户已编辑的草稿。
- 计时页底部两个按钮：次按钮（Tinted）按文字宽度，主按钮（Filled）占满剩下的宽度，四个字加图标也不折行。
- 喂奶页 `FeedingRecordFragment`：未开始时一排 5 个方式 chip（记住上次的方式）；计时中收成「母乳 ›」，只在母乳和混合之间切换，计时不中断；编辑历史时同样是「方式 ›」，只在同类里切换（计时类：母乳、混合；瞬时类：配方奶、辅食、其他）。
  - 母乳、混合：`TimerSectionView` + 底部按钮。未开始时点左侧或右侧直接开始，底部没有按钮；进行中「暂停 / 结束并保存」，暂停「继续 / 结束并保存」，待保存「调整时间 / 保存」。按钮图标紧贴文字（`iconGravity="textStart"`）。混合在侧别下面多一行 `AmountStepperRowView`。计时中离开页面不提示：页面上的奶量和（待保存时的）备注在 `onStop` 写进计时草稿（`PersistentTimerEditor.updateFeedingInputs`），回来时按会话回填一次，通知上「结束」也能带上。
  - 环下「补记」文字按钮展开开始时间和左、右两侧分钟数（默认收起）；开始时间没选过时按「现在 − 两侧之和」显示、跟着分钟变；两侧都为空提示「填一下左侧或右侧喂了几分钟」，算出的结束晚于现在时把错误标在开始时间行。
  - 配方奶、辅食、其他只记时间：配方奶用 `FormulaFormView`（隐藏表单自己的保存键，用页面底部的「保存」），辅食用 `SolidFoodFormView` + 时间、备注两行，其他是名称 + 时间、备注两行。旧版留下的这三种方式的计时只显示单环，照常结束保存。
  - 编辑历史：不显示计时环，换成起止时间、左右分钟和「共 15分00秒」；计时记下的分段（`SEGMENTED`）两侧分钟只读、跟着起止时间预览。母乳和混合都校验两侧之和不超过总时长，错误标在对应行下。
  - 「删除记录」（编辑时）和「放弃计时」（计时中）放在内容最下方的红字按钮，不放工具栏，避开右边缘返回手势；删除不确认、可撤销，放弃计时要确认。
  - 「结束并保存」时喂奶超过 2 小时不入库：先停成待保存，环下显示「时间对吗？」，家长调整或直接点「保存」才入库。带待核对标记时点「继续」「结束并保存」「保存」或侧别都先打开核对面板。
  - 页面里的输入行连好「下一项」（左侧 → 右侧），行内输入框的 id 是运行时生成的，系统按位置找下一项时会跳过半截露出的行。
- 睡眠页 `SleepRecordFragment`：同一个 `TimerSectionView`（不显示侧别，不设时长上限），圆环状态词换成「睡着」「醒着」。
  - 按钮：未开始「开始睡觉」；睡着「夜间醒了 / 醒了并保存」；夜醒（暂停）「再次入睡 / 醒了并保存」；待保存「调整时间 / 保存」。「醒了并保存」不确认，胶囊提示里可「继续计时」。
  - 有夜醒时在环下（编辑时在「共 X」下）显示一行轻摘要「已扣清醒 1次 · 共 15分 ⌄」，点开是只读的分段明细（睡着、醒着交替，进行中的一段写到「现在」）。不到 1 分钟的间隔写秒，不写「0分」。
  - 环下「补记」展开入睡、醒来两行：入睡必选（「请选择」），醒来默认「现在」并取整到分钟；展开后主按钮是「保存」，「开始睡觉」退到次按钮。
  - 备注收在「补充信息 ⌄」里，默认收起，已有备注时自动展开；计时中写的备注在 `onStop` 写进计时草稿（`PersistentTimerEditor.updateSleepNote`）。
  - 编辑历史：不显示计时环，入睡、醒来两行 +「共 X」；计时记下的分段按新的起止时间预览（`CompletedTimerDurationPreview.adjust`），滚轮限制在第一段结束之前、最后一段开始之后。删除和放弃计时同喂奶页，放在最下方红字。
- 活动 / 护理计时页 `EventRecordFragment`（户外、趴卧练习、游泳、玩耍、洗澡、抚触，即 `EventType.hasDuration`）：结构同睡眠页，标题是活动名，单环用这种活动的类别色（护理蓝 / 活动紫），不显示左右侧，不设时长上限。每种活动各占一个计时槽位，可以几种同时计时；6 种共用一个 ViewModel，页面只认自己那一种的快照。
  - 按钮：未开始「开始计时」；计时中「暂停 / 结束并保存」；暂停「继续 / 结束并保存」；待保存「调整时间 / 保存」。「结束并保存」不确认，胶囊「已保存 洗澡 12分 · 继续计时」。
  - 环下「补记」展开开始、结束两行：开始必选，结束默认「现在」并取整到分钟；展开后主按钮是「保存」，「开始计时」退到次按钮。备注收在「补充信息 ⌄」里，计时中写的在 `onStop` 写进计时草稿（`PersistentTimerEditor.updateEventNote`）。
  - 编辑历史：开始、结束两行 +「共 X」（不到 1 分钟写秒）；计时记下的暂停分段按新的起止时间预览。旧记录没记结束时间时结束行显示「请选择」，保存前要选。删除和放弃计时同睡眠页，放在最下方红字。
- 计时通知（`outside/TimerNotifications` 按 Room 投影，一条计时一条常驻通知，不另存状态）：标题「喂奶计时」「睡眠计时」「洗澡计时」，默认不带名字；设置打开后是「Momo · 喂奶计时」，锁屏隐藏敏感内容时的公开版本始终不带。运行中交给系统走秒（虚拟起点扣除暂停），正文「左侧 · 开始于 02:59」；暂停「已暂停 · 08:20」（睡眠写「醒着」），待保存「待保存 · 12:05」。
  - 按钮与计时页一致：分侧的母乳「暂停 / 换侧 / 结束」，活动「暂停 / 结束」，暂停时「继续 / 结束」；睡眠「夜间醒了 / 醒了」，夜醒「再次入睡 / 醒了」。只写库的按钮走广播 → WorkManager，规则和首页状态卡共用 `QuickTimerCommands`，不打开 App。
  - 不在后台静默保存：带待核对标记只给「去核对」；喂奶超过 2 小时点「结束」停成待保存，正文「已计时 4小时4分，时间对吗？」+「去核对」；手机重启后运行中的计时按墙钟接着走秒，正文「手机重启过，结束后需要核对时间」，只给「结束 / 醒了」，点了进待核对。
  - 用户划掉后不自动重发，首页状态卡下出现「在通知栏显示」；两个宝宝同时计时、名字没打开时胶囊提示一次，动作「去设置」。开机、App 更新、改时间或时区后按 Room 补发；「锁屏实时计时」关掉时全部撤掉。
  - Live Updates：Android 16 QPR2（API 36.1）起请求推广（`setRequestPromotedOngoing(true)`，权限 `POST_PROMOTED_NOTIFICATIONS`），计时显示在锁屏和状态栏 chip。运行中交给系统走秒、不设 `setShortCriticalText`；暂停、待保存、待核对时关掉走秒，chip 写状态词「已暂停 / 醒着 / 待保存 / 待核对」。系统更低、用户或厂商不允许推广时就是普通常驻通知。为保持推广资格，不用自定义 RemoteViews、不着色、不用假进度的 ProgressStyle。
- 「其他记录」分组面板 `OtherRecordsSheet`（首页「其他记录」行）：分组型底部面板（`groupedSurface = true`），默认半展 58%、上拉全高。最上面「常用」4 项，下面健康 5、成长 3、里程碑 8、护理 6、活动 4、其他 4 共 6 组；每组是组标题 + 卡片底的 4 列网格（44dp 浅底圆形类别图标 + 名称），不满一行用空位补齐。常用 4 项冷启动是体温、体重、洗澡、趴卧练习，有记录后按近 30 天次数排（`OtherRecordsCatalog`），次数相同按默认顺序；只在打开时排一次，旋转后用同一份顺序。里程碑记过的在名称下写第一次达成的日期。点一项先收起面板：6 种计时活动 / 护理进计时页，其余打开小表单。
- 小表单 `EventFormSheet`（「其他记录」的瞬时与数值类、尿布的补充详情、时间轴编辑瞬时事件共用）：标题 + 右侧「现在 ›」（里程碑是日期，默认今天）；字段放在填充色分组里，次要字段收进「补充信息 ⌄」，最后是备注；底部「保存」，编辑时多一个红字「删除记录」（不确认，可撤销）。
  - 数值和必填项打开即聚焦键盘（体温、体重类是数字键盘），可见输入框按顺序串成「下一项」，最后一个「完成」；必填项的占位写「必填」，没填就保存时错误写在行下并把焦点移过去。
  - 体温：体温值 + 测量部位（选项面板，沿用上次的部位）；只在不正常时于分组下显示状态词和图标（`EventTemperatureStatusResolver`），高烧危险色，偏低和低烧提醒色。体重、身高、头围：数值后跟设置里的单位，分组下灰字「上次 6.6 kg · 12月10日」（只在新增时），保存后不弹百分位。
  - 用药：药名、剂量、单位（选项面板）；疫苗：名称、剂次在上，接种部位、机构、批号收进「补充信息」；症状：一个症状描述框；就医：只有一个文字框，标签是「医嘱」，存进通用备注；里程碑：描述和备注都收进「补充信息」，「自定义」先填名称；尿布：类型 chip 可改，大便显示性状和颜色，小便显示量，混合两者都有，再点已选的 chip 取消。
  - 修改时没动过的扩展数据原样保留（旧版本或导入带来的字段不丢），没改的体重按原值原单位保存。表单内容、时间、折叠区和打开中的选择面板随旋转、分屏恢复（宿主的 DialogRestorer + `state()`）。
  - 胶囊提示带上细节：「已记录 体温 38.2℃」「已记录 体重 7.1 kg」「已记录 用药 布洛芬」。
- 记录的「已修改 … · 撤销」按改后的内容称呼（「已修改 睡眠 1小时1分」），撤销写回改前的快照。
- 开始按钮不能把非法的时间输入自动替换成现在；未完成的原始时间输入在重建后保留。
- 跨日喂养和睡眠在每个实际覆盖日都能从时间轴回看，日历同步标记；午夜结束不标记次日，次数仍归开始日。跨日时间标明原始开始日期，跨年带年份；点开始终编辑同一条原记录，不能把分日统计片段写回原始起止时间。
- 深夜护眼调光只作用于计时页（`components/base/NightDimming`，页面继承 `TimerPageFragment`）：进入页面时判断一次，从别的页面返回或从别的 App 切回来时再判断；停在页面上（含熄屏再亮屏、转屏）跨过时段边界不切换。生效时整页叠 6% 暖色滤镜，主按钮换暖琥珀，底部两个按钮放大到 64dp；手动亮度时窗口亮度降到当前的 60%，自动亮度开着时不覆盖（覆盖可能反而更亮）。浅色模式下这一页用夜间配置生成布局，从这一页打开的 `BabyCareSheet`、`BabyCareAlertDialog` 也跟着用深色；页面里自己创建的控件和图标用 View 的 Context，不用 `requireContext()`。不建第三套主题，不重建 Activity。
- 配方奶只记时间、不计时（`feedingEnd` 为 0，按发生时刻统计），表单是 `home/record/formula/FormulaFormView`，首页「+」的 `FormulaQuickSheet` 和喂奶页共用，不做两套：居中步进（ml 每步 10、oz 每步 0.5，从上次奶量开始，oz 下对齐到 0.5，最少一步）+ 4 个等宽常用量 chip（近 30 天出现最多的 4 个，不足用 60 / 90 / 120 / 150 ml 或 2 / 3 / 4 / 5 oz 补齐，从小到大，当前奶量等于哪个就选中哪个）+ 快捷时间 chip「现在 / 5 / 15 / 30分钟前」+「时间」「备注」两行 + 保存。规则在 `FormulaAmountPolicy`。`setSurface(PAGE)` 用白卡片衬在页面上，`setSurface(SHEET)` 用在白色面板里：奶量块不加底，两行用填充色分组。精确时间的滚轮由宿主弹出（宿主有 DialogRestorer），选好后 `setExactTime`，快捷 chip 全部取消；表单状态用 `saveState` / `restoreState` 随重建恢复。

### 统计

- 大标题「统计」，副标题写范围（日「12月18日周五 · 4个月8天」、周「12月14日 – 12月20日」、月「2026年12月」、年「2026年」）；没填生日时日视图副标题下给「添加生日，查看宝宝月龄」文字按钮。分段控件「日 / 周 / 月 / 年」。顶栏右侧按视图分工：日视图不是今天时显示文字按钮「今天」，周 / 月 / 年视图显示日历图标，选哪天就看包含它的那一周、月、年，不能选今天以后。
- 日视图：可展开成月历的周历（`statistics/widget/BabyCalendarView`）→ 当天一句摘要 → 单行 24 小时作息图 → 当天记录。日历的浏览位置和选中日期分开保存，翻页不改变选中日，重建后恢复；月历首尾补齐的邻月日期同样可点并加载记录标记。
- 自绘日历读 `TextAppearance.BabyCare.*` 的字号。选中日期用选中底 + 强调字，今天兼选中日时用下划线区分；记录点是弱提示，选中或今天不叠记录点。每个日期有独立读屏节点（完整日期、今天、有记录、选中），支持键盘选择；星期缩写放不下时用当前语言的窄格式。
- 周视图：3 个 KPI（日均睡眠、日均喂奶、平均夜醒）→ 7 行作息图 → 趋势柱状图 → 构成 → 健康 → 观察。作息图右上角的浅色小按钮选横轴起点「0 / 6 / 20 点起」（存 MMKV，只影响画法）：选 20 点时每一行从前一天 20:00 画到当天 20:00，整段夜觉在同一行；日历标记、每日次数、跨日分摊和首页「今日统计」仍按 0–24 点的自然日。点作息行进入那一天的日视图。
- 月视图不画 30 行作息图：KPI → 按日的柱状图 → 构成 → 健康 → 观察。年视图只有 KPI 和 12 根按月的柱子。
- KPI 三列等宽，数字用 `Display2`、单位用 `Label` 小号灰字，平均时长用小时保留一位小数（「13.3小时」），平均次数保留一位、整数不带「.0」；读屏整格读「日均睡眠 13.3小时」。没有数据的 KPI 写「--」，整个周期没有记录时只留 KPI 和「这段时间还没有记录」。
- 柱状图上方的分段控件切换喂养、睡眠、尿布，柱子用对应类别色；点柱子出气泡「12月17日，11次 · 390 ml」。
- 构成：喂养方式、尿布两组，每组一条堆叠条加图例行（名称、次数、占比），不只靠颜色。健康卡两行：总次数加不为 0 的分项（「健康 1次 · 体温 1」），有接种时第二行写最近接种日期。观察卡写本周期最长连续睡眠和入睡时刻，再和上一周期的最长一段比（「比上周少 22分」）。
- 记录行统一用 `item_timeline_row`：类别图标 + 标题（类型和关键数值，完整显示、不省略）+ 时间与详情；跨日记录标明原始开始日期，跨年带年份。点行编辑原记录；长按出 `BabyCareActionMenu`「编辑 / 删除」，删除后胶囊提示可撤销。
- 换日期、换视图时保留旧内容，标题旁转小圈，不整页转圈；只有首个快照没到时才显示页面级加载。恢复前台和系统时间、时区变化时按新日期重查；记录提交后经 `BabyRecordChangeBus` 刷新当前视图。
- 页面内容宽度（去掉左右页边距）≥720dp 时左右两栏（`components/widget/TwoPaneLayout`，日视图起始栏 42%，周 / 月 / 年 54%），内容列从 520dp 放宽到 1040dp：日视图左边月历和作息条、右边当天时间线；周 / 月 / 年左边 KPI、作息图和柱状图，右边构成、健康和观察；一栏没有内容（年视图）时另一栏占满，不留空栏。按页面自己的宽度判断而不是窗口宽度（常驻侧栏占掉 280dp）；门槛是让起始栏放得下 7 个不窄于 40dp 的日期格，比方案写的 600dp 高。
- 成长与 WHO 百分位不在统计页，统一走抽屉「成长」。

### 成长

- 入口在抽屉「成长」（`NavTarget.Growth`），大标题「成长」，副标题写月龄；分段控件「体重 / 身高 / 头围」，选中的指标随重建恢复；右上「+」按当前指标打开测量小表单。
- 曲线卡：横轴月龄、纵轴测量值（设置里的单位），背景是 WHO 百分位带：外带 P3–P97 填充色，内带 P15–P85 分隔线色，P50 中性灰实线；测量折线和点用成长类别色。月表节点之间用单调三次插值平滑，不出现折角。横轴窗口按当前月龄和最后一次测量取 0–6、12、24、60 月中第一个装得下的，5 岁以后按整年；图下是三项图例。点测量点出气泡「11月9日 · 6.3 kg · 约 P73」。
- 缺性别或生日时，大标题下给文字按钮「填写生日（性别），查看 WHO 百分位」，图上只画测量折线、横轴按日期，不留空白；点它进入宝宝资料编辑，保存后回到成长页并立即画出百分位带。5 岁以后的测量不再算百分位，卡片下写一行说明。
- 下面是「测量记录」分组列表，新的在上：左侧日期和当时月龄，右侧数值和「+0.2 kg · 约 P75」（较上次的变化 + 百分位，第一条只写百分位）。点行编辑，长按 `BabyCareActionMenu` 编辑或删除，删除可撤销；没有记录时写「还没有测量记录」。页底一行灰字说明百分位参考 WHO 儿童生长标准，只用来看趋势，不是医疗建议。
- 测量的新增、编辑、删除都走首页「其他记录」同一套小表单和撤销（`OtherRecordsController`），保存后经 `BabyRecordChangeBus` 刷新；跨过 0 点回到页面时重算月龄和百分位。

### 设置、资料与备份

- 设置是大标题页，五组：外观（主题色、深色模式、语言、深夜护眼调光开关与调光时段，组下说明调光只作用于计时页）、锁屏与通知（锁屏实时计时、通知和小组件显示名字、记录提醒）、记录（单位）、数据（备份与恢复，副标题写上次导出时间）、关于（隐私政策、开源许可、版本）。全 App 只有这里一个提醒开关。
- 主题色和深色模式用点选即生效的选项面板（`instantSelect`）；值真的变化才重建，重建前截图、新界面盖上截图再淡出（`ThemeSwitchTransition`），页面栈随 SavedStateHandle 恢复，回来仍停在设置页。深色设置在 `App.onCreate` 生效（`DarkModeSetting`）：Android 12 起交给 `UiModeManager.setApplicationNightMode`，启动画面也按它上色；更低版本用 `AppCompatDelegate.setDefaultNightMode`。
- 单位和调光时段这类「改了就生效」的设置用无「确定」的面板：单位面板三行分段控件；调光时段面板是「开始」「结束」两行（点开只选时间）加 3 个预设 chip（20:00–07:00、21:00–06:00、全天），起止相同就是全天。
- 「通知和小组件显示名字」默认关：关着时 App 外只写「喂奶计时」这类标题；锁屏实时计时默认开。
- 设置、资料、备份的行完整显示标题、说明和当前值，不按固定行数省略；窄窗或大字号时尾部值与开关换到下一行，空值不占行。
- 宝宝资料是大标题页（新建叫「添加宝宝」，编辑叫「宝宝资料」）：72dp 头像随名字和性别实时变化，下面两组——基本信息（名字、生日、性别分段「男孩 / 女孩 / 暂不填写」，分段控件在标签下占满一行）、出生档案（出生体重、出生身高跟随单位设置，血型选项面板）。编辑时最下方红字「删除 某某」，单宝宝也显示，确认框写明「会删除某某的全部记录，无法恢复」。保存成功直接关页，不弹提示；失败用胶囊提示。
- 宝宝资料的标签和值按可用宽度同行或上下排，不省略；生日保留完整日期和时分。生日草稿保存选择时的时间戳，格式化文本只用于显示，系统时区变化后重新渲染当前值与初始基线，不从显示文本反解析时间。
- 数据备份是大标题页，三组：① 「导出到文件」（副标题写上次导出时间或「还没有导出过」）和「从文件导入」，组下说明备份包含什么；② 合并导入的「重复记录判定」（选项面板），组下说明判定规则；③ 导入报告，每行写导入时间，点开是详情并可导出，长按或读屏动作删除，组标题右侧「清空」。导入先选方式（合并在首位并默认选中），再用提示框确认条数；覆盖用红字「覆盖」并写明清空后无法恢复。在系统文件选择器里取消不提示；导出成功、报告删除和清空用胶囊提示；导入记录完成后的收据关掉才归档成报告。
- 提示框和报告类弹窗按窗口限高，标题与正文在可滚动区域里，按钮始终留在窗口内。多字段详情（标签、数值、长备注）用起始边对齐。
- 备份导入 / 导出失败用可关闭的完整说明提示框，写明失败原因以及数据是否改变；离开页面或重建只撤下窗口，回来后继续显示，用户关掉才消费这条失败状态。身份匹配有歧义时拒绝合并并保留记录，不能暗中改成覆盖。
- 隐私政策是设置「关于」组的第一行，用 `BabyCareTextSheet` 离线显示全文；正文与网页来自同一份多语言 Excel，维护流程见 `docs/privacy/README.md`。开源许可的致谢句随语言，许可原文（`common/src/main/assets/licenses/`）保持英文原样，是「文案只从 Excel 生成」的唯一例外。

### App 外入口

计时通知见「记录与计时」。小组件、快捷方式、磁贴和提醒按钮共用下面的规则。

- 都从 Room 投影，不另存状态；都作用于当前宝宝，在 App 里切换宝宝、改「通知和小组件显示名字」或换语言后一起刷新。名字默认不显示，打开开关后小组件第一行和磁贴副标题前加「Momo ·」；快捷方式是固定文字，不带名字。
- 按钮分两类。只写库的（小组件「睡觉 / 醒了」、磁贴在计时中点按、睡眠提醒「开始睡觉」、「30分钟后再提醒」）走广播 → WorkManager 加急任务，不打开 App；接收器只做「处理中」的局部更新和提交任务。要在 App 里选的（「开始喂奶」选侧别、「记尿布」选类型、待保存和待核对）用 `PendingIntent.getActivity` 直接打开页面或面板，不受 Android 12 的通知跳板限制。
- 打开 App 的入口统一用 `outside/OutsideEntry` 打包（`QuickEntry` + 宝宝 id 和 stableId），由 singleTop 的 `MainActivity` 交给 `MainViewModel.openQuickEntry`：
  - 换了宝宝时先回首页再切换（同点提醒通知）；同一个宝宝时不动页面栈，面板盖在当前页面上，正在编辑的内容不丢。喂奶页或睡眠页已经在最上面时不再入栈第二个，也不在它下面开始计时。
  - 「开始喂奶」和首页「+」共用 `FeedingQuickStartPolicy`，只是母乳、混合打开喂奶页选左右侧（App 外不猜侧别）；配方奶弹奶量面板，辅食、其他打开喂奶页并选好方式；计时中直接打开喂奶页。
  - 「开始睡觉」在首页可见时就地开始；首页被别的页面盖着时开始后打开睡眠页；已经在睡时只打开睡眠页。
- 桌面小组件（`outside/OutsideWidgets`，RemoteViews）：
  - 小号 2×2：第一行「距上次喂奶」，大号数字写出单位「2小时15分」，下面「14:41 · 母乳 18分」（不到 1 分钟写秒）。有计时时第一行改成「睡眠中」「喂奶中」，数字交给系统走秒（`Chronometer` 基准是 `elapsedRealtime − 已计时长`），下面「02:44 入睡」；暂停、待保存、待核对显示静止的「08:20」（和走秒同一格式）和状态词。点按打开对应页面。
  - 中号 4×2：三栏「喂奶 / 醒着 / 换尿布」的距上次时长（睡着时中间一栏写「睡着」并走秒），下面三个带类别图标的按钮「喂奶」「睡觉」「尿布」。「睡觉」在睡着时变「醒了」，按下先显示「处理中」，写库后刷新；待保存、待核对时改为打开睡眠页。「喂奶」「尿布」打开 App。
  - 两种尺寸是两个小组件，各自限定最小尺寸（中号不能缩到 4 格宽以下），不在同一个小组件里按尺寸换布局。没有宝宝时只显示一行引导，点按打开 App。
  - 容器用 `@color` 资源跟随系统深浅色，不跟 App 内深色设置和深夜护眼调光；Android 12 起圆角用系统的 `system_app_widget_background_radius`，预览用示意数据（`widget_*_preview`）。文字用 `TextAppearance.BabyCare.Widget.*`，数字在所在字号层级的上下限之间自动缩小，三栏用同一字号。
  - 刷新：App 进程在时跟着 Room 和 `BabyRecordChangeBus` 刷新（300ms 合并成一次，`outside/OutsideSurfaces`）；进程不在时由写库的后台任务调用 `renderNow`。有小组件时每 15 分钟周期刷新一次兜底，所以「距上次」最多滞后 15 分钟；`updatePeriodMillis` 30 分钟。
- 快捷方式（`outside/QuickShortcuts`）：动态快捷方式「开始喂奶」「开始睡觉」「记尿布」，绑定 `MainActivity`，标题跟应用语言，每次回到前台更新。不用静态快捷方式（系统启动它时会销毁正在用的页面）；目标是透明跳板 `ShortcutTrampolineActivity`（独立 taskAffinity + `CLEAR_TASK`，不进最近任务），转给 `MainActivity` 后立即结束。图标是浅灰圆底加品牌色图形，做成自适应图标两层。
- 快速设置磁贴「喂奶计时」（`outside/FeedingTileService`）：
  - 副标题没在计时时写「上次 02:47」，计时中「开始于 02:59」并呈激活态，暂停、待保存、待核对写状态词；面板开着时每分钟和数据变化时刷新，不走秒。
  - 点按：计时中（含暂停）后台结束，先显示「处理中」，超过 2 小时等情况停成待核对、不静默保存；待保存、待核对打开喂奶页；没在计时按「开始喂奶」的规则打开 App。锁屏下打开 App 先 `unlockAndRun`，Android 14 起用 PendingIntent 版 `startActivityAndCollapse`。
  - 第一次保存喂奶计时后提示添加一次（Android 13+，`requestAddTileService`），不在开始计时时弹。
- 提醒通知（`reminder/ReminderNotifier`）：喂奶提醒带「开始喂奶」（打开 App 并收起这条提醒）和「30分钟后再提醒」；睡眠提醒带「开始睡觉」（后台开始计时）和「30分钟后再提醒」。稍后提醒由 `reminder/ReminderActions` 的 `ReminderSnoozeWorker` 30 分钟后重发，重发前再确认提醒开着、能发通知、宝宝还在、没有进行中的计时、这期间没有新记录。
- 启动画面（Android 12+，`values-v31/themes.xml`）：页面底色 `neutral_page`（浅色 #F2F2F7、深色 #000000，同一个资源分日夜，不另建 `values-night-v31`）+ 启动图标前景 + 品牌底色；深浅跟 App 内深色设置（`UiModeManager.setApplicationNightMode`）。Android 11 及以下沿用窗口底色。

## 本地化与数据显示

文案来源与 Excel 生成流程见 `AGENTS.md`「硬约束」。界面相关的补充：

- ViewModel、通知等非页面代码用 `LanguageManager.localizedContext` 或 `getAppString` 按当前语言取文案，不缓存旧语言的 Context；页面因语言重建时，已经格式化好的统计状态也要刷新。
- 数字、时长与时间的格式统一走字符串资源占位符（规则见 `DESIGN.md`「Voice & Content Strategy」），不在 Kotlin 里拼「h」「m」。
- 钟点跟随系统 12 / 24 小时制：页面用 `RecordTimeText.clock` / `dayTime`，纯 Kotlin 的映射器由调用方传入按 `DateFormat.is24HourFormat` 取得的格式（如统计时间线），不写死「HH:mm」；英文 12 小时制更宽，时间列按当前格式最宽的时刻定宽。
- 展示时的舍入不改变存储精度：没编辑过的数值保留原始值，输入草稿和输入时的单位一起保存，用药单位存稳定代码，不存翻译后的文字。

## 窗口与系统栏

- 页面 edge-to-edge，系统栏、挖孔和键盘由各 View 自己避让（`components/base/SystemBarInsets.kt`）：`BaseToolbar` 自动让出状态栏；贴到屏幕底部的滚动容器、列表与 `PageStateView` 调 `applyNavigationBarPadding()` 并设 `clipToPadding="false"`；贴底的保存键调 `applyNavigationBarOrImeMargin()`。
- 按当前窗口宽度适配，不按「手机 / 平板」分支：中大窗口用居中的最大宽度内容列，网格按实际可用宽度重算列数，不截断标签；分屏变化时重新排版，不做等比缩放。
- 横排、带 `layout_weight` 的容器设 `android:baselineAligned="false"`：默认的基线对齐会先用宽 0 的 UNSPECIFIED 把子 View 量一遍，限宽列（ConstraintLayout `0dp` + `layout_constraintWidth_max`）被量成 0 宽，部分缓存路径下文字就停在那次排版（标题只剩一个字）。自绘控件按 `onSizeChanged` 的实际宽度排版，不在 `onMeasure` 里记住试测宽度。

## 提交前自检

- 看过受影响页面的真实整屏截图，主次、分组、颜色、对齐和留白合理；没看过的页面和状态标为「未验证」。
- 浅色、深色和 4 种主题色都核对过（至少覆盖改动涉及的组合）；通用组件改动已在 Debug 组件展示页核对。
- 没有在页面 XML 写 `#RRGGBB`、`android:textSize`、裸 dp 或用户可见的硬编码文本；新颜色同时有 `values` 与 `values-night`。
- 没有在 `app` 新增通用的 color、style、theme 或图标；没有给普通 View 加阴影或描边。
- 选中态只有「选中底 + 强调字」一种；类别色只出现在类别图标和图表里。
- 新增可点击元素满足 48dp 触控区、有读屏描述；自绘视图有虚拟节点。
- 业务逻辑没有进 Adapter，数据访问没有进 Fragment。
