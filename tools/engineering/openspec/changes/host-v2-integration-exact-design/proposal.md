## Why

旧Host草案围绕决策04/05的catalog generation、facets、grant和分区Object ports设计。决策06改为IntelliJ-style可信插件模型，Host应优先实现成熟的安装目录扫描、disabled state、依赖/ClassLoader、ExtensionArea、ServiceContainer和PersistentStateStore，再增加GhostLock execution/config/artifact能力。

## What Changes

- PluginInstaller解压到版本/target目录；filesystem是installed payload权威，registry/disabled为轻量状态。
- 启动/reload构造固定PluginSet；更新/启停下次生效，不实现全局generation lease。
- Host装载Compose extensions、services、persistent state和generated operation surfaces；Backend自己组合Provider UI，Custom只调用这些正式公开operation。
- ConfigurationManager/ArtifactManager/PreparationRunner独立于PluginManager。
- RunHost按Backend primary operation装载，冻结单次run的typed input、configuration/artifact snapshots与精确plugin/module dependency closure；Shizuku使用PFD物化workspace。正常Run与Custom调用同一RUN_SESSION service，不保留插件自定义第二入口。
- App只抽最小KMP plugin shell；Diagnose最后单线cutover。
- H3已把最小KMP plugin shell实现为现有`:plugin:host`内Android/JVM共用的`PluginUiHost`，复用PluginSet、exact contribution、UI_SESSION scope和PluginContext；未提前创建尚待另批设计的`:app:shared/:app:desktop`或迁移现有App页面。
- H4以一个PluginRuntimeSet-bound `PluginDataRuntime`统一投影package configuration/artifact resources、用户导入与Preparation输出；文件系统immutable objects保存payload，单一append-only commit catalog原子发布metadata/selection，不引入数据库或Storage插件。
- H5先把未发布SDK的`APP`与`DESKTOP_CHILD`执行域合并为平台无关的`HOST`，保留`SHIZUKU_SHELL`，再以进程内snapshot/materializer建立独立PluginRunRuntime、RunResources与OperationRegistry并验证一个HOST fixture；不新建通用RunTransport，也不激活第二套Android production wire。H6把Android `HOST`/`SHIZUKU_SHELL`分别接到现有App UID/Shizuku `IRunHost`生命周期，以AIDL/PFD替换`prepare`携带的v1内容并原子删除v1。

## Impact

本change随Decision06于2026-11-26获用户明确认可；H1、H2、H2.5、H3、H4与H5进程内runtime已实施。H6 exact design保留现有`IRunHost`方法/绑定/物理death生命周期，原子替换为v2 typed metadata与逐文件PFD closure，两域共用同一workspace materializer和`PluginRunTerminal`事实；Diagnose迁移为format-2 Backend/Operation/JNA package，App最后单线激活并删除`diagnostic-v1`。H6设计已完成作者自检和非作者独立审查，尚待用户认可；Android source、AVD与真机仍未实施或运行，当前`diagnostic-v1` production truth与设备状态不因设计改变。

H6实现后，本change取代`runtime-foundations`、`runhost-foundations`、`diagnose-handoff-foundations`与`builtin-diagnose-plugin`中关于旧production Flow/RunReport、format-1 Diagnose和v1 RunHost payload的目标规定，但保留它们作为实现沿革及现有native/common-handoff/framework生命周期证据；H6完成前不提前改写当前事实。
