## Why

决策05虽然拆开了Package、Component与Contribution，但仍自行设计了logical facets、exact generation mapping、capability grant/lease、全局immutable catalog和严格native resolver。用户纠正了两个前提：GhostLock插件是用户主动安装的可信代码；Compose跨平台主要由Host/UI SDK承担。继续扩建自创运行时的成熟度和可维护性不如直接采用IntelliJ Platform多年验证的Plugin、Content Module、Dependency、Extension Point、Extension、Service与Persistent State模型。

## What Changes

- 以`P-BACKEND-X-002/决策06`取代未批准的决策05；保留决策03–05及旧v2 source为沿革/迁移输入，不做兼容层。
- Plugin是安装、启停、更新单位；main与Content Module是同一逻辑插件内部的descriptor fragment，不创造父子插件生命周期。一个`.glplugin.zip`是可容纳一个或多个逻辑插件的安装事务包；需要独立更新、卸载、复用或被外部依赖的Tool、Provider/data-only内容仍是独立逻辑插件。
- 依赖、Extension Point/Extension、Service与Persistent State尽量沿用IntelliJ语义；Host仅增加Compose UI contract、Tool/Middleware/Consumer执行适配、configuration物理存储/catalog、Artifact、native目录与统一公开operation surface。Custom Consumer只动态调用各插件正式公开的operation，不另设脚本后门。
- 安装即信任并允许执行；保留路径/hash/API/ABI/依赖校验、代码提示与safe mode，不以前置execution grant/capability permission阻断首版。
- 安装后运行展开目录；ZIP是普通安装输入。已安装插件、disabled状态和插件数据分层保存，不建立全局immutable catalog generation。
- 当前运行周期构造一个固定PluginSet；安装/更新/启停在reload/restart后生效，活动Consumer run持有从该set冻结的精确dependency closure，不做全系统generation lease。
- 2026-11-28用户纠正把GhostLock业务角色收口为Tool、Middleware与Consumer：Tool只公开功能，不直接拥有UI；Provider可调用Tool并产生Host交给type owner的Document或受管Artifact；Host拥有统一运行页，Consumer贡献options/modal内容，攻击Consumer还在root execution point执行Host冻结的Payload/Finish。Backend/Provider/Preparation/Extractor/Custom不再各自形成互斥的插件种类，而映射为这三种角色及普通extension/service/operation贡献。
- Configuration的CRUD、持久化策略、序列化/反序列化、导入/导出和编辑语义由configuration type owner以单一repository contribution注入；Host只提供目录、文件/metadata事务、picker、原子提交和统一catalog等物理原语。存储文件bytes是内容authority，Document只是按需解码的内存快照。
- `RunTransport`保留为攻击运行控制面，承载取消/终止、typed decision request/response、必要的phase/progress和唯一terminal；配置/Artifact大字节与日志不走该通道。攻击Consumer Compose可处理高重试等交互请求。日志后继改为评估成熟库及最薄adapter，不把既有LogHub继续扩成自研通用logging framework。

## Capabilities

- `plugin-package-v2`：IntelliJ-style descriptor、content modules、dependencies、extensions/services、target variant与普通`.glplugin.zip`。
- `plugin-runtime-v2`：PluginManager、ClassLoader、ExtensionArea、ServiceContainer、PersistentStateStore及GhostLock execution adapters。
- `plugin-ui-provider`：Host运行页、Provider source UI、Consumer options/modal、插件设置与统一i18n。
- `custom-executor`：Custom Consumer及对统一operation registry的动态调用。

## Impact

- 重写`plugin-sdk-v2-exact-design`、`host-v2-integration-exact-design`、目标schema与活跃计划UML；当前canonical v2 schema/source在各自source replacement批落地前继续保持可构建。
- 决策05任务不再进入批准；决策06原版已于2026-11-26获认可，H1–H5是已批准/已实现的历史基线。2026-11-28跨批修订及新§12.2已完成作者自检、非作者critic并获用户明确认可，只开放后继replacement exact design；不开放任何replacement production source、AIDL cutover、AVD或真机。
- 当前`diagnostic-v1`、RunHost状态机、native owner与真机门禁不变。
- H1/H2/H2.5的安装、依赖、module、extension/service、operation与可信插件基础继续有效；H3的KMP UI宿主基础需要把顶层Backend/Custom概念迁移为Host统一运行页及Consumer options；H4的Host-owned typed JSON CRUD/Preparation直接发布Document目标被取代；H5的closure/materializer/OperationRegistry/lifecycle保留，但primary Operation即产品终态、无Transport及JSON ConfigurationSnapshot前提被取代；原H6 exact design整体撤回到Design。
