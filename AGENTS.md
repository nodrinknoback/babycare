# BabyCare 仓库指南

本文件是人类开发者与 AI Agent（Claude Code、Codex 等）在本仓库协作的约定。

- 解释、文档和代码注释使用简体中文；类名、方法名、变量名使用英文。
- 新增或大幅修改的关键类、核心方法、复杂分支和跨模块入口写简短注释，只写代码读不出来的信息：职责、约束或原因。
- 任务要求与本文件冲突时，先说明冲突并给出合规的替代方案，再动手。
- **UI 重构期间（`ui-refactor` 分支）以 `docs/product-audit-2026-12-15/index.html` 为准**：它和本文件、`DESIGN.md`、`docs/ui-guidelines.md` 不一致时按方案做。P5 验收后删掉本条。

## 项目速览

BabyCare 是面向父母的离线婴儿生活记录 Android App：记录喂养、睡眠、尿布、健康与成长，并基于记录做规律统计、活动预测和提醒。产品理念与体验优先级见 `DESIGN.md`「Overview」，交互和 UI 决策都先服务它。

技术形态：单 Activity（`MainActivity`）+ Fragment，XML + ViewBinding，MVVM + `StateFlow`。代码中没有 Compose、DataBinding、Jetpack Navigation 或 DI 框架；`app` 的 Compose 依赖和各模块的 `dataBinding = true` 是模板遗留，新页面沿用 XML + ViewBinding。

| 模块 | 放什么 | 只能依赖 |
|---|---|---|
| `app`（`com.zero.babycare`） | 页面、ViewModel、业务流程、页面专属布局与图标 | `babydata`、`components`、`common`、`baby_recyclerview` |
| `babydata`（`com.zero.babydata`） | Room 实体 / DAO / Repository、备份、领域规则（`domain/`），不含 Android UI 类型 | `common` |
| `components`（`com.zero.components`） | 基类、`BaseToolbar`、弹窗、记录计时面板、输入与布局控件、`BaseViewModel` / `UiState` | `common`、`baby_recyclerview` |
| `common`（`com.zero.common`） | 主题、颜色（含业务功能色）、文字样式、dimen、通用图标、共享文案、扩展函数、MMKV、日期 / 单位 / 语言工具 | 不依赖其他项目模块 |
| `baby_recyclerview`（`com.chad.library.adapter4`） | BRVAH 4 风格的列表基础库 | 不依赖其他项目模块 |

## 硬约束

每条都对应真实风险，括号内是原因。

1. **文案只从 Excel 生成**（生成任务会整份覆盖 `strings.xml`、`tools/language/output.json` 和 `common/src/app_oversea/res`，手改的内容下次生成就会丢失）。
   - 用户可见文本全部来自字符串资源；Kotlin 中的界面拼接用资源占位符，`tools:text` 只用于预览。
   - 增改文案时编辑 `tools/language/多语言对照表.xlsx`：简体中文、English、繁体中文、日文、韩文五列补齐，保留 `%1$s`、`%1$d`、`%%`、`\n` 等占位符与转义，然后运行 `bash ./gradlew updateAllLanguages`。
   - sheet 归属：`baby_recyclerview` 自用文案写入同名 sheet；其余可共享的文案写入 `common` sheet（`components` 没有独立 sheet）；只有 app 单页面私有的文案写入 `app` sheet。
   - 新 `codeKey` 用语义清晰的 snake_case，先查找可复用的同义 key；译文贴合父母记录场景，喂养、睡眠、尿布、健康、成长等业务词全项目统一：界面上叫「尿布」「成长」，不用「排泄」「生长」（代码里的 `DIAPER`、`GROWTH` 不改；WHO 标准保留正式名称「儿童生长标准」）。
