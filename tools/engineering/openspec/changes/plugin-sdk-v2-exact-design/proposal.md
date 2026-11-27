## Why

现有旧v2 source/schema尚无production Host consumer，且基于已被决策06取代的四角色/决策05模型。新的SDK必须优先复刻IntelliJ成熟的PluginDescriptor、Content Module、Dependency、Extension Point/Extension、Service和Persistent State语义，只对Compose、BackendRun、Preparation、Configuration/Artifact、native路径和统一公开operation增加GhostLock接口。

## What Changes

- 新增未接入构建的决策06目标schema；获批source批再原子替换canonical schema/model/fixtures。
- Runtime API以完整module fragment、ExtensionArea、ServiceContainer、PluginContext以及精确Backend/Preparation/Configuration/Operation/Custom entry为中心，不发布通用facet/capability/grant API；Custom复用公开operation，不发布脚本后门。
- UI API提供Compose extension、PluginState、统一i18n和Host services；普通settings不发布Document。
- Configuration/Artifact是Host service，不成为插件装载模型。
- 插件安装即可信；兼容、完整性和safe mode属于PluginManager，细粒度权限延后。
- H3 前收口尚未发布的 SDK seam：extension引用直接使用format-2的`PluginIdentity + moduleId + extensionPointId + extensionId`；UI API切换为Decision06 Backend/Custom factory-session-draft；Configuration/Artifact origin使用精确extension/resource引用；删除旧package/component role、Document/Object Store、capability与wire闭包，不提供旧ABI/wire adapter。

## Impact

旧v2 source/ABI/test是迁移对象而非未实现历史。前五个 SDK source 批和 Host H1/H2 已实施；H3 侦查发现旧 package/component identity、UI/Object Store/capability seam仍残留在 API/UI API，必须先按本 change 的H2.5收口批修正，才可构造真实 UI session并为H4提供唯一origin。该修正不切换 production Diagnose，也不提前实现 H3–H6。
