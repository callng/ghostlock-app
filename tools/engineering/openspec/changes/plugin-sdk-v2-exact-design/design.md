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

<a id="replacement-exact-contracts"></a>

## 8. Replacement exact contracts：设计边界

本批只冻结SDK业务合同及H3–H5迁移闭包。它不冻结H6的AIDL值模型、Transport超时、Payload/Finish编排或RunAttempt数据库形状；这些仍由后继H6 exact design回答。这里仅保留`ConsumerLaunch`作为后继输入，不在当前SDK预造H6 controller或第二套运行器。

本次按CDA **EVOLUTION**处理。已核实当前App production没有v2 caller，只有Android ClassLoader instrumentation test；production仍走`diagnostic-v1`。因此最小安全迁移是一次破坏式替换未发布v2业务API，同时保留已工作的Plugin/Module/Extension/Service/Operation底座；双API、临时adapter或重写整个插件loader都没有真实消费者依据。跨进程Transport能力仍未知于本批实现，保持后继可逆决策而不提前冻结。

角色采用IntelliJ式“descriptor + extension point + contribution”，不再给每个业务名词建立Host分派器：

- **Tool没有core bean**。公开算法就是`ghostlock.operationSurface`；需要可发现目录时另贡献`ghostlock.extractionCatalog`。没有目录的编译器/工具链只发布Operation。
- **Middleware没有全局core bean**。Consumer在自己的module声明一个或多个普通typed extension point，并在Consumer bean中列出这些point。Provider插件依赖Consumer的contract module，直接向该point贡献实现；其角色由这条贡献关系确定。
- **Consumer有`ghostlock.consumer` core bean**，因为Host必须列出任务入口、打开Compose session并校验root Operation。
- **configuration type与repository合并为`ghostlock.configurationRepository` core bean**。一个type只有一个owner和一个repository；不再并存Host `ConfigurationType` serializer与plugin repository两份权威。

因此“Tool/Middleware/Consumer”是调用拓扑，不是安装时互斥枚举。一个逻辑Plugin或Content Module可以同时贡献多个角色；ZIP边界不改变registry调用规则。

## 9. 精确manifest bean

### 9.1 Host core points

| point | `implementationClass` | core properties | cardinality/约束 |
| --- | --- | --- | --- |
| `ghostlock.consumer` | `ConsumerUiFactory` | `rootOperation: OperationRef`、`operationSurfaceIds: List<OperationSurfaceId>`、`middlewarePointIds: List<String>` | 每个extension一个任务入口；root必须属于列出的surface；point必须由同一Consumer module声明 |
| `ghostlock.configurationRepository` | `ConfigurationRepositoryFactory` | `documentClass: String`、可选`editorFactoryClass: String` | extension id就是type local id；完整type id为`(ownerPluginId, extensionId)`；每个type唯一；editor必须同module所有 |
| `ghostlock.extractionCatalog` | `ExtractionCatalog` | 无重复字段 | 可选；每项的Operation、输入/输出type在admission交叉验证 |
| `ghostlock.configurationResource` | 无运行类 | `configurationTypeId`、`resourceId`、`displayNameKey` | package bytes只读投影到对应repository |
| `ghostlock.artifactResource` | 无运行类 | 保留现有字段 | 继续由Artifact store投影 |
| `ghostlock.operationSurface` | KSP生成dispatcher | 保留现有精确字段 | 继续沿用H2.5/H5 admission |

删除`ghostlock.backend`、`ghostlock.preparationTool`、旧`ghostlock.extractor`、`ghostlock.customExecutor`、`ghostlock.configurationType`、`ghostlock.configurationImporter`与`ghostlock.configurationExporter`。导入、导出、CRUD、编辑和bytes转换都是repository的方法；Custom只是一个`ghostlock.consumer`贡献。