2. **数据库以 version 10 为对外基线**（上线后清库就是用户记录丢失）。改实体、字段、索引或版本号时，编写 `Migration(旧版本, 新版本)` 并接入 `BabyDatabase.createBuilder`，同时提交 `babydata/schemas/` 中新生成的 JSON。`fallbackToDestructiveMigrationFrom` 只覆盖上线前的实验版本 1–9；`room/DatabaseMigrations.kt` 是早期迁移遗留，未接入 builder。
3. **保持离线**（隐私政策和 Play 数据安全表都按"无网络、无账号、无广告、无统计与崩溃上报"声明）。Manifest 只声明通知（`POST_NOTIFICATIONS`）、推广通知（`POST_PROMOTED_NOTIFICATIONS`，计时的 Live Updates）和开机启动（`RECEIVE_BOOT_COMPLETED`，开机后补发计时通知）三项权限。引入网络、第三方 SDK、云同步或新的敏感权限前，先与用户确认，并按 `docs/privacy/README.md` 更新政策。
4. **敏感数据只出现在完成任务所需的地方**（宝宝姓名、生日、健康、成长和备份内容都是敏感数据）。日志、异常消息、通知和导出报告只包含必要信息；诊断日志只记录阶段和异常类型，参考 `common/util/FailureLog`。
5. **视觉资源统一来自 `common`**（每个颜色都要在浅色 / 纯黑深色与 4 种主题色下同时成立）。
   - 颜色、文字样式、主题和通用图标定义在 `common`，颜色同时提供 `values` 与 `values-night`；XML 使用语义属性（`?attr/colorSurface`、`?attr/colorTextPrimary`、`?attr/colorBrand`、`?attr/colorBrandForeground` 等）。
   - 主题色只有 4 种 overlay：海蓝、玫瑰、鼠尾草、石墨（`ThemeOverlay.BabyCare.Ocean` / `Rose` / `Sage` / `Graphite`），叠在 `AppTheme` 上；默认跟随宝宝性别，男孩和性别未知用海蓝，女孩用玫瑰。不开壁纸动态取色。
   - 主题色只用在可点的东西上：主按钮、强调文字、开关、选中态、进度条和宝宝头像底色。9 个类别色（`category_*`）只画浅底圆形里的线条图标和图表，不随主题色变化；警示只用 `?attr/colorDanger`、`?attr/colorWarning`。类别不能只靠颜色区分，同时给图标形状和文字。
   - 字号只用 `TextAppearance.BabyCare.*`，缺少层级时扩展它，不新增 `sp_N`。尺寸先用 `common` 的语义 dimen；从设计稿还原且没有可复用语义的几何尺寸，用 `common` 的 `dp_N`（如 `@dimen/dp_28`）。
6. **依赖按模块表的方向**。新增三方库写入 `gradle/libs.versions.toml`，并先确认现有能力（AndroidX、Material、Room、WorkManager、MMKV、Gson、utilcodex、`baby_recyclerview`）不够用；版本目录中的 `statelayout`、`baserecyclerviewadapterhelper` 未被使用，列表一律用 `baby_recyclerview`。
7. **凭据不入库**。SDK 路径、签名、密钥和账号只放 `local.properties`、本地 Gradle properties 或环境变量。

## 架构约定

- **Fragment**：按状态渲染、转发用户事件，执行导航、Toast、Dialog、文件选择和权限请求；数据读写都经过 ViewModel。持有 View 或回调的 Adapter、监听器和弹窗在 `onDestroyView` 中解除（参考 `StatisticsFragment`）。
- **ViewModel**：内部用 `MutableStateFlow`，对外暴露只读 `StateFlow`；简单加载可用 `BaseViewModel` + `UiState`，复杂页面定义自己的 `XxxUiState`。ViewModel 只持有状态和数据依赖，需要 Application Context 时用 `AndroidViewModel` 并写明原因。依赖经构造参数传入并带默认实现，便于替换；项目不使用 DI 框架。
- **要跨重建保留的反馈**（失败说明、导入报告、字段校验错误）放在状态里，用户关闭后由 View 调用 ViewModel 的 `consume*` / `dismiss*` 清除；只有无需重放的一次性结果才用 `Channel`（如 `MainViewModel` 的删除结果）。
- **业务规则**放在可单独验证的 `*Policy`、负责流程编排的 `*Controller` / `*Coordinator`、负责 UI Model 映射的 `*Mapper`，以及 `babydata/domain`。项目没有 UseCase 层：ViewModel 负责编排和状态组合，Adapter 只绑定 ViewModel 给出的 UI Model。
- **导航**：进入页面调用 `MainViewModel.navigateTo(NavTarget.X)`，回上一页调用 `navigateBack()`；页面从 `PageStackNavigator.targetOf(this)` 读自己的参数。系统返回默认交给页面栈弹出（预测返回跟手），只有需要先确认时页面才实现 `BackPressHandler` 并让 `interceptsSystemBack()` 返回 true。
- **线程**：数据库、磁盘和备份读写放在 `Dispatchers.IO`；View 层用 `launchInLifecycle`（`common/ext/LifecycleExt.kt`）收集 Flow；`BroadcastReceiver` 只提交 WorkManager 任务（参考 `ReminderSystemReceiver`）；唯一例外是小组件按钮的 `WidgetActionReceiver`，提交前先把小组件局部更新成「处理中」。
- **列表**：新列表基于 `baby_recyclerview`（`BaseQuickAdapter`、`BaseSingleItemAdapter`）。原生 `RecyclerView.Adapter` 只保留在统计页的日历、摘要和空态这几个专用实现中。
- **非页面代码取文案**（ViewModel、通知）：用 `LanguageManager.localizedContext` 或 `Context.getAppString`，每次按当前应用语言获取。

