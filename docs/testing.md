# 测试地图

是否编写、修改或运行测试由任务要求决定（见 `AGENTS.md`「测试」）。任务需要时，按本文找现有测试和命令。

## 命令

`gradlew` 在仓库中没有执行位：macOS / Linux 用 `bash ./gradlew`，Windows 用 `.\gradlew.bat`。

| 范围 | 命令 |
|---|---|
| 单个模块的 JVM 单测 | `bash ./gradlew :app:testDebugUnitTest`（`:babydata:`、`:common:` 同理） |
| 单个测试类 | `bash ./gradlew :app:testDebugUnitTest --tests "com.zero.babycare.statistics.WhoSexParserTest"` |
| 全部 JVM 单测 | `bash ./gradlew test` |
| 设备测试（需连接设备或模拟器） | `bash ./gradlew :app:connectedDebugAndroidTest`（`:babydata:` 同理） |

JVM 单测在 `src/test`，与被测类同包，命名为 `被测类名Test`。需要真实 Room、WorkManager、生命周期或界面的场景放在 `src/androidTest`。`babydata/schemas/` 同时是 `babydata` 设备测试的 assets，迁移测试从这里读取历史 schema。

## 领域与现有测试

| 领域 | JVM 单测 | 设备测试 |
|---|---|---|
| 统计、WHO 成长标准 | `app` 的 `statistics/*Test`（含 `StatisticsGrowthCutoffTest`、`WhoSexParserTest`） | `Statistics*Test`、`BabyCalendarAccessibilityTest`、`TimelineDateLayoutTest`、`GrowthPercentileExplanationTest`、`PercentileChartRenderingTest` |
| 预测与首页 | `LocalRulePredictorTest`、`PredictionAgePolicyTest`、`Dashboard*Test` | `DashboardFirstScreenTest`、`DashboardGridLayoutTest` |
| 计时与记录保存 | `TimerSessionPolicyTest`、`OngoingSession*Test`、`RecordMutationControllerTest`、`RecordNumberInputTest`、`home/record/event/*Test`；`babydata` 的 `TimerTransitionsTest`；`common` 的 `TimerClockSnapshotTest` | `app` 的 `home/record/**/*Test`、`Record*Test`、`TimeInputStateTest`；`babydata` 的 `RecordTimerRepositoryTest` |
| 提醒 | `app` 的 `reminder/*Test` | `app` 的 `reminder/*Test` |
| 备份导入导出 | `babydata` 的 `backup/*Test` | `babydata` 的 `Backup*Test`、`TimerBackupIntegrationTest`；`app` 的 `settings/backup/*Test` |
| 数据库与写入 | — | `babydata` 的 `DatabaseMigrationTest`、`RecordUpdateIntegrityTest`、`RecordWriteReceiptTest`、`TimelineDayCoverageTest`、`RecentPredictionRecordsTest` |
| 宝宝资料 | `babies/*Test`、`BirthMeasurementValidationTest` | `BabyInfoRecoveryTest`、`BabyInfoFormLayoutTest`、`BabyCardLayoutTest` |
| 主题、资源、单位与日期 | `common` 的 `ThemePaletteContrastTest`、`ThemeManagerTest`、`UnitConverterTest`、`CompatDateUtilsTest`、`DurationFormatUtilsTest`；`app` 的 `UiResourcePolicyTest` | `MainActivityNightModeTest`、`AppLanguageRenderingTest`、`LauncherIconRenderingTest` |
| 通用组件与导航 | — | `ChoiceSheet*Test`、`DateTimePickerAccessibilityTest`、`PopupSystemBackTest`、`GridSpacingItemDecorationTest`、`MainActivity*Test`、`SettingsRowsLayoutTest`、`EventSubtypeAccessibilityTest` |
