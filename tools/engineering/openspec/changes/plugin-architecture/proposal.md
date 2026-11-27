## Why

决策05虽然拆开了Package、Component与Contribution，但仍自行设计了logical facets、exact generation mapping、capability grant/lease、全局immutable catalog和严格native resolver。用户纠正了两个前提：GhostLock插件是用户主动安装的可信代码；Compose跨平台主要由Host/UI SDK承担。继续扩建自创运行时的成熟度和可维护性不如直接采用IntelliJ Platform多年验证的Plugin、Content Module、Dependency、Extension Point、Extension、Service与Persistent State模型。

## What Changes

- 以`P-BACKEND-X-002/决策06`取代未批准的决策05；保留决策03–05及旧v2 source为沿革/迁移输入，不做兼容层。
- Plugin是安装、启停、更新单位；main与可选Content Module各自是拥有完整声明和ClassLoader的descriptor fragment，用于不同依赖/平台集成，不再定义通用logical contribution facets。
- 依赖、Extension Point/Extension、Service与Persistent State尽量沿用IntelliJ语义；Host仅增加Compose UI contract、Backend/Preparation执行、Configuration/Artifact管理、native目录与统一公开operation surface。Custom只动态调用各插件正式公开的operation，不另设脚本后门。
- 安装即信任并允许执行；保留路径/hash/API/ABI/依赖校验、代码提示与safe mode，不以前置execution grant/capability permission阻断首版。
- 安装后运行展开目录；ZIP是普通安装输入。已安装插件、disabled状态和插件数据分层保存，不建立全局immutable catalog generation。
- 当前运行周期构造一个固定PluginSet；安装/更新/启停在reload/restart后生效，活动BackendRun持有从该set冻结的精确dependency closure，不做全系统generation lease。

## Capabilities

- `plugin-package-v2`：IntelliJ-style descriptor、content modules、dependencies、extensions/services、target variant与普通`.glplugin.zip`。
- `plugin-runtime-v2`：PluginManager、ClassLoader、ExtensionArea、ServiceContainer、PersistentStateStore及GhostLock execution adapters。
- `plugin-ui-provider`：Compose UI、backend-owned extension point、插件设置与统一i18n。
- `custom-executor`：单一Custom Executor extension及对统一operation registry的动态调用。

## Impact

- 重写`plugin-sdk-v2-exact-design`、`host-v2-integration-exact-design`、目标schema与活跃计划UML；当前canonical v2 schema/source在各自source replacement批落地前继续保持可构建。
- 决策05任务不再进入批准；决策06已于2026-11-26完成作者自检、独立critic并获用户明确认可，现按设计§12.2逐批开放SDK source replacement。
- 当前`diagnostic-v1`、RunHost状态机、native owner与真机门禁不变。