`ConsumerBean`不列Middleware实现，也不复制parent/provider依赖。其`middlewarePointIds`只是声明“这些普通EP属于本任务可嵌入区域”；真实兼容性由module dependency、point interface和extension admission共同证明。贡献者不依赖该Consumer contract module、实现类不满足point interface或point不在bean列表时，Host不得将其交给该Consumer UI。

### 9.2 Consumer-owned Middleware point

Consumer contract module声明普通EP，例如：

```kotlin
val PROFILE_SOURCE_POINT = ExtensionPointName(
    "dev.ghostlock.cve43499.profileSource",
    ProfileSource::class.java,
)
```

`ProfileSource`继承SDK的`MiddlewareUiExtension`，其request/result方法由43499 contract module定义；SDK不强迫所有Middleware使用一个`Any`/`PluginValue`/通用流水线接口。Provider贡献标准`ExtensionModel(point, id, implementationClass, properties, order)`。这样43499 Provider不能串入98260，同时Provider仍可通过正式Operation调用通用Extractor Tool。

Consumer bean列出的Middleware point是**session extension point**：沿用普通EP的descriptor、dependency、interface identity和order admission，但不进入普通`ExtensionArea`实例缓存。`PluginContext.extensions.extensions(point)`对这类point明确拒绝并指向`ConsumerMiddlewareArea`，Host内部descriptor view只返回exact entry、不构造实现。唯一构造入口是`ConsumerMiddlewareArea.open()`：它按exact contribution在父Consumer的UI_SESSION scope内构造一个`MiddlewareUiExtension`并登记为子session。因此同一declaration不存在PluginSet singleton与UI child两份实例权威。

实现类由provider自己的session-scoped`PluginContext`构造；Consumer只通过共享contract interface看到它。接口类必须由Consumer contract module的loader定义，Provider loader只能通过required dependency解析该同一个`Class`，不得打包私有副本。

## 10. Runtime API精确形状

以下为source批的公开形状；命名可在实现时仅作不改变语义的Kotlin惯例微调，不得重新引入旧owner：

```kotlin
interface ConfigurationDocument

fun interface ConsumerUiFactory {
    fun create(context: ConsumerUiContext): ConsumerUiSession
}

interface ConsumerUiSession : AutoCloseable {
    @Composable fun Content()
    suspend fun buildLaunch(): ConsumerLaunchResult
}

interface MiddlewareUiExtension : AutoCloseable {
    @Composable fun Content()
}

sealed interface ConsumerLaunchResult {
    data class Ready(val launch: ConsumerLaunch) : ConsumerLaunchResult
    data class Blocked(val code: String, val message: String) : ConsumerLaunchResult
    data object Cancelled : ConsumerLaunchResult
}

data class ConsumerLaunch(
    val rootCall: OperationCall,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
    val executionDomain: ExecutionDomain,
    val targetFingerprint: TargetFingerprint?,
)

interface ConsumerUiContext : PluginUiContext {
    val repositories: ConfigurationRepositories
    val artifacts: ArtifactManager
    val operations: OperationExecutor
    val middleware: ConsumerMiddlewareArea
}

interface OperationExecutor {
    suspend fun <Q : Any, R : Any> execute(
        client: OperationClient<Q, R>,
        invocation: OperationInvocation<Q>,
    ): TypedOperationResult<R>
}

data class OperationInvocation<Q : Any>(
    val request: Q,
    val executionDomain: ExecutionDomain,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
)

interface OperationClient<Q : Any, R : Any> {
    val descriptor: OperationDescriptor
    fun encode(request: Q): EncodedOperationRequest
    fun decode(result: OperationCallResult): TypedOperationResult<R>
}

sealed interface ConfigurationProductionResult<out T : ConfigurationDocument> {
    data class Complete<T : ConfigurationDocument>(val document: T, val issues: List<ConfigurationIssue>) : ConfigurationProductionResult<T>
    data class Partial<T : ConfigurationDocument>(val document: T?, val issues: List<ConfigurationIssue>) : ConfigurationProductionResult<T>
    data class Failed(val code: String, val message: String) : ConfigurationProductionResult<Nothing>
    data object Cancelled : ConfigurationProductionResult<Nothing>
}
```

