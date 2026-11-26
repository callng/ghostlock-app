## Why

P-BACKEND-X-002/决策04已经由用户于2026-11-22明确认可，并只开放 **SDK-v2 exact design gate**。该 gate 当时以 Diagnose v1、manifest format 1.0 为基线；此后 `8795a55e` 已落地 manifest core v2，`5bc933c2` 已落地 runtime API v2。2026-11-26 的调用链复核又发现持久对象重入、headless Tool、WebUI bundle identity、共享 codec、Compose status、cutoff rebind 与 raw cleanup 等公开合同缺口，因此必须先修订同一 exact design，再定点修正已落地 ABI并继续尚未实现的 UI/testkit/Host 批次。

真实消费者是：builtin Diagnose 单轨迁移、43499 backend 与其专属 physical provider、backend-neutral extractor/serializer/toolchain、43284 KO/toolchain、98260 profile，以及唯一 Custom Executor 的 Lua/JavaScript/WebUI/raw-memory bridge。本 change 沿用 P-BACKEND-X-002，不重开决策04的四角色、plugin-owned Compose/native、单 catalog 或 KMP 模块裁决。

## What Changes

- 完整冻结 format 2 manifest JSON Schema：package/variant/payload/files/resources/i18n/components、四种 component discriminated union、dependency/export/provider-slot、API/target/version/value domain 与拒绝语义。
- 完整冻结 `:plugin:api` 的 Java 17/JVM binary contracts，以及 `:plugin:ui-api` 的 KMP Compose contracts；列出全部 public type、method、nullability、exception/error、threading、blocking、ownership、cancel、close 与 terminal-state 语义。
- 完整冻结 Document/Artifact/PluginValue（含唯一 canonical wire codec）、ordinary dependency、Custom capability、raw-memory、HostOperations、preparation publish、provider binding、execution trust、i18n 和 WebUI typed bridge。
- 明确 Host Object Store 是内置权威实现：向插件暴露与插件对象一致的 lifecycle-scoped handle/publish 数据面，但不暴露全局枚举、按 id 打开、删除、保留或 GC 管理面；持久 preparation record 使已导入/已生成对象可重用且可失效。
- 明确 Host-owned 用户对象导入/原样导出入口、Decoder/Serializer Tool 边界、provider UI 对有限 Tool 链的编排，以及 UI snapshot handle 到 cutoff runtime handle 的重新绑定顺序。
- 补齐 Compose-observable provider/Tool readiness、`ScriptArtifact` 的 WebUI `entryPath` 身份，以及 raw-memory `FREE_UNKNOWN` 在 parent close 时不可静默丢失的审计语义。
- 给出 UI session、preparation job、backend run、Custom execution、capability lease 和 revoke/cutoff 的状态机与逆序关闭规则；不存在面向调用者的异步 polling API。
- 定义 API major/minor compatibility、protected namespace、compileOnly/BOM、ABI dump、conformance fixture 和 architecture fitness functions。
- 给出下一 SDK source batch 的逐模块/逐文件范围与验证矩阵，但本 change 不写 production source。

## Capabilities

- `plugin-manifest-v2-exact`：可由 JSON Schema 和 core model 唯一表达/验证的 package、payload、component、binding、dependency、export 与 target 合同。
- `plugin-runtime-api-v2-exact`：Backend/Preparation/Custom、HostOperations、result/error/cancellation/close 和 ownership 的完整 Java ABI。
- `plugin-ui-api-v2-exact`：Backend/Provider/Tool/Custom Compose session、嵌套 handle、status/snapshot/state/i18n/preparation/WebUI 的完整 KMP API。
- `plugin-value-capability-v2-exact`：Document/Artifact/PluginValue、dependency/capability/raw-memory 与 typed bridge 的完整 value/handle 合同。
- `plugin-lifecycle-trust-v2-exact`：UI/preparation/runtime/Custom 的统一 execution-trust gate、并发状态机、cutoff、revoke、abort 和逆序终结语义。

## Impact

- 父架构 authority 保持为 `tools/engineering/openspec/changes/plugin-architecture/design.md#record-plugin-sdk-v2`；本 change 只把其明确预留的 exact-design gate 展开为可实施合同。
- 下一 source batch 将先修订已存在的 `plugin/api` v2 ABI，再新增 `plugin/ui-api`、`plugin/testkit` 与剩余 plugin build logic；已落地且本增量未改变的 `plugin/core` 不重做。本批只定义这些变更，不实施、不迁移 Diagnose、不接真实攻击 backend或 Host integration。
- 当前 `diagnostic-v1`、Host `BackendPresentationRegistry` 与旧 loader/Host consumption path 保持 current-tree 事实，尽管 manifest core v2与runtime API v2已经落地；后继 Host/Diagnose migration batch仍须单轨替换，不新增 v1/v2 compatibility adapter。
- Beads 只记录本 exact-design gate 的状态、审查、批准与实际证据；OpenSpec 保存唯一完整正文和验收定义。
