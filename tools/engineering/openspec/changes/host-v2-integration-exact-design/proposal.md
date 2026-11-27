## Why

旧Host草案围绕决策04/05的catalog generation、facets、grant和分区Object ports设计。决策06改为IntelliJ-style可信插件模型，Host应优先实现成熟的安装目录扫描、disabled state、依赖/ClassLoader、ExtensionArea、ServiceContainer和PersistentStateStore，再增加GhostLock execution/config/artifact能力。

## What Changes

- PluginInstaller解压到版本/target目录；filesystem是installed payload权威，registry/disabled为轻量状态。
- 启动/reload构造固定PluginSet；更新/启停下次生效，不实现全局generation lease。
- Host装载Compose extensions、services、persistent state和generated operation surfaces；Backend自己组合Provider UI，Custom只调用这些正式公开operation。
- ConfigurationManager/ArtifactManager/PreparationRunner独立于PluginManager。
- RunHost按Backend primary operation装载，冻结单次run的typed input、configuration/artifact snapshots与精确plugin/module dependency closure；Shizuku使用PFD物化workspace。正常Run与Custom调用同一RUN_SESSION service，不保留插件自定义第二入口。
- App只抽最小KMP plugin shell；Diagnose最后单线cutover。

## Impact

本change随Decision06于2026-11-26获用户明确认可，但当前source/current UML/设备状态仍不变；SDK Decision06 replacement仍是Host实施前置，批准记录不冒充cutover。
