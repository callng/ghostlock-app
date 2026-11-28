# SDK-v2 replacement design：IntelliJ式底座与GhostLock业务合同修订

## 0. Authority

本设计展开[决策06](../plugin-architecture/design.md#p-backend-x-002-decision-06)。决策06原版和H1–H5已经过的批准只证明历史基线；2026-11-28跨批修订已完成作者自检、非作者critic并获用户明确认可，现开放本文件所列replacement exact design问题，不开放replacement production source。

旧版§4–§14曾精确定义`Backend`、`PreparationTool`、Host-owned typed JSON、Backend primary Operation和无`RunTransport`运行模型。用户纠正已实质取代这些合同，旧正文从现行authority移除，由Git历史和[取代矩阵](../plugin-architecture/design.md#cross-plan-supersession-audit)保留沿革。当前源码/API dump仍是实现事实，不代表长期兼容承诺。

## 1. 已实现且继续保留的底座

- Plugin是安装、启停、更新单位；main与Content Module是同一逻辑插件内部的descriptor fragment。
- required/optional dependency、target variant、dependency-first loader order和固定PluginSet继续有效。
- Extension Point/Extension、scoped Service、Persistent State、PluginContext、PluginPaths、MessageRegistry继续有效。
- 每个module拥有自己的code roots、native声明、resources、i18n和ClassLoader；插件Kotlin/JNA独占native mapping/load/call/close。
- `ghostlock.operationSurface`的显式annotated interface、KSP descriptor/dispatcher、RUN_SESSION同实现、domain与frozen-resource检查继续有效。
- 安装插件视为用户主动信任；首版保留完整性、兼容性、依赖和safe mode，不新增细粒度permission/grant框架。
- builtin与外部插件走同一安装后runtime路径；差异仅是seed、默认启用、可移除和更新来源策略。

这些机制可由H1/H2/H2.5/H5现有源码迁移复用，但旧业务bean和旧caller不能因此继续扩张。

## 2. 当前业务角色和贡献

业务角色只有：

1. `Tool`：公开有限Operation及必要内容/算法目录，无UI；通用Extractor、编译器和工具链属于此类。
2. `Middleware`：接收文件、设备信息、Document或用户选择，可调用Tool并产生Consumer接受的configuration。
3. `Consumer`：完成一个用户任务并拥有完整Compose任务页；攻击、导出和Custom均是Consumer。

Operation、Compose UI、native、resource、configuration repository和persistent state都是贡献，不是额外互斥插件种类。Provider是Consumer-owned extension point下的Middleware或data contribution，不是全局第四角色。

逻辑Plugin仍是生命周期单位；Content Module不是可独立安装的子插件；`.glplugin.zip`只是可含一个或多个独立逻辑Plugin的ZIP安装事务包。需要独立更新、卸载、复用或被外部依赖的Tool、Provider/data-only内容必须保持独立逻辑Plugin。

## 3. Configuration repository合同边界

每个configuration type owner必须贡献唯一repository，负责：

- create/read/update/delete；
- authoritative file bytes与Document的双向转换；
- validation、import/export、structured edit和fork；
- metadata projection、package resource projection和selection兼容信息。

Host只提供controlled directory、package-root retention、metadata database/catalog transaction、picker、staging、digest、fsync/atomic commit及corruption isolation，不解释字段或格式。配置文件bytes是内容authority，Document是按需解码快照。

package-backed、用户导入、Middleware输出和编辑fork进入同一typed query view，但保持不同物理owner。编辑package record先fork；卸载只令package record unavailable，不删除Host-owned records。

最低选择语义已经确定：

- `PINNED`只解析固定精确ref；缺失即阻断，不静默替换。
- `AUTO`先选同一精确target fingerprint下verified/preferred记录；无匹配才调用兼容Middleware/Tool。
- 完整有效结果保存、选择并继续；完整但有warning先确认；recoverable partial只保存为不可攻击draft；完全失败不创建正常记录。
- last-known-success/preferred只可由同一精确target的持久合法terminal更新；panic、reboot或缺失terminal仅产生`ABRUPT_END_UNKNOWN`，不反推configuration有效性。

候选排序/平局规则、repository精确接口和迁移数据形状仍待下一轮exact design。

## 4. UI、state与i18n

Host提供KMP Compose环境、navigation、platform adapters、统一MessageRegistry和session controller。Consumer拥有完整响应式任务页，并通过自己contract声明的point查询、选择位置和嵌入兼容Middleware UI；Host不解释父子字段或编排插件流水线。Tool没有UI；需要用户入口时由同一分发中的Middleware/Consumer贡献。

普通CPU、重试次数等设置由插件拥有type/default/validation/UI，Host提供namespaced atomic persistence和observation；它们不成为第二份configuration authority。

攻击Consumer UI可以组合配置选择、嵌套Middleware、progress、可复用日志组件和typed decision dialog。UI失联或响应超时不能让worker无限等待；确切超时和保守fallback在H6 exact design冻结。

## 5. Operation、Extractor与Custom

需要跨插件或被Custom调用的能力必须进入正式Operation surface；私有helper不通过反射自动公开。公开的核心攻击入口、NativeBinding、JNA-backed address read/write等均由提供者插件拥有实现和native生命周期。

Extractor Tool额外发布`ExtractionCatalog`，列出stable content id、输入/输出type、algorithm id及完整OperationRef。Middleware和Custom调用同一operation implementation；目录不复制算法。

Custom是消费Lua、JavaScript或WebUI输入的Consumer，只使用当前RunHost的OperationRegistry。`AllCompatible`冻结当前PluginSet在所选domain的兼容surfaces，`Explicit`只缩小closure，不是权限后门。Host不发布任意JVM reflection或脚本专用实现。

## 6. Attack Consumer与RunTransport边界

攻击Consumer的root Operation可被Custom直接调用，但不单独等于GhostLock产品成功。Host冻结Consumer request、configuration/artifact文件snapshot、Payload/Finish和精确plugin/module closure；攻击协调器到达root execution point后执行Payload，并按公共合同执行Finish。

`RunTransport`只承载取消/终止、correlated typed decision request/response、必要phase/progress和唯一terminal。配置/Artifact大字节走workspace/PFD，日志走日志adapter，不在Transport复制。

Host在危险entry前持久化`RunAttempt STARTED`。合法terminal必须在必要产品事实和cleanup后持久化；无terminal的设备/worker消失在恢复时只能成为`ABRUPT_END_UNKNOWN`。任何已进入native的未知结果均不自动重试。

## 7. 被取代接口

| 旧SDK目标 | 处置 |
| --- | --- |
| `Backend`、`PreparationTool`、`Extractor`、`Custom`互斥core bean种类 | 由Tool/Middleware/Consumer角色及普通贡献取代 |
| Host顶层Backend/Custom UI与Tool页面 | 由Consumer完整UI、Consumer嵌入Middleware、Tool无UI取代 |
| Host `ConfigurationManager`统一typed JSON、generated serializer与通用CRUD | 由plugin-injected repository和file authority取代 |
| Preparation直接把Document交给Host持久化 | Middleware先交给type repository序列化/提交后返回ref |
| primary Operation outcome等于产品终态 | 由root Operation + Host Payload/Finish + cleanup共同终结取代 |
| 无RunTransport、用结果/callback兼任控制 | 由轻量RunTransport控制面取代 |
| Custom专用runtime/binding或反射后门 | 由普通Consumer + formal OperationRegistry取代 |

## 8. 下一次exact design必须回答

1. Tool/Middleware/Consumer、repository和Consumer-owned Middleware point的精确manifest bean与Kotlin接口；
2. repository如何在Host transaction primitives上实现CRUD、原始bytes保真、Document解码、selection和draft；
3. AUTO候选排序/平局、warning确认和PINNED missing的精确结果类型；
4. Consumer Compose session/controller、Middleware嵌入、state与pending decision的精确生命周期；
5. Frozen run、Payload/Finish、RunAttempt和RunTransport的精确值模型、single-terminal与timeout/fallback；
6. H3–H5现有caller的原子迁移清单，禁止双API和临时adapter；
7. ABI/API dump、KSP、testkit、Host unit/fixture、Android carrier、AVD和真机的分阶段门禁。

本次架构认可不等于上述exact接口已经完成或批准。在这些问题完成exact design、作者自检、独立critic与对应用户认可前，H6 source、AIDL cutover、Diagnose v2、AVD和真机保持`NOT_RUN`。