`ConsumerLaunch.rootCall.ref`必须等于Consumer bean的`rootOperation`；其domain必须同时被root Operation和当前平台支持。`buildLaunch()`只形成冻结输入候选，不执行攻击、不触发Payload、不创建Transport。

`ConsumerMiddlewareArea`只做三件事：按当前Consumer bean列出的point返回有序typed entry；按exact ref在父UI_SESSION下构造该entry的`MiddlewareUiExtension`；登记/关闭子session。其公共形状是`entries(point): List<MiddlewareEntry<T>>`与`open(entry): MiddlewareHandle<T>`，其中`T : MiddlewareUiExtension`。Handle暴露typed `extension`及Host包装的Composable `Content()`，由包装层登记attachment；Host验证point、exact owner与Class identity。它不选择Provider、不解释request/result、不排列Compose，也不自动串联Tool。父Consumer关闭顺序固定为：detach全部Composition；停止/等待/关闭OperationExecutor children；关闭全部Middleware handle/实例；关闭Consumer session；关闭UI_SESSION services；最后释放PluginSet generation。

Consumer/Middleware session自己持有Compose/StateFlow presentation state；`PluginUiContext`继续提供navigation，`PluginContext`继续提供messages/log sink，Host另提供无控制语义的可复用日志Composable。当前SDK没有pending decision、Transport、terminal或跨进程controller；H6确定真实消费者、correlation、timeout/fallback和生命周期后再正常扩展SDK。插件setting继续通过`PluginStateComponent<T>`；CPU、尝试次数等执行选项属于Consumer/Middleware setting或launch request，不写入configuration文件，除非对应配置格式本身明确包含该字段。

`ConfigurationProductionResult`只是统一完成度/提交门槛，不是旧Preparation runner。Consumer-owned Middleware contract可以返回它或定义更窄的领域结果；只有`Complete`可进入READY commit，带warning的Complete先确认，`Partial`至多提交DRAFT，`Failed/Cancelled`零发布。

`OperationExecutor`是父Consumer UI_SESSION拥有的有限调用入口，不是新的Tool/Preparation框架。其closure只能从该页面已经持有的exact PluginSet generation裁剪，不得重新读取installed selection或绑定新generation。每次`execute`冻结明确列出的refs、登记一个唯一child RUN_SESSION、等待唯一结果并逆序关闭；允许多个相互独立的并发调用。

调用者协程取消只stop/await/close自己的child。父UI session开始关闭时executor原子停止接收新调用，对全部in-flight child请求stop并等待其terminal/cleanup，再关闭Middleware handle、Consumer session、UI_SESSION services并释放PluginSet generation。native忽略stop时不得假装closed或释放loader；session保持Closing/UNKNOWN并继续持有generation，后继H6只有在定义进程终止语义后才能缩短该等待。child cleanup failure聚合为UNKNOWN并继续关闭其他child；close后调用稳定拒绝。

KSP为每个Operation同时生成destination dispatcher和source-side `OperationClient<Q,R>`。Client绑定完整OperationRef/request/success descriptor，编码request并在**发起页面的contract loader**中把`OperationValue`解码为`R`；Middleware不手写value codec。若Operation输出Configuration Document，该class必须同时实现`ConfigurationDocument`、满足现有Operation DTO algebra（包括`@Serializable`及支持字段），并由共享contract module定义，使Tool、Provider与repository看到同一个`Class`。malformed value、错误plugin/module owner或success type在进入repository前返回typed failure。Custom的动态脚本路径仍使用OperationValue，但不能成为typed Middleware的旁路实现。

