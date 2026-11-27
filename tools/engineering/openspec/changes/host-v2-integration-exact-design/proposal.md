## Why

旧Host草案围绕决策04/05的catalog generation、facets、grant和分区Object ports设计。决策06改为IntelliJ-style可信插件模型，Host应优先实现成熟的安装目录扫描、disabled state、依赖/ClassLoader、ExtensionArea、ServiceContainer和PersistentStateStore，再增加GhostLock execution/config/artifact能力。

## What Changes

- PluginInstaller解压到版本/target目录；filesystem是installed payload权威，registry/disabled为轻量状态。
- 启动/reload构造固定PluginSet；更新/启停下次生效，不实现全局generation lease。
- Host装载Compose extensions、services、persistent state和generated operation surfaces；Backend自己组合Provider UI，Custom只调用这些正式公开operation。
- ConfigurationManager/ArtifactManager/PreparationRunner独立于PluginManager。
- RunHost按Backend primary operation装载，冻结单次run的typed input、configuration/artifact snapshots与精确plugin/module dependency closure；Shizuku使用PFD物化workspace。正常Run与Custom调用同一RUN_SESSION service，不保留插件自定义第二入口。
- App只抽最小KMP plugin shell；Diagnose最后单线cutover。
- H3把最小KMP plugin shell冻结为现有`:plugin:host`内Android/JVM共用的`PluginUiHost`，复用PluginSet、exact contribution、UI_SESSION scope和PluginContext；不提前创建尚待另批设计的`:app:shared/:app:desktop`或迁移现有App页面。

## Impact

本change随Decision06于2026-11-26获用户明确认可；H1、H2与H2.5已实施，H3 exact差异已通过独立design-critic，仍须用户明确批准后才可写source。当前`diagnostic-v1` production truth与设备状态不因设计更新改变，批准记录不冒充cutover。