## 关键入口

路径省略 `<模块>/src/main/java/com/zero/<包名>/` 前缀：`app` 的类直接写包内路径（如 `home/record/...`），其他模块写成「模块名/包内路径」（如 `babydata/domain/...`）。

| 场景 | 从这里开始 |
|---|---|
| 页面切换与返回 | `MainViewModel.navigateTo` / `navigateBack` + `navigation/NavStack`、`PageStackNavigator`、`BackPressHandler`；首页常驻为根，二级页面按需入栈（下层页面 hide 保活）、返回即销毁；窗口 ≥840dp 抽屉常驻（`layout-w840dp`），侧栏切换走 `openSection` |
| 首次启动 | `onboarding/OnboardingFlow`：按宝宝列表和通知状态决定根页面（欢迎页 → 添加宝宝 → 打开通知 → 首页），页面自己不跳转 |
| 喂养 / 睡眠 / 事件记录与计时 | `home/record/SessionCommitCoordinator`（冻结输入、停止、校验、确认、提交）、`PersistentTimerEditor`（页面计时命令）、`babydata/domain/TimerTransitions`（计时快照，Room 中的业务行是唯一计时事实） |
| 记录写入后的联动 | `home/BabyRecordChangeBus`：刷新首页派生状态并重排提醒；提醒刷新失败不会让已提交的写入报错 |
| 记录的时间语义 | `babydata/domain/RecordReferenceTime`：展示、排序、预测和提醒共用 |
| 首页 | `home/DashboardViewModel`、`DashboardPredictionMapper`、`DashboardClockPolicy` |
| 统计 | `statistics/StatisticsContentLoader`（整页快照查询与区块计算）、`StatisticsViewModel`、`mapper/StatisticsPeriodCalculator`（日均、夜醒、最长连续睡眠的口径） |
| 成长 | `growth/GrowthContentLoader`（测量列表、百分位带与坐标轴）、`GrowthViewModel`、`growth/widget/GrowthChartView` |
| WHO 成长标准 | `statistics/standard/WhoGrowthStandardProvider`、`statistics/mapper/StatisticsGrowthCutoff`、`WhoSexParser`；数据 `app/src/main/assets/who_growth/` 由 `tools/who/generate_who_growth_data.py` 生成 |
| 预测 | `home/prediction/PredictionManager`：首页与提醒共用；新策略实现 `Predictor` 后从这里接入 |
| 提醒 | `reminder/ReminderScheduler`（WorkManager 规划）、`ReminderCandidatePolicy`（何时提醒）、`ReminderNotifier`（到期再校验后发送） |
| 计时通知 | `outside/TimerNotifications`（按 Room 投影成常驻通知，划掉后恢复、开机补发）、`TimerNotificationPolicy`（阶段与按钮）、`TimerActionReceiver` → `TimerActionWorker`（按钮写库，规则与首页共用 `home/record/QuickTimerCommands`） |
| 小组件、快捷方式、磁贴 | `outside/OutsideEntry`（打开 App 的入口统一打包，经 `MainViewModel.openQuickEntry` 按宝宝和页面栈分发）、`OutsideWidgets` + `OutsideSurfaces`（桌面小组件与刷新）、`QuickShortcuts`、`FeedingTileService`；提醒上的「30分钟后再提醒」在 `reminder/ReminderActions` |
| 备份导入导出 | 规则在 `babydata/backup/`；界面与流程在 `settings/backup/BackupViewModel` |
| 数据访问 | `babydata/room/BabyRepository`、`BabyDatabase` |
| 主题与语言 | `common/theme/ThemeManager`、`common/util/LanguageManager` |
| 通用 UI | `components`：`BaseToolbar`（含大标题模式）、`PageStateView`、`SegmentedControlView`、`FormRowView`、`GroupedInsetDecoration`、`CategoryIconView`、`TimerRingView`、`BabyCareSnackbar`、`BabyCareMotion`、`dialog/`（`BabyCareSheet`、`BabyCareChoiceSheet`、`BabyCareDateTimeSheet`、`BabyCareAlertDialog` 与 `ThemeOverlay.BabyCare.Alert`、长按菜单 `BabyCareActionMenu`）、`base/SystemBarInsets`、外接键盘焦点环 `base/KeyboardFocusRing`、宽窗口两栏 `TwoPaneLayout`；按钮、开关、chip、加载环用 `Widget.BabyCare.*` 样式 |

## 构建

`gradlew` 在仓库中没有执行位：macOS / Linux 用 `bash ./gradlew <task>`，Windows 用 `.\gradlew.bat <task>`。