OperationExecutor不解释业务结果、不发布Document、不保存配置，也不拥有Tool UI。Middleware可以把它放进自己的Consumer-specific request/context后调用Extractor/编译器Operation；Custom在攻击run内仍直接使用同一OperationRegistry。

配置管理页面需要结构化编辑时，由repository bean的可选`editorFactoryClass`提供：

```kotlin
fun interface ConfigurationEditorFactory<T : ConfigurationDocument> {
    fun create(context: ConfigurationEditorContext<T>): ConfigurationEditorSession<T>
}

interface ConfigurationEditorSession<T : ConfigurationDocument> : AutoCloseable {
    @Composable fun Content()
    suspend fun document(): T
}
```

Host只托管Composition、精确ref、repository和保存动作；字段、校验提示与布局全部属于type owner。Editor提交仍调用同一repository `update/fork`，不直接写storage。

## 11. Configuration repository与Host storage primitives

### 11.1 单一语义owner

```kotlin
interface ConfigurationRepositoryFactory<T : ConfigurationDocument> {
    val typeId: ConfigurationTypeId
    val documentClass: KClass<T>
    fun createRepository(context: ConfigurationRepositoryContext): ConfigurationRepository<T>
    fun createRunDecoder(context: ConfigurationRunDecodeContext): ConfigurationRunDecoder<T>
}

interface ConfigurationRepository<T : ConfigurationDocument> : AutoCloseable {
    val typeId: ConfigurationTypeId
    val documentClass: KClass<T>
    fun observe(query: ConfigurationQuery = ConfigurationQuery.All): Flow<List<ConfigurationRecord>>
    suspend fun read(ref: ConfigurationRef<T>): T
    suspend fun create(request: ConfigurationCreate<T>): ConfigurationCommitResult<T>
    suspend fun update(request: ConfigurationUpdate<T>): ConfigurationCommitResult<T>
    suspend fun fork(ref: ConfigurationRef<T>): ConfigurationCommitResult<T>
    suspend fun delete(ref: ConfigurationRef<T>): ConfigurationDeleteResult
    suspend fun import(source: ConfigurationImportSource): ConfigurationImportResult<T>
    suspend fun export(ref: ConfigurationRef<T>, sink: ConfigurationExportSink): ConfigurationExportResult
    suspend fun resolve(request: ConfigurationSelectionRequest): ConfigurationSelectionResult<T>
    suspend fun setPreferred(request: ConfigurationPreferenceUpdate<T>): ConfigurationPreferenceResult<T>
    fun decode(snapshot: FrozenConfigurationSnapshot): T
    fun encode(document: T, sink: ConfigurationBytesSink): ConfigurationEncodingResult
}

interface ConfigurationRunDecoder<T : ConfigurationDocument> : AutoCloseable {
    val typeId: ConfigurationTypeId
    val documentClass: KClass<T>
    fun decode(snapshot: FrozenConfigurationSnapshot): T
}
```

`ConfigurationDocument`仅是运行期类型标记；也允许后续用等价注解替换标记，但Host不得要求Java原生序列化、反射字段扫描、generated serializer或`StorageCodec<T>`。Repository内部可以自由使用kotlinx.serialization、自写parser或native库。Host从不持久化Document对象引用，也不理解字段。

`decode/encode`是同一repository贡献的能力而非独立codec插件。普通`read/create/update`复用repository的转换逻辑；run destination则由**同一个factory class**创建窄`ConfigurationRunDecoder`投影。实现必须用同一转换语义，round-trip测试是fitness function；Host可以调用它们以提供无感对象API，但执行代码始终属于repository插件。

`ConfigurationRunDecodeContext`只含exact repository identity、run-scoped `PluginContext`、统一日志和冻结输入描述；不含live storage/catalog、picker、CRUD、ArtifactManager或任意Host path。destination从冻结manifest/closure重新admit factory，在它自己的loader中构造RUN_SESSION decoder。所有ref/type/revision/digest、factory owner和document `Class`匹配必须在Operation service构造前完成，否则拒绝整个run。

