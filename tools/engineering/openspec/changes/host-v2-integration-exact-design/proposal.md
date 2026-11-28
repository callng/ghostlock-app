## Why

旧Host草案围绕决策04/05的catalog generation、facets、grant和分区Object ports设计。决策06改为IntelliJ-style可信插件模型，Host应优先实现成熟的安装目录扫描、disabled state、依赖/ClassLoader、ExtensionArea、ServiceContainer和PersistentStateStore，再增加GhostLock execution/config/artifact能力。

## What Changes

- PluginInstaller解压到版本/target目录；filesystem是installed payload权威，registry/disabled为轻量状态。
- 启动/reload构造固定PluginSet；更新/启停下次生效，不实现全局generation lease。
- Host装载Compose extensions、services、persistent state和generated operation surfaces；Consumer自己组合严格匹配的Middleware UI，Custom Consumer只调用这些正式公开operation。
- Configuration物理storage/catalog、Artifact与Middleware runner独立于PluginManager；configuration type owner注入CRUD、持久化、序列化、导入导出和编辑语义。
- RunHost按攻击Consumer root operation装载，冻结单次run的request、configuration/artifact文件snapshots、Host Payload/Finish与精确plugin/module dependency closure；Shizuku使用PFD物化workspace。攻击与Custom调用同一RUN_SESSION operation runtime，但产品终态不等于primary Operation outcome。
- App只抽最小KMP plugin shell；Diagnose最后单线cutover。
- H3已把最小KMP plugin shell实现为现有`:plugin:host`内Android/JVM共用的`PluginUiHost`，复用PluginSet、exact contribution、UI_SESSION scope和PluginContext；未提前创建尚待另批设计的`:app:shared/:app:desktop`或迁移现有App页面。
- H4已实现`PluginDataRuntime`、package projection、catalog/object storage与Preparation；其中物理storage/事务基础是迁移资产，Host-owned typed JSON CRUD/直接Document发布目标已被2026-11-28纠正取代。
- H5已实现平台无关`HOST`、Android专用`SHIZUKU_SHELL`、snapshot/materializer、PluginRunRuntime、RunResources与OperationRegistry；closure/lifecycle基础保留，JSON ConfigurationSnapshot、primary Operation即产品终态及“不需要RunTransport”的目标被取代。
- H6原exact design撤回。重设计必须保留现有Android App UID/Shizuku `IRunHost`物理生命周期与PFD workspace，同时加入轻量RunTransport控制面、Host Payload/Finish、Consumer Compose决策交互、durable RunAttempt和成熟logging library的跨进程adapter边界。

## Impact

本change随Decision06于2026-11-26获用户明确认可；H1、H2、H2.5、H3、H4与H5进程内runtime已实施。2026-11-28用户在H6批准前纠正了跨批合同，旧H6作者自检/critic结论只绑定被撤回输入，不批准新目标。Android source、AVD与真机仍未实施或运行，当前`diagnostic-v1` production truth与设备状态不因设计改变。

未来获批H6实现后，才可取代`runtime-foundations`、`runhost-foundations`、`diagnose-handoff-foundations`与`builtin-diagnose-plugin`中旧production Flow/RunReport和format-1 Diagnose实现；`runtime-foundations`的Host Payload/Finish与产品成功语义明确保留并进入新run。H6完成前不提前改写当前事实。
