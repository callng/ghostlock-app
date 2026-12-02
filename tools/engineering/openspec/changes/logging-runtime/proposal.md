## Why

日志v3、LogConnector与自动导出验收。完整迁入的有效设计/范围与验收正文；不是新增实施批。原批准/历史结果按原Beads记录，工具工件齐备不代表实现或门禁通过。

2026-11-28用户纠正未来插件化日志不再继续升级自研LogHub，而应采用成熟logging library承接日志入口。现有v3/LogConnector仍是当前源码事实和功能回归基线；本文原自研拓扑不再是未来框架目标。2026-12-02用户方向为不同组件各自有logger并统一汇入Kermit；插件内部拆分JVM logger与专供native回调的logger只是建议。Kermit兼容性未验证；持久化、UI、IPC、顺序和sink处理未定。此前App Diagnose纵向spike已不再是当前已定实施范围，也未批准生产实施。详见[组件logger与Kermit汇入裁定](design.md#logging-library-migration-draft)。

## What Changes

本次只改变旧计划的管理载体，不改变原产品内容、批准、任务依赖或门禁。当前承诺、非目标、候选与后继触发见同目录design；旧纯Markdown计划只保留历史。

## Capabilities

迁移既有设计/需求，无新增行为delta；skip_specs=true。尚未细化的需求不补造spec。

## Impact

- `gl-s7q`：P-LOG-X-001 / P-LOG-IO-001：v3双流、独立sink与LogConnector；状态、依赖、批准与实际证据由Beads唯一维护。
- `gl-f47`：P-LOG-IO-001：automatic export 真机与最终产品验收；状态、依赖、批准与实际证据由Beads唯一维护。
- `gl-8dj`：MediaStore provider 调用不可中断；状态、依赖、批准与实际证据由Beads唯一维护。