`RunResources`保留ref/digest/type guard，但把当前`configuration(ref, ConfigurationType)`改为`configuration(ref, runDecoder)`。RUN_SESSION admission先根据generated request guard列出的每个ConfigurationRef及expected Document type构造exact decoder、校验冻结bytes并**预解码**到run-owned cache；全部成功后才构造Operation service/dispatcher。之后`RunResources.configuration()`只从该cache返回typed Document，不查询live catalog。mismatch或decode异常因此在service/native构造前成为typed run failure；decoder用native时仍只能从run `PluginPaths`取得声明路径。RUN_SESSION关闭时先关闭Operation service/dispatcher，再关闭decoder；decoder close failure进入cleanup UNKNOWN但不跳过其他owner。

`ConfigurationRepositoryContext`提供：

- exact plugin/module/repository identity和`PluginContext`；
- `ConfigurationStorage`：受控read handle、staging writer、metadata transaction、atomic publish、package-resource reader、digest和corruption isolation；
- picker/export sink、ArtifactManager、时钟和统一日志；
- 仅本type namespace的catalog view。

Host primitive不提供业务CRUD方法。Repository决定何时create/update/delete/import/export、如何验证、如何生成bytes、如何迁移metadata；Host只保证路径不越界、staging未提交不可见、一次transaction同时发布bytes+common envelope、CAS revision、fsync/atomic rename和失败回收。

### 11.2 bytes、Document与revision

- 每个record revision的内容authority是一份不可变bytes对象；`ConfigurationRef`至少包含type、record id、revision和digest。
- `read()`每次从指定revision bytes解码成新的typed Document；Document只在同一PluginSet/loader内传递，不能作为数据库值或跨进程参数。
- 用户导入成功时，未编辑的revision保留exact input bytes。结构化编辑、Middleware产出或fork由Repository重新序列化为新revision；旧revision仍可导出/比较，直到其retention允许回收。
- package record的bytes留在sealed plugin root，catalog只存projection；它只读且随插件版本exact identity可用。编辑package record必须fork为Host-owned record。
- data-only插件、用户导入、Middleware产出和编辑fork经同一Repository查询，不另建“配置管理插件”。卸载data-only插件只使其projection unavailable；Host-owned records不随代码插件卸载删除。

`TargetFingerprint`是`(scheme, value)`两个稳定字符串的不可解释值；exact equality必须同时相等。生成规则由type/Consumer contract拥有，Host只比较和索引，不从设备字段猜测兼容。

Common envelope只保存跨插件必须一致的字段：type/ref、revision/digest、origin、display name、availability、`READY|DRAFT`、exact target fingerprint、created/updated时间和selection标记。插件特有metadata由repository写入其namespaced metadata区；Host不据此解释配置。

### 11.3 commit和失败

`ConfigurationCommitResult`只有：

- `Committed(ref, issues)`：bytes、envelope与selection CAS均已原子可见；
- `RevisionConflict(current)`：零发布；
- `Rejected(issues)`：零发布；
- `Failed(code, message)`：staging回收、零发布。

Middleware不得把Document直接塞给Host catalog。完整结果调用repository `create()`；recoverable partial只能以`DRAFT`提交；total failure不调用repository。warning确认发生在commit前，用户拒绝即零发布。Repository抛出异常等同`Failed`，不得留下正常record。

## 12. Selection精确语义