| 目的 | 命令 |
|---|---|
| 构建 Debug APK | `bash ./gradlew assembleDebug` |
| 安装到设备 | `bash ./gradlew installDebug` |
| Release AAB（当前未签名） | `bash ./gradlew :app:bundleRelease` |
| 从 Excel 刷新多语言资源 | `bash ./gradlew updateAllLanguages`（依次执行 `generateLanguageJson`、`fetchInternationalLanguageList`） |
| 校验 `DESIGN.md` | `npx @google/design.md lint DESIGN.md`（存量的 orphaned-tokens 与 `borderColor` 警告可忽略，只看 error 和新增警告） |

环境要点：

- 多语言生成需要 Python 3 + pandas、openpyxl。
- `values/` 是简体中文，英文在 `values-en/`。`common/src/app_oversea/res`（以英文为默认）会随生成任务更新，但目前没有构建变体使用它；是否接入 Google Play 版本尚未决定。
- 安装包只含 arm64-v8a、x86_64（MMKV 2.x 只提供 64 位库），模拟器使用 x86_64 或 arm64 镜像。

## 测试

是否编写、修改或运行测试由任务要求决定。任务没有要求时不处理，并在报告中说明相关测试未运行；需要处理时先读 `docs/testing.md`。

## UI 要点

完整规则在 `DESIGN.md`（视觉源头）和 `docs/ui-guidelines.md`（Android 落地规则）。最常用的几条：

- 目标是整屏舒适、协调、信息清楚。修改前先看受影响页面的实际整屏截图，修改后在相同窗口、字号、主题和数据下对比前后；没看过的页面和状态在报告中标为「未验证」。
- 同一含义只有一种选中样式：选中底（`?attr/colorBrandContainer`）配强调字（`?attr/colorBrandForeground`），不用描边表达选中；分组列表和选项面板里的单选在行尾打勾。`?attr/colorBrand` 实色底配 `?attr/colorOnBrand` 文字只给主按钮和保存按钮。
- 层级用页面底与卡片的底色差、留白和组标题表达，卡片不加描边；0.5dp 分隔线只作装饰；阴影只出现在 `components` 提供的 Dialog、BottomSheet 等浮层上。
- 页面骨架复用现有组件：Toolbar 用 `BaseToolbar`（二级页面用大标题模式），页面级加载 / 错误 / 空态用 `PageStateView`，列表用 `baby_recyclerview`，独立滚动容器设置 `android:overScrollMode="never"`。
- UI 改动同时检查浅色 / 深色模式和 4 种主题色；通用组件、颜色和图标先在 Debug 组件展示页（`app/src/debug` 的 `ComponentShowcaseActivity`）切换核对。新增可复用的 UI 模式时同步更新 `DESIGN.md` 或 `docs/ui-guidelines.md`。
- 通用 UI 设计工具（如 ui-ux-pro-max）的建议只作参考，与 `DESIGN.md` 不一致时以 `DESIGN.md` 为准。

## 按需阅读

| 什么时候 | 读什么 |
|---|---|
| 改布局、颜色、图标、文字样式、弹窗或页面结构 | `DESIGN.md`，再读 `docs/ui-guidelines.md` |
| 改计时、会话保存与恢复、跨日记录 | `docs/timer-rules-and-data-model-proposal-2026-09-20.md` |
| 输入框被键盘遮挡 | `docs/tech/keyboard-safe-scroll.md` |
| 横向列表与纵向滚动冲突 | `docs/tech/horizontal-nested-scroll-conflict.md` |
| 权限、网络、第三方 SDK、备份格式、健康功能或隐私政策文案 | `docs/privacy/README.md` |
| 预测算法 | `README.md`「预测功能详细设计」，数值以 `LocalRulePredictor` 为准 |
| 编写或运行测试 | `docs/testing.md` |

`docs/superpowers/`、`docs/product-audit-*`、`docs/quality-audit-*`、`docs/release-*`、`docs/google-play-guide/` 和 `docs/*.svg` 是过程记录与发布资料，用于追溯决策原因，不作为现行规范。

## 完成前自检

- 改了代码、资源、依赖或 Manifest：`bash ./gradlew assembleDebug` 通过。
- 增改了文案：已写入 Excel、运行 `updateAllLanguages`，并检查了生成的 XML。
- 改了数据库结构：Migration 已接入，`babydata/schemas/` 有对应的新 JSON。
- 改了 UI：报告分别写明规范修订、代码实现和实际画面验证，以及检查过的主题与模式。
- 改了 `DESIGN.md`：lint 没有 error，也没有新增警告。
- 报告列出没有运行的测试和检查。
- 提交信息用简体中文单行摘要，一次提交只做一件事；PR 写清改动内容与验证情况。
