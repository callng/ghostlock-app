## Why

现有旧v2 source/schema尚无production Host consumer，且基于已被决策06取代的四角色/决策05模型。新的SDK必须优先复刻IntelliJ成熟的PluginDescriptor、Content Module、Dependency、Extension Point/Extension、Service和Persistent State语义，只对Compose、Tool/Middleware/Consumer运行、configuration repository/Artifact、native路径和统一公开operation增加GhostLock接口。

2026-11-28后续用户纠正再次改变了尚未发布SDK的业务合同：角色收口为Tool/Middleware/Consumer，Tool无UI，configuration type owner注入完整repository/file语义，攻击Consumer继续执行Host Payload/Finish并通过轻量RunTransport进行取消、终止和用户决策。H1–H5源码是迁移基线，不再视为完整目标；本change原§4–§9 exact接口及对应spec在重新设计前不得继续扩展或作为H6实现依据。

## What Changes

- 新增未接入构建的决策06目标schema；获批source批再原子替换canonical schema/model/fixtures。
- Runtime API以完整module fragment、ExtensionArea、ServiceContainer、PluginContext以及精确Consumer/ConfigurationRepository/Operation entry为中心，不发布通用facet/capability/grant API；Tool由Operation/可选catalog表达，Provider贡献到Host的typed source point，Custom作为Consumer复用公开operation，不发布脚本后门。
- UI API提供Host统一运行页的Consumer options/modal slot、Provider source UI、PluginState与统一i18n；普通settings不发布Document。
- Configuration物理存储/统一catalog与Artifact仍由Host提供，但Configuration业务CRUD、bytes↔Document、导入导出和编辑由type owner的repository contribution注入；它们不成为新的插件装载模型。
- 插件安装即可信；兼容、完整性和safe mode属于PluginManager，细粒度权限延后。
- H3已经完成的format-2 extension identity、KMP UI session、Configuration/Artifact来源和Operation seam作为迁移输入；受影响的Backend/Custom factory-session-draft与Host-owned typed JSON合同不得继续扩张，后继以Host page/source、Consumer options、repository原子替换且不保留双API。
- SDK-R1实施发现source UI/produce桥接、package source身份与Host存储发布缺口，本次修订§9–§11的最小合同；这些差异待独立审查与用户认可，不把原批准扩展为本修订的批准。
- 本change只冻结replacement SDK及H3–H5 caller迁移；H6的RunTransport、Payload/Finish、RunAttempt、AIDL/PFD和超时/fallback保持独立后继exact design，不在SDK接口中预造transport实现。

## Impact

旧v2 source/ABI/test是迁移对象而非未实现历史。SDK source批和Host H1–H5已部分实施；其Plugin/module/extension/service/operation基础继续有效。H3 UI、H4 data和H5 run的受影响合同必须先按`plugin-architecture` §12.1重新设计和迁移，才可进入新的H6；当前不切换production Diagnose。