```kotlin
sealed interface ConfigurationSelectionRequest {
    data class Pinned(val ref: ConfigurationRef<*>) : ConfigurationSelectionRequest
    data class Auto(val target: TargetFingerprint) : ConfigurationSelectionRequest
}

sealed interface ConfigurationSelectionResult<out T : ConfigurationDocument> {
    data class Selected<T : ConfigurationDocument>(val ref: ConfigurationRef<T>) : ConfigurationSelectionResult<T>
    data class NeedsChoice<T : ConfigurationDocument>(val candidates: List<ConfigurationRef<T>>) : ConfigurationSelectionResult<T>
    data object NoCandidate : ConfigurationSelectionResult<Nothing>
    data class Blocked(val code: String, val message: String) : ConfigurationSelectionResult<Nothing>
}
```

`PINNED`只校验exact ref的type、revision、digest和availability；任一不符返回`Blocked`，不得查询替代项。

`setPreferred`以`(type, exact target fingerprint)`为selection key并要求expected revision；一次transaction至多保留一个preferred ref，也可以显式清空。冲突返回当前selection且零修改。PINNED ref/run mode属于Consumer setting或launch request，不借preferred字段伪装；preferred只影响AUTO。

`AUTO`只考虑`READY`、available、同type、exact target fingerprint的record。Repository按以下公共tuple降序排列：

1. 当前唯一`preferred`；
2. 同target最后一次durable legal success时间；
3. `VERIFIED`高于`UNVERIFIED`；
4. revision更新时间；
5. record id只用于稳定显示，不用来偷偷决定语义平局。

前四项仍完全相同则返回`NeedsChoice`；没有候选返回`NoCandidate`。Consumer随后只通过自己的`ConsumerMiddlewareArea`查询、展示并嵌入已声明point的兼容Middleware；Repository和Host都不对全局Provider猜测或返回另一Consumer的贡献。

只有同一exact target的durable legal terminal可以事务性更新last-success/preferred。`STARTED`无terminal、panic、reboot、worker/process death保持`ABRUPT_END_UNKNOWN`，不降低verification、不自动重试、不删除record。

## 13. Extractor与Custom

`ExtractionCatalog`是只读贡献：

```kotlin
interface ExtractionCatalog {
    val entries: List<ExtractionEntry>
}

data class ExtractionEntry(
    val contentId: String,
    val algorithmId: String,
    val inputTypes: List<PluginTypeId>,
    val outputConfigurationType: ConfigurationTypeId,
    val operation: OperationRef,
)
```

admission要求catalog class属于声明module，entry id在该catalog内唯一，Operation属于同一插件已admit surface，request/success类型与entry一致，输出repository在dependency closure可见。对typed Middleware，KSP生成的source client及其request/result owner也必须在Consumer固定generation内可见；不同source/destination loader的round-trip是准入测试。Catalog仅公开目录，不复制算法；Middleware和Custom都到达同一个OperationRegistry/dispatcher，前者使用typed client，后者使用受同一descriptor约束的dynamic value路径。

Custom插件仍贡献普通Consumer UI和root Operation。脚本解释器可在其RUN_SESSION service中把Lua/JavaScript/WebUI动作映射到当前冻结的OperationRegistry；底层NativeBinding/JNA函数只有显式标为Operation后才能调用。没有reflection扫描、脚本专用binding或Host native后门。

## 14. Loader、scope与失败隔离

- repository factory属于其声明module；它在主Host PLUGIN scope构造具有storage/catalog能力的repository，在run destination以同一贡献身份构造只有frozen decode能力的RUN_SESSION decoder。两种context不可互换，均不得泄漏Document或Class到下一generation。
- Consumer factory由exact extension identity打开；Consumer/Middleware UI对象属于一个UI_SESSION。已打开页面在更新安装后继续使用旧PluginSet，关闭后才允许新generation回收。
- `ServiceScope.PREPARATION_SESSION`随整套Preparation API删除；Middleware不获得一套平行执行scope，UI使用父`UI_SESSION`，算法执行使用普通`RUN_SESSION` Operation。
- Operation implementation和native binding仍是RUN_SESSION；同一run内Custom/Consumer调用同一实例。PluginPaths只返回声明module的verified native path。
- required module的consumer/repository/contract admission失败使依赖闭包不可用；optional module失败整fragment隔离。Repository不可用时，依赖该type的Consumer不进入任务列表，不能用空manager继续。
- Compose、Middleware或repository异常以exact plugin/module/extension/type记录到统一日志。关闭顺序中的异常聚合报告，但不得跳过剩余owner关闭。

## 15. H3–H5原子迁移闭包

source实施必须在一个可构建批次内完成下列闭包，不保留adapter、typealias或双point：

| 当前事实 | replacement |
| --- | --- |
| `BackendExtensionBeanModel` / `CustomExecutorBeanModel` | `ConsumerExtensionBeanModel`；Custom fixture改为Consumer |
| `PreparationToolBeanModel` / `ExtractorBeanModel` | consumer-owned typed EP + optional `ExtractionCatalogBeanModel` |
| `ConfigurationTypeBeanModel` + importer/exporter beans | 唯一`ConfigurationRepositoryBeanModel` |
| `BackendUi*` / `CustomUi*` /两种draft | `ConsumerUi*` + `ConsumerLaunchResult` |
| `PluginUiContext.configurations/preparations` | `repositories/middleware/controller`；Artifact保留 |
| `ConfigurationManagerImpl` generated serializer/typed JSON | repository admission + Host `ConfigurationStorage` primitives |
| `PreparationRunner` / `PreparationManager` | 删除；具体Middleware通过consumer contract调用Tool并提交repository |
| `FrozenRunResources.configuration()` Host反序列化 | freeze authoritative bytes；destination由同一repository factory的RUN_SESSION decoder解码，H6再冻结跨进程carrier |
| manifest schema、semantic validator、core point常量 | 同批替换并拒绝旧point |
| cached ordinary Extension instance用于UI | `ConsumerMiddlewareArea`按exact contribution在父`UI_SESSION`重建并跟踪`MiddlewareUiExtension` |
| API dumps、KSP fixtures、testkit、sample manifests、Host tests | 同批更新到replacement；不保留旧ABI测试 |

`ArtifactManager`、Operation KSP/dispatcher、ExtensionArea、ServiceContainer、PluginState、MessageRegistry、module loaders和PluginSet lease原样复用，除非实现新合同所需的最小签名变化。Android AIDL、production Diagnose、Payload/Finish与Transport不在这个source批偷跑。

## 16. 分阶段验证与批准边界

### SDK source批

- schema/admission正反例：新core bean、consumer-owned session point、普通ExtensionArea lookup零构造拒绝、contract loader、旧point拒绝；
- ABI dump：只出现replacement接口；
- KSP/operation test：Extractor catalog和Custom均到达同一dispatcher；
- typed Operation client test：不同source/destination loader下request/result round-trip，malformed/owner/success-type mismatch在repository前拒绝；
- repository test：exact-byte import、decode新对象、create/update/fork/delete、CAS冲突、package projection、uninstall retention、draft和零发布失败；主repository与destination decoder对同bytes round-trip一致，run context无法取得live storage/catalog/picker；
- UI test：Consumer嵌入Middleware、exact identity、Composition detach和子session关闭顺序；
- executor test：只裁剪父generation、update期间不重绑、并发execute、caller cancel、UI close race、native不响应保留generation及cleanup failure；
- Host integration：无repository时Consumer隔离，AUTO/PINNED四分支，固定PluginSet更新不重绑。

### 后继H6批

H6另行精确定义Frozen run、Payload/Finish、RunAttempt、RunTransport的值模型、single-terminal、UI decision timeout/fallback、Android PFD/AIDL carrier和Desktop HOST实现；随后才允许AVD和真机门禁。SDK设计批准不等于这些后继合同或production source获批。

本文件完成作者自检、独立critic和用户认可后，只开放上述SDK source批；H6 source、AIDL cutover、Diagnose v2、AVD和真机继续`NOT_RUN`。
