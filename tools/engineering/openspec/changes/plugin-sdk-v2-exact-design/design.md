# SDK-v2 exact design：IntelliJ-style descriptor、extensions、services与state

## 0. Authority

本设计展开[决策06](../plugin-architecture/design.md#p-backend-x-002-decision-06)，并随该决策于2026-11-26获用户明确认可。§12.2第4批实施后，`schemas/plugin-package-v2.schema.json`已切换为本设计的canonical schema/source，原target草案文件随切换删除；不做旧v2兼容adapter，也不以批准记录冒充尚未实施的Host或真实插件能力。

本设计只采用IntelliJ式Plugin/Content Module/Dependency/Extension Point/Extension/Service/Persistent State，并给出GhostLock真实consumer所需的最小公开合同；不恢复facet、grant、通用capability、Object Store或全局generation。

## 1. Published modules

```text
:plugin:api       JVM: descriptor identity, extension/service/runtime/config and Kotlin suspend operation contracts
:plugin:ui-api    KMP Compose: plugin UI, state, i18n and UI-facing manager contracts
:plugin:core      KMP: descriptor/schema/parser/dependency/module model
:plugin:operation-ksp JVM/KSP: annotated operation validation, descriptor/dispatcher/extension generation
:plugin:testkit   descriptor/loader/extension/service/state/package/run fixtures
```

平台ClassLoader只发布Java/Kotlin、Compose runtime和上述SDK。Backend/Provider之间共享的configuration value与point interface属于Backend插件的contract module，不进入Host。

## 2. Descriptor, module and dependency

### 2.1 Plugin and version

Plugin identity为`plugin.id + plugin.versionCode + target`；`versionName`只展示。Host API range使用`major/minMinor/maxMinor`；插件依赖使用独立的`minVersionCode/maxVersionCode`，两端均为inclusive，缺少max表示无上限。Resolver只比较整数`versionCode`，不解析`versionName`。

### 2.2 Full descriptor fragments

Descriptor顶层只有format、plugin、target、hostApi、files、`main`和`content[]`。main与每个content module都是完整fragment，拥有自己的：

- dependencies和target条件；
- code roots；
- extension points与extensions；
- services与persistent state components；
- native libraries、resources和i18n bundles。

所有声明天然属于包含它的module，不使用散落的可选`moduleId`。main固定`REQUIRED`；content首版只有`REQUIRED|OPTIONAL`，删除没有真实consumer的on-demand。

Resolver先解析main及其required闭包；任一缺失/不兼容/cycle使Plugin不可用。REQUIRED content module同理属于插件必需闭包。OPTIONAL module只有在target匹配且其全部plugin/module dependencies满足时整体加载，否则整个fragment不注册、其class也不解析。可选集成必须放OPTIONAL module，不允许main声明“可选依赖但贡献仍常驻”。

只有loaded module的全部声明进入ExtensionArea/ServiceContainer/StateStore/native/resource/i18n registry。依赖图同时决定class visibility与稳定的dependency-first顺序；SDK/platform classes始终platform-first，同一point/service contract class只由owner module loader定义一次。

### 2.3 Semantic validation

Schema负责形状，core semantic validator负责：

- plugin/module/point/extension/state/resource/logical native id唯一，version range的max不得小于min；
- main与content module id不重复；
- required closure、versionCode范围、target、cycle和reverse dependents；
- 所有payload文件都出现在file hash table且无越界路径；
- extension point存在且bean properties符合point owner注册的bean schema；
- implementation class来自声明module loader并实现point/service公开接口；
- 每个Backend至少引用一个同PluginSet可解析的operation surface；每个Extractor catalog中的algorithm都携带完整surface/operation identity，引用Extractor bean绑定的surface，且operation结果类型完全等于content configuration type的value class；
- generated operation descriptor、annotated interface、RUN_SESSION service和dispatcher的surface/operation/type identity完全一致；
- state/value class有同ClassLoader中的`@Serializable` generated serializer；
- code-bearing Android roots在安装commit前封存只读。

## 3. ClassLoader and construction

Android只接受已验证、只读的DEX/JAR code roots并以`DexClassLoader`建立module loader；Desktop使用可关闭的隔离JVM loader。更新永不覆盖已装载文件。

代码extension、service、state component、UI factory、Custom runtime entry和preparation entry都必须有一个public constructor `(PluginContext)`。Host不做任意constructor injection。Backend运行不再构造第二个runtime entry；它解析primary operation的RUN_SESSION service。Bean extension由point owner的公开bean class解析，不实例化插件私有类。

```java
public interface PluginContext {
    PluginIdentity plugin();
    ModuleIdentity module();
    ExtensionArea extensions();
    ServiceContainer services();
    PluginPaths paths();
    PluginMessages messages();
    PluginLogSink logs();
}
public interface ExtensionArea {
    <T> java.util.List<T> extensions(ExtensionPointName<T> point);
}
public interface ServiceContainer {
    <T> T service(ServiceKey<T> key);
}
public enum ServiceScope {
    HOST, PLUGIN, UI_SESSION, PREPARATION_SESSION, RUN_SESSION
}
```

每个scope按声明顺序懒实例化、逆序close `AutoCloseable`。constructor或首次调用异常映射为`PluginFailure(plugin,module,extension/service,phase,cause)`：失败的optional contribution被隔离；required service/extension使其consumer不可用，不把异常跨进程裸抛。

## 4. Core extension point beans

通用extension JSON保留point-specific `properties`；以下Host core point公开精确bean schema，semantic validator据此拒绝未知/缺失字段。

```kotlin
data class BackendExtensionBean(
    val uiFactoryClass: String,
    val operationSurfaceIds: List<OperationSurfaceId>,
    val primaryRunOperation: OperationRef,
)
data class PreparationToolBean(
    val entryClass: String,
    val requestClass: String,
    val reportClass: String?,
)
data class ExtractorBean(
    val catalogClass: String,
    val preparationToolExtensionId: String,
    val operationSurfaceId: OperationSurfaceId,
)
data class ConfigurationImporterBean(
    val configurationTypeId: ConfigurationTypeId,
)
data class ConfigurationExporterBean(
    val configurationTypeId: ConfigurationTypeId,
)
data class CustomExecutorBean(
    val uiFactoryClass: String,
    val runtimeEntryClass: String,
)
data class OperationSurfaceBean(
    val surfaceId: OperationSurfaceId,
    val serviceInterface: String,
    val requestEncoderClass: String,
    val dispatcherClass: String,
    val descriptorResource: String,
)
```

`ghostlock.configurationType`是interface point，使用extension顶层`implementationClass`实现`ConfigurationType<*>`。Importer/Exporter同样用顶层`implementationClass`实现对应接口，bean properties只携带configurationTypeId。Backend/Preparation/Extractor/Custom/OperationSurface是bean points，其具体多个class只出现在上列properties并禁止再填顶层`implementationClass`，避免双重class authority。Backend的`operationSurfaceIds`不能为空，`primaryRunOperation`必须属于其中一个surface；它是正常Host运行与Custom调用共同使用的唯一完整攻击入口，不再声明插件自定义runtimeEntryClass。Extractor bean把公开目录、正常Preparation入口和同算法的动态surface绑定为一项可验证声明。

Backend-owned Provider points自行发布bean/interface；例如43499 contract module发布Provider bean及`Profile43499` value class。Provider/Importer/Exporter/Extractor required-depend on该contract，Backend不反向依赖Provider实现。

## 5. Persistent state and Compose UI

```kotlin
interface PluginStateComponent<T : Any> {
    val state: StateFlow<T>
    fun getState(): T
    fun validate(state: T): List<StateIssue>
    fun loadState(state: T)
}
data class StateIssue(val code: String, val message: String)
interface BackendUiFactory {
    fun create(context: BackendUiContext): BackendUiSession
}
interface BackendUiSession : AutoCloseable {
    @Composable fun Content()
    suspend fun buildRunDraft(): BackendRunDraft
}
data class BackendRunDraft(
    val typedInput: Any,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
)
data class ExecutionDomainOption(
    val domain: ExecutionDomain,
    val available: Boolean,
    val unavailableReasonKey: String?,
)
interface BackendExecutionDomainController {
    val options: StateFlow<List<ExecutionDomainOption>>
    val selected: StateFlow<ExecutionDomain?>
    fun select(domain: ExecutionDomain): Boolean
}
interface PluginUiContext {
    val plugin: PluginContext
    val extension: ExactExtensionRef
    val configurations: ConfigurationManager
    val artifacts: ArtifactManager
    val navigation: PluginNavigation
}
interface BackendUiContext : PluginUiContext {
    val executionDomain: BackendExecutionDomainController
}
interface PluginNavigation {
    fun open(route: String)
    fun back(): Boolean
}
```

State class在module fragment声明并以`@Serializable`标注。Host从同module ClassLoader取得compiler-generated `KSerializer`，用namespaced JSON原子保存；插件不写codec。State component属于PLUGIN scope，Host在专用串行state dispatcher上调用`loadState`并完成validation后才向UI/service暴露，随后收集`StateFlow`并串行保存最新合法值；插件UI通过自己的typed methods改变state。serializer缺失、load/validation失败或文件损坏只禁用该state component并显示默认恢复，不伪造成功。

UI_SESSION在Host Compose主线程创建；`Content`只在Compose UI线程调用；`buildRunDraft`在Host UI coroutine调用并允许挂起。Backend从自身typed state、所选Provider、ConfigurationRef和ArtifactRef构造`typedInput`；执行域不是draft的第二权威。Host为每个Backend UI session创建唯一`BackendExecutionDomainController`，options列出primary operation声明的domain及当前平台可用标记，可选择集合才是二者交集；插件的Compose只渲染该controller并调用`select`，不复制选中值。Backend primary request固定为non-null PluginDto OperationType；Host使用generated converter/serializer编码为OperationValue并冻结其引用，不解释字段。UI session关闭后逆序close，不把Compose对象传给RunHost。

Host要求`typedInput`的完整PluginTypeId等于primary request PluginDto id且request非nullable；operation Completed value同理必须匹配完整success OperationType。类型或serializer不匹配在transport前或dispatcher返回处形成PluginFailure，不能冒充Backend成功。

Host core、builtin和external plugin通过同一`PluginMessages`/MessageRegistry读取namespaced UTF-8 `.properties` bundles；locale是observable state。首次production consumer前把尚未发布的i18n manifest声明精确收口为`namespace + canonical BCP-47 locale + path`，同一namespace必须有一个`und` default，`namespace+locale`唯一；解析按exact tag → language-only → `und`。不保留原`namespace+path`二字段别名。Android XML resource id不是插件合同。

## 6. Configuration contracts

```kotlin
data class ConfigurationTypeId(val ownerPluginId: String, val localId: String)
data class ConfigurationRecordId(val value: String)
data class ExactExtensionRef(
    val plugin: PluginIdentity,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
)
data class StableExtensionRef(
    val pluginId: String,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
)
data class PluginResourceRef(
    val plugin: PluginIdentity,
    val moduleId: String,
    val resourceId: String,
)
sealed interface ConfigurationOrigin {
    data class Package(val resource: PluginResourceRef) : ConfigurationOrigin
    data class UserImport(val importer: ExactExtensionRef?) : ConfigurationOrigin
    data class Preparation(val tool: ExactExtensionRef) : ConfigurationOrigin
    data class UserFork(val source: ConfigurationRecordId) : ConfigurationOrigin
    data class UserCreated(val owner: ExactExtensionRef?) : ConfigurationOrigin
}
data class ConfigurationRef<T : Any>(
    val recordId: ConfigurationRecordId,
    val typeId: ConfigurationTypeId,
    val payloadDigest: String,
)
data class ConfigurationSelectionKey(val backend: StableExtensionRef, val slotId: String)
data class ConfigurationSelection(
    val key: ConfigurationSelectionKey,
    val ref: ConfigurationRef<*>?,
    val revision: Long,
)
data class ConfigurationRecord<T : Any>(
    val ref: ConfigurationRef<T>,
    val origin: ConfigurationOrigin,
    val displayName: String,
    val available: Boolean,
)
data class ConfigurationSnapshot(
    val ref: ConfigurationRef<*>,
    val mediaType: String,
    val jsonBytes: ByteArray,
)
sealed interface DeleteResult {
    data object Deleted : DeleteResult
    data class Conflict(val reason: String) : DeleteResult
    data class Missing(val recordId: ConfigurationRecordId) : DeleteResult
}
sealed interface SelectResult {
    data class Selected(val selection: ConfigurationSelection) : SelectResult
    data class RevisionConflict(val current: ConfigurationSelection) : SelectResult
    data class Unavailable(val ref: ConfigurationRef<*>) : SelectResult
}
interface ConfigurationType<T : Any> {
    val id: ConfigurationTypeId
    val valueClass: KClass<T>
    fun validate(value: T): List<ConfigurationIssue>
}
data class ConfigurationIssue(val code: String, val message: String)
interface ConfigurationManager {
    fun <T : Any> observe(type: ConfigurationType<T>): Flow<List<ConfigurationRecord<T>>>
    suspend fun <T : Any> load(ref: ConfigurationRef<T>): T
    suspend fun <T : Any> save(
        type: ConfigurationType<T>, value: T, displayName: String
    ): ConfigurationRef<T>
    suspend fun <T : Any> fork(ref: ConfigurationRef<T>): ConfigurationRef<T>
    suspend fun delete(ref: ConfigurationRef<*>): DeleteResult
    suspend fun selection(key: ConfigurationSelectionKey): ConfigurationSelection
    suspend fun select(
        key: ConfigurationSelectionKey,
        expectedRevision: Long,
        ref: ConfigurationRef<*>?,
    ): SelectResult
    suspend fun snapshot(ref: ConfigurationRef<*>): ConfigurationSnapshot
}
```

Record metadata含type、origin、payload digest、display metadata和availability；JSON payload使用type module generated serializer。save先validate、临时写、flush、rename后才发布record。selection由ConfigurationManager单一管理，compare-revision避免Preparation/UI互相覆盖。

`ExactExtensionRef`用于审计、当前availability与冻结执行；`StableExtensionRef`只用于跨版本的用户选择意图或查询，不自行挑选版本。manager恢复stable选择时只在当前`PluginSet`中解析；零个或多个候选都保持missing/ambiguous，不能猜。package resource origin精确到plugin/module/resource；插件升级产生新的origin与record，不覆盖旧record。Importer/Preparation卸载或不在当前set时，既有record仍保留payload与exact origin，但availability按当前set变为false；用户fork不继承producer availability。

Package-origin identity包含plugin id/version/target/resource id，payload留在被PluginSet持有的只读安装目录，index可重建；同一API/query view并不要求物理位置相同。更新产生新record identity，不静默替换selection；卸载/disable后下一PluginSet将旧package record标为unavailable，selection显式变为missing，不能自动选择另一个profile。用户可fork成user-origin副本；user/import/preparation records不随插件payload卸载。活动run只使用已经物化并带digest的`ConfigurationSnapshot`，不依赖后续record availability。

```kotlin
interface ConfigurationImporter<T : Any> {
    val type: ConfigurationType<T>
    suspend fun import(input: ArtifactReader): ImportResult<T>
}
interface ConfigurationExporter<T : Any> {
    val type: ConfigurationType<T>
    suspend fun export(value: T, output: ArtifactWriter): ExportResult
}
sealed interface ImportResult<out T : Any> {
    data class Success<T : Any>(val value: T, val displayName: String) : ImportResult<T>
    data class Unsupported(val reason: String) : ImportResult<Nothing>
    data class Failed(val code: String, val message: String) : ImportResult<Nothing>
    data object Cancelled : ImportResult<Nothing>
}
sealed interface ExportResult {
    data class Success(val bytesWritten: Long) : ExportResult
    data class Failed(val code: String, val message: String) : ExportResult
    data object Cancelled : ExportResult
}
```

Importer只在Success时把value交给type validation与ConfigurationManager.save；Unsupported/Failed/Cancelled不创建record或改变selection。Exporter的普通ArtifactWriter只写调用方选择的外部目标；只有Success才保留完成输出，Failed/Cancelled关闭并丢弃未完成目标。

## 7. Artifact and preparation contracts

```kotlin
data class ArtifactRef(val id: String, val kind: String, val digest: String)
sealed interface ArtifactOrigin {
    data class Package(val resource: PluginResourceRef) : ArtifactOrigin
    data class UserImport(val importer: ExactExtensionRef?) : ArtifactOrigin
    data class Preparation(val tool: ExactExtensionRef) : ArtifactOrigin
    data class UserCreated(val owner: ExactExtensionRef?) : ArtifactOrigin
    data class Derived(val source: ArtifactRef, val producer: ExactExtensionRef) : ArtifactOrigin
}
data class ArtifactRecord(
    val ref: ArtifactRef,
    val origin: ArtifactOrigin,
    val available: Boolean,
)
interface ArtifactManager {
    suspend fun import(kind: String): ArtifactRef?
    suspend fun open(ref: ArtifactRef): ArtifactReader
    suspend fun export(ref: ArtifactRef): Boolean
    suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot
}
interface ArtifactReader : AutoCloseable {
    val size: Long
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}
interface ArtifactWriter : AutoCloseable {
    fun write(buffer: ByteArray, offset: Int, length: Int)
    fun finish(): Long
}
interface ReadablePayload {
    fun open(): ArtifactReader
}
data class ArtifactSnapshot(
    val ref: ArtifactRef,
    val mediaType: String,
    val size: Long,
    val digest: String,
    val source: ReadablePayload,
)
interface PreparationTool : AutoCloseable {
    fun execute(context: PreparationContext, request: Any): PreparationResult
    fun requestStop()
}
interface PreparationRequest {
    val configurationInputs: List<ConfigurationRef<*>>
    val artifactInputs: List<ArtifactRef>
}
data class PreparedConfiguration(
    val typeId: ConfigurationTypeId,
    val jsonBytes: ByteArray,
    val payloadDigest: String,
    val selectKey: ConfigurationSelectionKey?,
    val expectedSelectionRevision: Long?,
)
data class PreparationResult(
    val completion: PreparationCompletion,
    val configurations: List<PreparedConfiguration>,
    val artifacts: List<PreparedArtifact>,
    val report: Any?,
)
enum class PreparationCompletion { SUCCESS, FAILED, CANCELLED, UNKNOWN }
data class PreparedArtifact(
    val stagingToken: String,
    val kind: String,
    val mediaType: String,
    val expectedDigest: String,
)
interface PreparationArtifactWriter : AutoCloseable {
    fun write(buffer: ByteArray, offset: Int, length: Int)
    fun seal(): PreparedArtifact
}
interface PreparationContext {
    val plugin: PluginContext
    fun <T : Any> inputConfiguration(ref: ConfigurationRef<T>, type: ConfigurationType<T>): T
    fun inputArtifact(ref: ArtifactRef): ArtifactReader
    fun <T : Any> configuration(
        type: ConfigurationType<T>,
        value: T,
        selectKey: ConfigurationSelectionKey? = null,
        expectedSelectionRevision: Long? = null,
    ): PreparedConfiguration
    fun artifact(kind: String, mediaType: String): PreparationArtifactWriter
}
```

`ArtifactRef`保持Host opaque record identity；origin只存于Host-owned `ArtifactRecord` metadata，不复制进operation参数。snapshot/restore先按id取得record，再逐值核digest；package/extension producer不在当前`PluginSet`时record保留但标为unavailable，用户导入/创建的file-backed payload不因插件卸载而删除。Preparation发布时Host从冻结job填入tool exact ref，插件不能自报origin。

Preparation entry在PREPARATION_SESSION worker thread以`(PluginContext)`构造；Host按bean的request class generated serializer传入，非空report按可选reportClass生成serializer传回。`PreparationContext.configuration(type,value,...)`在worker内使用type module的generated serializer直接形成JSON bytes/digest，因此插件不手写codec也不需要中间文件。PreparationArtifactWriter写入Host-owned staging，`seal()`只返回不可枚举的staging token/descriptor，不返回ArtifactRef；未seal或close只丢弃staging。execute有限阻塞且每session只调用一次；`requestStop`可由control thread至多调用一次并须线程安全；execute返回或抛出后，同一worker在终态报告前逆序close entry/services。异常、进程死亡或非法result映射为FAILED/UNKNOWN，不发布输出。

只有completion=SUCCESS、request仍current、result引用的staging tokens恰好等于本session已seal集合、所有typed output validation/digest通过且selection expectedRevision仍匹配时，Host才一次发布本次records、ArtifactRefs与selection；任一条件失败则清除整个staging且查询视图/selection不变。Extractor因此可直接返回typed configuration，不需要中间conf/json文件。

## 8. Backend primary operation contract

```kotlin
interface RunSessionStopHandler {
    fun requestStop()
}
interface RunArtifact {
    val ref: ArtifactRef
    val verifiedPath: String
}
```

Backend不再拥有第二套`BackendRuntimeEntry/BackendRun`业务入口。Backend UI仍从state/provider/configuration/artifact选择构造typed input；该输入必须由bean `primaryRunOperation`声明的non-null `OperationType.PluginDto`描述，且其中`PluginTypeId`必须精确等于UI构造对象的module/ClassLoader owner与class name。正常Run按钮与Custom都通过OperationRegistry调用该OperationRef，成功report type就是operation的successValueType，攻击Flow与JNA调用位于对应RUN_SESSION service实现。

Host在RUN_SESSION worker thread建立OperationRegistry、RunResources和provider services后只调用primary operation一次。需要从control thread协作停止的service implementation可额外实现平台`RunSessionStopHandler`；Host对本run已实例化handler至多并发调用一次，随后仍取消operation coroutine。无handler或阻塞JNA不构成轮询/重试理由，必要时终结worker并报告UNKNOWN effect。

存活路径按Custom/primary invocation、dispatchers、RUN_SESSION services、module/plugin services、class loaders、workspace逆序close；close错误进入cleanup facts，不能把UNKNOWN改成SUCCESS。Backend Kotlin仍拥有Flow、JNA mapping/load/call/close；Host只通过`PluginPaths.nativeLibrary(logicalName)`提供当前workspace内声明的已验证路径，不绑定symbol或持有pointer。

## 9. BackendRun snapshot and transport

Host从当前PluginSet冻结`BackendRunSnapshot`：

- backend extension id、primary OperationRef、request/success OperationType和runInput OperationValue；
- 已解析的精确plugin/module dependency closure，含每项plugin id/versionCode/versionName/target、module id、file digests、code/native/resource roots及loader order；
- ConfigurationSnapshot和ArtifactSnapshot bytes/digests；
- 同一UI-session domain controller在freeze线性化点的唯一已选可用execution domain、canonical locale tag与Host API identity。

H6后的具体`FrozenRunSnapshot`以非空`executionDomain: ExecutionDomain`和`localeTag: String`保存后两项；Android parcel逐值传递并复验，不能从worker环境重新推导。

snapshot不是全局generation；只服务一个run。它持有closure目录直到transport完成和run关闭。

`freezeBackend`在同一UI-session operation lease内读取domain controller和observable MessageRegistry各一次；已选域缺失、已不可用或locale无法规范化时拒绝冻结，不静默fallback。冻结后的平台可用性或App locale变化不改写该run；worker只用snapshot的locale tag与已包含的bundle files建立run-local `PluginMessages`。

- `HOST`：表示当前平台默认Host身份。Android production映射到现有App UID RunHost；Desktop Host自行选择本地或child-JVM承载，进程拓扑不进入插件API。
- `SHIZUKU_SHELL`：Android Host为closure files及configuration/artifact snapshots打开只读PFD；wire只传metadata+PFD。RunHost复制到private disposable workspace、逐file重验digest后建立DexClassLoader/JNA路径；shell不直接读取app-private path。

传输方在复制确认后关闭PFD；RunHost独占workspace、RUN_SESSION services、loaders和native handles。任一缺file/digest mismatch/materialization/load/open失败都在进入backend execute前失败并逆序清理。

## 10. Public operation surfaces and Custom

```kotlin
data class OperationSurfaceId(val pluginId: String, val localId: String)
data class OperationId(val localId: String)
data class OperationRef(val surfaceId: OperationSurfaceId, val operationId: OperationId)
data class PluginTypeId(val pluginId: String, val moduleId: String, val className: String)
enum class BuiltinOperationType {
    UNIT, BOOLEAN,
    INT8, INT16, INT32, INT64,
    UINT8, UINT16, UINT32, UINT64,
    FLOAT32, FLOAT64, DECIMAL,
    STRING, BYTES,
}
sealed interface OperationType {
    val nullable: Boolean
    data class Builtin(val kind: BuiltinOperationType, override val nullable: Boolean) : OperationType
    data class ListType(val element: OperationType, override val nullable: Boolean) : OperationType
    data class StringMapType(val value: OperationType, override val nullable: Boolean) : OperationType
    data class PluginDto(val id: PluginTypeId, override val nullable: Boolean) : OperationType
    data class ConfigurationRefType(
        val valueType: PluginTypeId,
        override val nullable: Boolean,
    ) : OperationType
    data class ArtifactRefType(override val nullable: Boolean) : OperationType
}

@Target(AnnotationTarget.CLASS)
annotation class GhostLockOperationSurface(
    val localId: String,
    val displayNameKey: String,
)
@Target(AnnotationTarget.FUNCTION)
annotation class GhostLockOperation(
    val localId: String,
    val displayNameKey: String,
    val domains: Array<ExecutionDomain>,
)

data class OperationSurfaceDescriptor(
    val id: OperationSurfaceId,
    val displayNameKey: String,
    val serviceInterface: String,
    val operations: List<OperationDescriptor>,
)
data class OperationDescriptor(
    val ref: OperationRef,
    val displayNameKey: String,
    val requestType: OperationType,
    val successValueType: OperationType,
    val domains: Set<ExecutionDomain>,
)

sealed interface OperationValue {
    data object Null : OperationValue
    data class BooleanValue(val value: Boolean) : OperationValue
    data class SignedIntegerValue(val canonicalDecimal: String) : OperationValue
    data class UnsignedIntegerValue(val canonicalDecimal: String) : OperationValue
    data class DecimalValue(val canonicalDecimal: String) : OperationValue
    data class StringValue(val value: String) : OperationValue
    data class BytesValue(val value: ByteArray) : OperationValue
    data class ListValue(val value: List<OperationValue>) : OperationValue
    data class ObjectValue(val value: Map<String, OperationValue>) : OperationValue
}
enum class ExternalEffectState { NONE, APPLIED, CLEANED, HELD, UNKNOWN }
sealed interface OperationOutcome<out T> {
    data class Completed<T>(val value: T, val effect: ExternalEffectState) : OperationOutcome<T>
    data class Refused(val code: String, val message: String) : OperationOutcome<Nothing>
    data class Failed(val code: String, val message: String, val effect: ExternalEffectState) : OperationOutcome<Nothing>
    data class Cancelled(val effect: ExternalEffectState) : OperationOutcome<Nothing>
    data class Unknown(val code: String, val message: String, val effect: ExternalEffectState) : OperationOutcome<Nothing>
}
data class OperationCall(val ref: OperationRef, val request: OperationValue)
typealias OperationCallResult = OperationOutcome<OperationValue>
data class OperationInvocationId(val sequence: Long)
enum class OperationTerminal { COMPLETED, REFUSED, FAILED, CANCELLED, UNKNOWN }
data class OperationFact(
    val invocationId: OperationInvocationId,
    val ref: OperationRef,
    val terminal: OperationTerminal,
    val effect: ExternalEffectState,
    val reasonCode: String?,
)

interface OperationDispatcher {
    val descriptor: OperationSurfaceDescriptor
    suspend fun invoke(call: OperationCall): OperationCallResult
}
enum class FrozenRefStatus { MATCH, MISSING, TYPE_MISMATCH, DIGEST_MISMATCH }
interface OperationRegistry {
    fun surfaces(): List<OperationSurfaceDescriptor>
    suspend fun invoke(call: OperationCall): OperationCallResult
    fun facts(): List<OperationFact>
}
interface RunResources {
    val executionDomain: ExecutionDomain
    fun checkConfiguration(
        ref: ConfigurationRef<*>,
        expectedValueType: PluginTypeId,
    ): FrozenRefStatus
    fun checkArtifact(ref: ArtifactRef): FrozenRefStatus
    fun <T : Any> configuration(ref: ConfigurationRef<T>, type: ConfigurationType<T>): T
    fun artifact(ref: ArtifactRef): RunArtifact
}

data class ExtractionContent(
    val id: String,
    val configurationTypeId: ConfigurationTypeId,
    val algorithms: List<ExtractionAlgorithm>,
)
data class ExtractionAlgorithm(
    val id: String,
    val displayNameKey: String,
    val operation: OperationRef,
)
interface ExtractionCatalog {
    val contents: List<ExtractionContent>
}
sealed interface SurfaceSelection {
    data object AllCompatible : SurfaceSelection
    data class Explicit(val ids: Set<OperationSurfaceId>) : SurfaceSelection
}
interface CustomUiFactory {
    fun create(context: PluginUiContext): CustomUiSession
}
interface CustomUiSession : AutoCloseable {
    @Composable fun Content()
    suspend fun buildRunDraft(): CustomRunDraft
}
data class CustomRunDraft(
    val script: ArtifactRef,
    val surfaces: SurfaceSelection,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
    val executionDomain: ExecutionDomain,
)
interface CustomExecutor : AutoCloseable {
    fun execute(context: CustomRuntimeContext, request: CustomRunRequest): CustomResult
    fun requestStop()
}
enum class RunCompletion { SUCCESS, FAILED, CANCELLED, UNKNOWN }
data class CustomResult(
    val completion: RunCompletion,
    val effect: ExternalEffectState,
    val report: OperationValue?,
)
data class CustomRunRequest(
    val script: ArtifactRef,
    val surfaceIds: Set<OperationSurfaceId>,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
)
interface CustomRuntimeContext {
    val plugin: PluginContext
    val operations: OperationRegistry
    val extractors: List<ExtractionCatalog>
    val resources: RunResources
}
```

### 10.1 Identity and compatibility

Surface全局identity固定为声明plugin id加annotation localId；作者不能在annotation重复填写或伪造plugin id。OperationId只在surface内唯一，完整调用identity始终是`OperationRef`。首版不增加独立operation version：Host API范围决定SDK兼容，plugin dependency versionCode范围决定provider contract兼容；尚未发布时不背负第三套版本协商。更新后的PluginSet和活动RunHost仍各自持有自己的exact plugin version与descriptor。

### 10.2 Typed contract and generated projection

每个公开surface由插件在public typed interface上显式标注；只有标注method进入descriptor。公开operation方法首版必须是`suspend fun request(Request): OperationOutcome<Result>`：恰好一个request和一个success value type，不允许overload identity、vararg、platform object、JNA object、pointer wrapper或任意泛型。类型使用一套封闭代数：builtin scalar/bytes、List、String-key Map、plugin-owned serializable DTO、typed ConfigurationRef和ArtifactRef。PluginDto identity不是裸FQN，而是定义该class的plugin id、module id、class name；集合递归携带元素/value OperationType。raw/star-projected ref、Set及递归DTO type graph首版拒绝。这样Java/Kotlin/SDK内建类型不伪造plugin owner，同名但不同ClassLoader owner的DTO也绝不视为相同。

`:plugin:operation-ksp`生成descriptor、public `OperationRequestEncoder`、dispatcher内参数/结果转换器、递归request guard、`OperationDispatcher`和`ghostlock.operationSurface` extension fragment；插件构建约定把fragment与作者descriptor合并后再做schema/semantic validation。encoder用精确DTO class把Backend typed input转换为`EncodedOperationRequest(OperationValue, configurationRefs, artifactRefs)`，同次递归枚举所有nested refs；Host不反射DTO字段。processor以同一OperationType代数生成encoder/converter/guard；只有PluginDto和ConfigurationRef的value type需要结合本module及dependency descriptors解析唯一PluginTypeId，builtin/collection/ref节点直接使用保留type kind。无法唯一定位DTO owner或发现不支持/递归type graph时构建失败。build task再把声明plugin identity、request encoder、RUN_SESSION service declaration和生成物交叉核对；runtime不扫描classpath、不按方法名反射，也不维护手写第二张脚本表。

```kotlin
data class EncodedOperationRequest(
    val value: OperationValue,
    val configurations: List<ConfigurationRef<*>>,
    val artifacts: List<ArtifactRef>,
)
interface OperationRequestEncoder {
    val descriptor: OperationSurfaceDescriptor
    fun encode(ref: OperationRef, request: Any): EncodedOperationRequest
}
```

encoder由KSP生成且只有public无参构造；`requestEncoderClass`属于operation fragment authority，作者manifest不得手写或覆盖。Host admission要求encoder class、dispatcher class、service interface和surface由同一module loader拥有，encoder descriptor与admitted descriptor完全相等。错误operation id或DTO class直接拒绝，不以Java serialization、字段反射或`toString`降级。

`OperationValue`是动态语言投影，不是第二套业务模型。64-bit signed/unsigned整数和decimal使用规范十进制文本，避免JavaScript Number丢失地址位；引擎可投影为JS BigInt/Lua integer，WebUI JSON使用带类型tag的decimal string。非有限浮点不进入contract。大文件、KO、固件和流式结果使用ArtifactRef/RunArtifact，不强塞OperationValue；首版不规定任意固定全局byte上限，平台transport无法承载时在service调用前返回`REFUSED/NONE`并提示改用Artifact。

### 10.3 Outcome, effects and failure

typed与dynamic两条路径都使用`OperationOutcome`。合法组合沿用现有攻击报告语义：COMPLETED可为NONE/APPLIED/CLEANED/HELD但不能UNKNOWN；REFUSED固定NONE；FAILED/CANCELLED可为NONE/CLEANED/HELD/UNKNOWN但不能APPLIED；UNKNOWN只能为HELD或UNKNOWN。SDK constructors/factories先拒绝非法组合，dispatcher仍在跨ClassLoader返回处复验；非法plugin outcome映射为plugin failure与UNKNOWN/UNKNOWN。参数转换、domain不匹配、未冻结ref等在调用实现前返回REFUSED/NONE；插件明确返回的合法结果原样投影。进入实现后的未捕获异常、进程死亡或无法确认的取消返回UNKNOWN/UNKNOWN，Host绝不自动重试，因为地址写、native调用和攻击入口默认非幂等。cleanup failure作为独立terminal fact保留，不把UNKNOWN改成SUCCESS。

OperationRegistry为每次dynamic调用分配run-local单调InvocationId并在终结时追加Host-owned OperationFact；fact只含ref、terminal、effect和稳定reason code，不持久化address、bytes或任意request/result。并发完成顺序不改变InvocationId。Custom正常返回时Host把registry fact snapshot、CustomResult和cleanup facts组合成terminal report；worker死亡时已送达的facts保留，当前及无法确认的后续effect按整体UNKNOWN处理，不根据缺失fact重放。普通typed插件内部调用仍由其owner report负责，不假装Host观察到所有内部方法调用。

### 10.4 Scope, resources and concurrency

surface必须指向同module声明的RUN_SESSION typed service。普通插件从ServiceContainer取得interface后直接调用；generated dispatcher从同一container取得同一service实例，因此动态入口只是正式typed API的投影。Host在每个Backend/Preparation child/Custom RunHost中先注册只读`RunResources`，其`check*`只比较snapshot membership、type和digest，不打开/反序列化对象也不产生副作用。generated dispatcher先把OperationValue转换为request DTO，再由generated guard递归遍历所有受支持DTO/List/StringMap节点中的ConfigurationRef/ArtifactRef并调用`check*`；所有检查MATCH后才从ServiceContainer解析/构造provider service。operation实现随后可通过同一RunResources打开已冻结对象；CustomRuntimeContext也暴露该实例，不接收Host私有对象。停止只走operation coroutine cancellation和既有RunHost控制通道，不在RunResources复制状态。

Guard按record/artifact id收集引用：完全相同的重复ref只检查一次；同一id出现不同type/digest立即TYPE_MISMATCH或DIGEST_MISMATCH；缺失为MISSING。任一非MATCH统一映射稳定reason code并返回REFUSED/NONE，service constructor、method和native均不得进入。这个service前保证适用于Host Run和Custom等OperationRegistry路径；可信插件绕过Registry直接typed调用时仍由其service合同负责先使用RunResources，不伪称Host能拦截任意内部方法顺序。

OperationRegistry本身不另加queue、retry或timeout，也不声称序列化调用；同一RUN_SESSION内脚本可顺序或并发调用，公开service必须像普通typed API一样声明并实现自己的线程安全语义。当前Backend/native实现若只支持串行，应在service实现内部串行，而不能只在dynamic dispatcher加锁导致typed与Custom行为不同。`requestStop`取消该Custom run下全部operation子协程并触发既有RunHost cooperative stop；阻塞JNA无法合作时仍由进程终结和UNKNOWN effect规则收口，不增加caller polling API。

### 10.5 Backend and native exposure

每个Backend bean至少引用一个surface；其所有承诺给跨插件调用者的功能，包括完整攻击入口、NativeBinding、绝对地址读写及JNA-backed mapping方法，都必须位于surface。未承诺的内部helper保持私有。公开方法可以接受精确`ULong`地址、bytes、目标和选项DTO，也可以返回数值地址或插件定义的owned-allocation token。Token只在创建它的RUN_SESSION和provider service实例内有效；显式free是普通operation，run close释放仍owned的allocation并报告cleanup，任意外部地址写不声称回滚。JNA mapping、Memory对象、Pointer、library handle和load/call/close状态始终留在插件service内部。Host只验证与物化声明DSO并路由operation，不替插件绑定symbol或执行native。

### 10.6 Extractor catalog

Extractor的`ExtractionCatalog`公开稳定content/algorithm表；每个algorithm携带可直接调用的`OperationRef(surfaceId, operationId)`。semantic validation要求surfaceId等于Extractor bean绑定的surface、operation存在，并要求其successValueType与该content的`ConfigurationType.valueClass`完全一致。正常Preparation entry在自己的worker内为该surface打开一个子operation RUN_SESSION、直接调用同一个typed算法service、通过PreparationContext发布成功结果并在entry关闭前关闭子scope；Custom则直接以catalog中的完整OperationRef在自身RunHost的RUN_SESSION内构造OperationCall。两者复用同一实现类但不跨生命周期共享实例，且都不产生中间conf/json。目录不复制算法实现。

这里的“结果类型相等”指`OperationOutcome<Result>`的Result serializer identity等于ConfigurationType.valueClass，不是把Outcome wrapper当作configuration。Preparation只有Completed且满足原batch/current/revision/digest规则时发布；其他outcome和Custom调用均不写ConfigurationManager。

### 10.7 Custom discovery and invocation

Custom是可信调用者，不做per-call permission/grant。`SurfaceSelection.AllCompatible`把当前PluginSet中至少含一个所选domain operation的全部surface及依赖冻结进本run，满足脚本可以调用任意已加载插件；`Explicit`只是减少所选执行身份下物化体积的优化，不改变信任级别，若所选surface在该domain没有operation则draft在物化前拒绝。Registry保留canonical descriptor及每个operation domains，调用不兼容operation在service前REFUSED/NONE；typed service同样必须从RunResources复验domain，plugin conformance fixture锁定这一行为。PluginSet之后的安装/更新不会进入活动run；请求未冻结surface返回REFUSED/NONE，不做运行中增量ClassLoader或workspace注入。

Custom draft同时列出允许脚本读取的configuration/artifact refs；Host物化其immutable snapshots。CustomRuntimeContext提供冻结的Extractor catalogs、OperationRegistry和RunResources。Lua/JS根据descriptor生成namespace proxy；WebUI只能经Custom Executor自己的消息桥提交同一种OperationCall，不直接取得Host/JVM对象。一个operation输出可作为下一个operation输入，类型转换在下一dispatcher进入service前验证；Host不建立通用DAG或自动编排。

### 10.8 Admission and lifecycle

PluginSet构造前必须验证：Backend非空surface；全局surface identity与surface内operation id唯一；bean、generated descriptor/guard/dispatcher、service interface和module owner一致；service scope为RUN_SESSION；domains非空且与plugin target兼容；OperationType tree合法，每个PluginTypeId由冻结module graph解析到唯一class identity且serializer来自该ClassLoader；Extractor OperationRef归属及完整success PluginDto identity/nullability与ConfigurationType value identity一致。RunHost只实例化本snapshot的dispatcher/guard；provider service必须等guard通过才懒实例化，并按CustomExecutor、dispatchers、RUN_SESSION services、module/plugin services、loaders、workspace逆序close。

### 10.9 Rejected alternatives

- 直接复用IDEA Action：拒绝，因为Action依赖UI/DataContext且参数/结果不适合地址、bytes和typed configuration；保留其stable id/registry思想。
- runtime反射所有public方法：拒绝，因为公开面不可审计、参数名/serializer/生命周期不稳定。
- 每个operation单独Extension Point：拒绝，因为产生大量point和owner声明；一个core surface point加插件内operation descriptor已足够。
- Custom专用binding或Host native代理：拒绝，因为会形成第二套API/实现或把native owner移回Host。
- 运行中按需加载未冻结插件：首版拒绝，因为破坏RunHost closure、Shizuku workspace和更新隔离；AllCompatible已满足任意已加载插件调用。

## 11. Lifecycle and failure summary

- PluginSet固定到reload/restart；reload先关闭UI_SESSION，再逆序关闭旧plugin services/loaders。活动独立RunHost继续持有其snapshot closure。
- disable/uninstall先影响下一PluginSet；安装目录在所有PluginSet/RunHost owner关闭后延迟删除。
- optional module或extension failure不污染已加载main；required closure/service failure使对应plugin/consumer unavailable。
- plugin code可信；结构、hash、compatibility、safe mode和failure isolation是质量/恢复，不是执行授权。
- 当前未发布，不承诺旧descriptor/state/config迁移；不兼容旧数据明确隔离/重置，不写adapter。

## 12. Source replacement and verification matrix

获批后的source批替换schema/model/API/UI/operation-ksp/testkit/convention，但保持`diagnostic-v1` production path；Host/Diagnose cutover另批。

### 12.1 First source batch ownership

```text
plugin/api/
  annotations + OperationSurfaceId/OperationRef/descriptor/value/outcome/registry/RunResources
plugin/operation-ksp/
  symbol validation + generated type tree/request guard/converters/dispatcher/descriptor fragment
build-logic/
  plugin package convention applies KSP, merges fragment, then validates/package ZIP
plugin/core/
  descriptor parse + generated/author declaration cross-check + semantic admission
plugin/testkit/
  compile fixtures + fake RUN_SESSION service/registry + lifecycle/effect assertions
plugin/packages/diagnose/
  first builtin proof surface only after SDK batch passes; no attack-backend claim
```

`:plugin:api`保持Android/Desktop共同可见的Kotlin/JVM API，可用Java types承载普通identity/value，但operation interface使用Kotlin suspend contract；不引入Android Context、Compose或Host实现。`:plugin:operation-ksp`只在插件构建时运行，不进入`.glplugin.zip` runtime payload。生成文件只存在于Gradle build目录；源码目录保留插件作者的interface、service implementation、DTO和C/C++源码。首批只替换尚无production consumer的旧v2 SDK/convention/testkit，不同时实现Host或真实攻击插件。

### 12.2 Serial implementation order after approval

1. `:plugin:api` operation identity/value/outcome/annotation contracts与ABI测试。
2. `:plugin:operation-ksp`生成器及compile-test fixtures。
3. build convention merge/duplicate/stale generated fragment checks。
4. `:plugin:core` schema/semantic admission与testkit package fixtures。
5. fake RUN_SESSION registry验证typed/dynamic同实现、effect、取消、并发和reverse close。
6. 后继Host H2/H5实现真实OperationRegistry/RunResources与`HOST`/`SHIZUKU_SHELL`执行身份；Android跨进程接线留Host H6。
7. Diagnose builtin proof surface；其后才进入43499/Extractor/Custom vertical。

每项通过本项适用门后再进下一项；source replacement不以兼容未发布旧v2为目标，也不在SDK批提前删除production `diagnostic-v1`。

| Fixture topology | Trigger | Observable assertion | Batch |
|---|---|---|---|
| main + optional extractor module | extractor dependency absent/present | entire optional fragment contributes zero/all points, state, native, resources; no missing class parse | SDK |
| two dependency versions | min/max boundary | inclusive versionCode resolution, wrong version rejected, reverse dependent exact | SDK |
| point owner + provider | load both modules | point interface has one class identity; provider bean/class from its loader | SDK |
| state/config class in plugin loader | restore valid/corrupt JSON | correct generated serializer used; corrupt component/record isolated | SDK/H2 |
| 43499 backend/provider/extractor | CPU=4, attempts=20, extract/select/run | Backend builds opaque typed input; Host freezes closure/snapshots; runtime receives exact values | H3-H5 |
| data-only package | install/update/uninstall/fork | package record identity changes or becomes missing; user fork persists; no silent reselection | H4 |
| Backend primary operation | omit surface/primary, add runtimeEntry, or descriptor-interface mismatch | semantic validation rejects Backend or generated contribution before PluginSet | SDK |
| operation KSP signature | vararg/generic/JNA Pointer/missing serializer | plugin compilation or packaging fails; no runtime reflection fallback | SDK |
| operation identity | same local ids in two plugins / duplicate inside one surface | full refs remain distinct; duplicate within owner rejected | SDK |
| operation type identity | same FQN from two module loaders / ambiguous owner | exact PluginTypeId distinguishes them; ambiguous generated type rejected | SDK/H2 |
| operation builtin types | UInt64/ByteArray/nested List/StringMap | one OperationType algebra drives descriptor, converter and admission without fake plugin owner | SDK |
| exact dynamic number | JS address above 2^53 | tagged unsigned decimal round-trips to exact ULong | SDK/Custom vertical |
| Extractor catalog | enumerate content and invoke algorithm from preparation/Custom | both paths reach same typed algorithm; preparation alone publishes configuration | SDK/H4/Custom vertical |
| Extractor operation identity | two surfaces use the same operation id | catalog OperationRef routes the declared surface exactly; no name guessing | SDK/Custom vertical |
| Extractor result mismatch | algorithm result type differs from configuration value class | semantic validation rejects before PluginSet | SDK |
| Custom + raw-memory/JNA operation | invoke address write or exported binding method | provider plugin performs native call; Host sees OperationValue/result only, no JNA object | Custom vertical |
| Host Run vs Custom full attack | equivalent primary request | both invoke same service class/method and Flow; no second runtime entry | H5/Custom vertical |
| operation wrong scope | surface references non-RUN service | semantic validation rejects descriptor before PluginSet | SDK/Custom vertical |
| Custom surface selection | AllCompatible / Explicit under SHIZUKU | exact compatible full/reduced closure materialized; both have same trust | H5/Custom vertical |
| operation resource boundary | request unfrozen ArtifactRef | REFUSED/NONE before service invocation | H5/Custom vertical |
| nested resource guard | duplicate/missing/type- or digest-mismatched refs in DTO/collections | exact duplicates deduped; mismatch refused before service construction/method/native | SDK/H5 |
| operation uncertain effect | exception/death/cancel after native entry | UNKNOWN effect, cleanup facts retained, call count stays one | H5/Custom vertical |
| concurrent operation facts | two calls complete out of order | invocation ids remain call-order; terminal facts preserve each outcome without arguments | H5/Custom vertical |
| builtin seed | crash after directory commit before selection | next boot reconciles installed-unselected builtin deterministically in minimal Host | H1 |
| registry/disabled corruption | startup | bounded plugin isolation or minimal safe mode with explicit user-visible recovery | H1 |
| update with active run | select v2/uninstall v1 | active snapshot still loads v1 closure; v1 directory deleted only after close | H1/H5 |
| Android HOST and SHIZUKU_SHELL | same closure | existing App UID/Shizuku RunHost adapters materialize and digest-check the identical closure | H6 |
| Desktop HOST | same descriptor | Desktop Host chooses local or child-JVM topology without changing the operation domain | H3/H5 |
| execute/stop/close failures | throw, death, malformed report, close error | legal terminal/unknown effect and reverse cleanup facts; never false success | H4/H5 |
| preparation staged artifact | seal then FAILED/revision race | no ArtifactRef/record becomes queryable; selection unchanged; staging cleared | H4 |

OpenSpec/schema/ABI/KMP/Gradle TestKit只证明静态与host fixtures；AVD证明Android loader/PFD/process path；真实攻击与device-specific效果仍须后继真机门。

<a id="identity-convergence-before-h3"></a>

## 13. H3 前 SDK seam 收口（待本差异批准）

### 13.1 现状、调用者与约束

H2 后的 format-2 manifest、`PluginSet`、module loader、`PluginContext`与operation type均以`PluginIdentity(id, versionCode, target, semanticContentRoot)`、`moduleId`及manifest的`(extensionPointId, extensionId)`为真实运行身份。core也按`(point, id)`判定extension唯一性。H3 的真实调用链必须从已加载的Backend或Custom core contribution取得这四段身份，再以同一module的`PluginContext`和`UI_SESSION` service scope实例化`uiFactoryClass`。

当前`:plugin:ui-api`却要求`ExactComponentRef(ExactPackageRef(PackageReleaseRef(StablePackageRef(publisherId, packageId), ...), ...), componentId, PluginComponentKind)`；format-2 manifest既没有`publisherId/packageId`拆分，也没有四角色枚举覆盖的统一component universe。PreparationTool、Extractor、Importer、Exporter、OperationSurface和backend-owned Provider point都不能由该枚举无歧义表示。更重要的是，现有UI API仍暴露已被Decision06取代的`freeze` snapshot、Host-owned Provider/Tool顶层目录、Document/Object Store handle和旧Preparation/WebUI桥；它不是可供H3真实调用者使用的合同。

约束如下：

- 当前API尚未发布，不保留旧ABI、旧wire或旧持久化数据兼容；
- format-2 manifest和`PluginIdentity`继续是插件版本、target及content root的唯一权威；
- extension身份必须包含point与id；exact引用另含完整plugin和声明module，stable引用仅去掉会随安装版本变化的plugin version/target/content root；
- H3前的UI API必须等于已批准§5/§11 seam，不能保留无法被新Host调用的临时旧接口；
- H4所需manager、record、origin、ref只在本批发布合同，不实现存储、picker或preparation worker；
- 本修正不实现H3 UI runtime/KMP shell、H4 manager、H5进程内run runtime或H6 Diagnose cutover。

### 13.2 选择

以extension而非旧component role为统一身份，替换为：

```text
ExactExtensionRef
  plugin: PluginIdentity
  moduleId: String
  extensionPointId: String
  extensionId: String

StableExtensionRef
  pluginId: String
  moduleId: String
  extensionPointId: String
  extensionId: String
```

`ExactExtensionRef`由Host从loaded core/custom contribution生成；插件不自报。它的plugin必须等于module所属`PluginIdentity`，module/point/id必须逐值等于admit后的manifest declaration。`StableExtensionRef`保留同一module/point/id，只把exact plugin换成`pluginId`；版本选择仍由`PluginSet`负责。四值`PluginComponentKind`以及`StablePackageRef`、`PackageReleaseRef`、`ExactPackageRef`全部删除。

`:plugin:ui-api`原子替换为批准的两类Host顶层UI seam：`BackendUiFactory/BackendUiSession/BackendRunDraft`与`CustomUiFactory/CustomUiSession/CustomRunDraft`。factory class仍只有public `(PluginContext)` constructor；Host把该contribution的`ExactExtensionRef`、`ConfigurationManager`、`ArtifactManager`和`PluginNavigation`放进`PluginUiContext`。session只公开Compose `Content`、suspend `buildRunDraft`和`close`。Backend-owned Provider和Tool UI使用Backend自己声明的typed extension point/interface，由Backend查询和嵌入；Host UI API不再发布Provider/Tool角色、页面、选择目录或schema fallback。

H4 public contract同批补齐来源identity，但不实现manager：`ConfigurationOrigin.UserImport`携带nullable `ExactExtensionRef`，`Preparation`携带tool的`ExactExtensionRef`，package origin携带精确`PluginResourceRef(plugin,moduleId,resourceId)`，user fork携带source record id，普通UI保存由caller-bound manager产生`UserCreated(owner)`。Artifact record同样有`ArtifactOrigin`（package/plugin resource、user import nullable importer ref、preparation tool ref、user-created/custom script或derived source ref）；`ArtifactRef`自身仍只是Host record id/kind/digest，run membership由冻结snapshot证明，不把provenance重复塞进每个调用值。

旧`PluginValueWire`、Document/Object Store handle、legacy capability/export/session/job/preparation/context及raw-memory adapter没有production consumer，且已被`OperationValue`、`ConfigurationRef`、`ArtifactRef`、formal operation和五scope runtime取代；本批删除该闭包，不迁移它的wire。`OperationValue`继续按现有generated converter/descriptor路径工作；H5只在进程内snapshot/runtime中逐值复验typed value，H6再为现有Android `IRunHost`边界定义必要的AIDL/PFD映射，H2.5不预造第二套wire。

不选择以下方案：

- 把`plugin.id`按点号拆成publisher/package：manifest未定义该语义，不能无损且形成第二权威；
- 给format-2 manifest补回publisher/package：只为迁就未发布旧API重复`plugin.id`，并扩大installer/schema/build convention；
- H3局部adapter：H4/H5仍会在origin和旧UI seam再次遇到同一冲突；
- 保留`ExactComponentRef + kind`：point才是IntelliJ式extension的类型authority，枚举不能表示plugin-owned point；
- 给旧`PluginValueWire`改编码：它只有旧SDK/test的自循环消费者；round-trip或新golden只会固化已取代的Object Store协议。

### 13.3 具体调用链

以`com.ghostlock.diagnose` main module中的Backend extension `diagnose`为例：

1. `PluginSet`持有loaded module及其format-2 `PluginIdentity`；ExtensionArea已验证Backend bean的`uiFactoryClass`由该module loader拥有。
2. H3 UI runtime读取该core contribution，生成`ExactExtensionRef(pluginIdentity, "main", "ghostlock.backend", "diagnose")`；不解析id字符串，也不推断kind。
3. Host为该module打开`UI_SESSION` scope，创建scope-bound `PluginContext`，以唯一public `(PluginContext)` constructor构造`BackendUiFactory`，再传入实现`PluginUiContext`、包含同一exact ref和Host manager/navigation ports的`BackendUiContext`。
4. Backend UI通过自身`PluginContext.extensions`查询其plugin-owned Provider point并在自己的`Content`中嵌入返回的Compose接口；Host只托管Backend session，不识别Provider字段或页面。
5. `buildRunDraft()`返回typed input及`ConfigurationRef/ArtifactRef`；H4/H5按固定`PluginSet`和manager snapshot验证origin、type、digest与membership，任一不匹配在service/native入口前拒绝。session关闭时先关闭插件session，再逆序关闭`UI_SESSION` services；extension ref不拥有资源。

### 13.4 实施范围与顺序

本修正作为H2与H3之间的单独source批，完成后才进入Host H3：

1. `:plugin:api`新增exact/stable extension ref及H4 manager/origin contract，删除legacy package/component/object-store/capability/wire闭包，更新ABI与operation fixtures；
2. `:plugin:ui-api`用Backend/Custom factory-session-draft和共同`PluginUiContext`替换旧四角色UI、freeze、Document、Provider/Tool Host目录及旧WebUI桥，更新ABI/AAR边界；
3. `:plugin:testkit`删除旧rebind/object-store fixtures，增加extension ref与Backend/Custom UI compile fixtures；证明同local id不同point/module/plugin不相等，stable/exact只差plugin release identity；
4. `:plugin:core`、`:plugin:host`只修正受影响的编译消费者和core contribution identity投影；不新增UI runtime或manager实现；
5. 更新当前UML的identity事实；活跃目标拓扑不变，无需增加平行图。

验收：全仓production/test source不再引用旧package/component role、Document/Object Store、capability或`PluginValueWire`闭包；API/UI ABI dump与Android AAR边界只暴露Decision06 seam；exact/stable extension ref覆盖point/id/module/plugin边界；Configuration/Artifact origin不能以裸extension id进入manager；Backend/Custom factory、session、draft在Android/JVM KMP均可编译且Provider/Tool没有Host顶层route；相关API/UI/testkit/core/host tests、OpenSpec strict与architecture门通过。此批没有Host UI runtime、Compose可见页面、manager存储、设备行为或production Diagnose切换，AVD/真机均`NOT_RUN`。

边界用例必须覆盖：同module不同point同id不相等；同point/id不同module或plugin不相等；exact引用在version、target或content root任一变化时不相等；stable引用只忽略这些release字段且仍保留point/module；引用无法逐值匹配loaded contribution时Host投影拒绝。Configuration/Artifact origin覆盖同名Importer/Tool位于不同plugin/module、producer升级、producer卸载和opaque Artifact restore；升级不静默改写exact origin，卸载只改变availability，用户fork/import payload继续按其自身生命周期保留。Operation identity不改为exact extension ref：`OperationSurfaceId(pluginId, localId)`和`PluginTypeId(pluginId,moduleId,className)`继续是公开stable contract，活动PluginSet/RunHost snapshot负责绑定精确版本与content root。

<a id="h4-contract-convergence"></a>

## 14. H4 contract convergence：可实现的数据资源与Preparation合同（待批准）

H4实施侦查确认H2.5只发布了最小manager/ref/origin seam，尚不足以实现既定数据流：manifest通用`resources`没有把文件绑定到configuration type或artifact kind；`ConfigurationManager.save`没有display name；`ArtifactManager`不能观察package KO/firmware等data-only records；Preparation、Importer/Exporter public source尚不存在。H4不得用Host私有临时DTO绕过这些缺口。

本节只补H4真实消费者需要的public合同，不改变Decision06身份、Operation或UI owner：

1. core manifest增加`ghostlock.configurationResource` bean（`configurationTypeId/resourceId/displayNameKey`）和`ghostlock.artifactResource` bean（`kind/resourceId/mediaType/displayNameKey`）。它们只是对同module既有`resources`的typed contribution；不新增component role、Storage插件或第二套provider关系。
2. `ConfigurationOrigin`增加Host产生的`UserCreated(owner: ExactExtensionRef?)`；公开`ConfigurationManager.save(type,value,displayName)`不再接受origin。UI获得caller-bound manager facade，Host用当前Backend/Custom exact ref产生UserCreated；无插件caller的Host管理UI使用null owner。PackageSeen、Importer、Preparation和fork分别只能由对应Host路径产生Package/UserImport/Preparation/UserFork，插件不能自报provenance。`observe/load/fork/delete/selection/select/snapshot`保持原语义。
3. 增加Host调用的configuration exchange seam并直接挂在`ConfigurationManager`：`exchanges(typeId)`列出`ConfigurationExchangeEntry(exactRef,typeId,direction)`；`import(type,exactImporter)`返回只含最终`ConfigurationRef`或Unsupported/Failed/Cancelled的`ConfigurationImportOutcome`；`export(ref,exactExporter)`返回`ExportResult`。Importer获得一次性外部`ArtifactReader`并返回`ImportResult<T>`；Host仅在Success后validate并保存，失败/取消不产生record。Exporter读取immutable configuration snapshot，写一次性外部`ArtifactWriter`；只有Success保留目标。UI不直接管理picker路径，也不取得未保存的导入对象。
4. `ArtifactRecord`补`displayName/mediaType`，`ArtifactManager.observe(kind)`列出package/user/preparation/derived records；`import(kind)`继续表示用户选择并持久化一个file-backed artifact，`open/export/snapshot`不变。package artifact由typed resource bean自动投影，不要求插件复制到用户store。
5. 将既定`PreparationTool`、`PreparedConfiguration`、`PreparationResult`、`PreparationCompletion`、`PreparedArtifact`、`PreparationArtifactWriter`和`PreparationContext`加入`:plugin:api`，并增加UI可消费的`PreparationManager.entries/start`与`PreparationSession.state/await/requestStop/close`；`await`是suspend终结，不提供轮询。tool仍只有public `(PluginContext)`构造器，有限blocking `execute`、并发至多一次`requestStop`、一次execute后关闭；typed configuration由Host使用声明type的generated serializer产生，artifact seal只产生本session opaque token。
6. 插件仍是主动安装的可信代码，不增加permission/guard系统。Host对type/class/serializer、digest、exact ref、token集合与selection revision的核对属于数据一致性和ClassLoader身份，不是安全沙箱。Preparation origin由Runner冻结的tool exact ref写入commit；普通manager `save`不会加入Preparation的原子batch。

`ConfigurationType<T>`继续只声明`valueClass`与validation，不要求插件实现`StorageCodec`。Host像H2 `PersistentStateStore`一样，从声明module的ClassLoader和compiler-generated serializer取得`KSerializer<T>`；缺serializer或class owner漂移在DataRuntime admission失败。由此满足“插件只定义document类/注解，存取时无感序列化”，不使用Java serialization、字段猜测或中间conf/json。

H4新增/收口的公共形状固定为以下语义（命名可在实现时只作机械Kotlin整理，不能改变owner或终态）：

```kotlin
enum class ConfigurationExchangeDirection { IMPORT, EXPORT }
data class ConfigurationExchangeEntry(
    val extension: ExactExtensionRef,
    val typeId: ConfigurationTypeId,
    val direction: ConfigurationExchangeDirection,
)
sealed interface ConfigurationImportOutcome<out T : Any> {
    data class Imported<T : Any>(val ref: ConfigurationRef<T>) : ConfigurationImportOutcome<T>
    data class Unsupported(val reason: String) : ConfigurationImportOutcome<Nothing>
    data class Failed(val code: String, val message: String) : ConfigurationImportOutcome<Nothing>
    data object Cancelled : ConfigurationImportOutcome<Nothing>
}
interface ConfigurationManager {
    fun <T : Any> observe(type: ConfigurationType<T>): Flow<List<ConfigurationRecord<T>>>
    fun exchanges(typeId: ConfigurationTypeId): List<ConfigurationExchangeEntry>
    suspend fun <T : Any> import(
        type: ConfigurationType<T>, importer: ExactExtensionRef,
    ): ConfigurationImportOutcome<T>
    suspend fun export(ref: ConfigurationRef<*>, exporter: ExactExtensionRef): ExportResult
    suspend fun <T : Any> save(
        type: ConfigurationType<T>, value: T, displayName: String,
    ): ConfigurationRef<T>
    // load/fork/delete/selection/select/snapshot保持§6合同
}
data class ArtifactRecord(
    val ref: ArtifactRef,
    val origin: ArtifactOrigin,
    val displayName: String,
    val mediaType: String,
    val available: Boolean,
)
sealed interface ArtifactDeleteResult {
    data object Deleted : ArtifactDeleteResult
    data class Conflict(val reason: String) : ArtifactDeleteResult
    data class Missing(val artifactId: String) : ArtifactDeleteResult
}
interface ArtifactManager {
    fun observe(kind: String): Flow<List<ArtifactRecord>>
    suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult
    // import/open/export/snapshot保持§7合同
}
interface ArtifactSnapshot : AutoCloseable {
    val ref: ArtifactRef
    val mediaType: String
    val size: Long
    val digest: String
    val source: ReadablePayload
}
data class PreparationEntry(
    val extension: ExactExtensionRef,
    val requestClass: KClass<*>,
    val reportClass: KClass<*>?,
)
interface PreparationRequest {
    val configurationInputs: List<ConfigurationRef<*>>
    val artifactInputs: List<ArtifactRef>
}
sealed interface PreparationSessionState {
    data object Starting : PreparationSessionState
    data object Executing : PreparationSessionState
    data object StopRequested : PreparationSessionState
    data class Terminal(val result: PreparationTerminal) : PreparationSessionState
}
sealed interface PreparationTerminal {
    data class Succeeded(
        val configurations: List<ConfigurationRef<*>>,
        val artifacts: List<ArtifactRef>,
        val report: Any?,
    ) : PreparationTerminal
    data class NotPublished(
        val completion: PreparationCompletion,
        val code: String,
        val message: String,
        val report: Any?,
    ) : PreparationTerminal
}
interface PreparationSession : AutoCloseable {
    val state: StateFlow<PreparationSessionState>
    suspend fun await(): PreparationTerminal
    fun requestStop()
}
interface PreparationManager {
    fun entries(): List<PreparationEntry>
    fun start(tool: ExactExtensionRef, request: PreparationRequest): PreparationSession
}
```

bean `requestClass`必须实现`PreparationRequest`并可由generated serializer处理。`start`在返回session前验证request的exact class，用该serializer round-trip成worker-owned request copy，再从copy的两个input列表枚举并snapshot全部refs；request DTO可在任意嵌套字段保存这些ref，但其合同必须把每个将被tool读取的ref列入对应input列表，重复id必须逐值相同。`PreparationContext.inputConfiguration(ref,type)`和`inputArtifact(ref)`只读取冻结集合，未列出的ref无法回退live manager。Context创建的每个ArtifactReader及output writer均登记到session；插件可主动close，Runner在execute返回/抛出后对仍打开的context资源exact-once兜底关闭，再依次关闭tool、PREPARATION_SESSION services和input snapshots。任一close失败阻止成功commit并进入`NotPublished`，所以插件漏关reader不会遗留DataRuntime lease。terminal report非空时验证exact report class。`Succeeded`只在上述cleanup全部成功且catalog commit已发布后构造，其refs就是该commit产生的最终refs；所有FAILED/CANCELLED/UNKNOWN、stop、异常、死亡或cleanup failure都只能构造`NotPublished`。`await()`对所有调用者返回同一terminal，不再次执行tool；`requestStop()`并发多次只向tool转发一次，terminal后为空操作。同步`close()`在execute/cleanup仍活跃时busy-refuse，不等待；terminal前request/input/context leases已经由Runner释放，调用者`await()`后close只释放terminal/session owner且不隐式伪造SUCCESS。

H2.5暂存的`ArtifactSnapshot` data class在H4.1原子替换为上列closeable owner：创建snapshot即取得artifact payload lease，`source.open()`只能在snapshot未关闭时创建同一payload reader；reader和snapshot各自exact-once close。ConfigurationSnapshot已经携带完整immutable JSON bytes，不持有文件lease。artifact delete可先发布tombstone阻止新open，但物理object必须等所有reader/snapshot lease释放后回收；因此不存在无法释放的“永久active snapshot”。

H4的API/manifest收口是H4.1，必须先于manager/storage实现；仓库尚未发布，不保留旧重载、adapter或双合同。Preparation entry由H4 Host在受控worker thread执行；H5只消费本节snapshot并为tool后续调用的Extractor/Operation提供`HOST`/`SHIZUKU_SHELL`执行身份，不再改写数据合同或再包一层Preparation worker；Android跨进程承载属于H6。

`:plugin:ui-api`的`PluginUiContext`同批增加`preparations: PreparationManager`。H3 `PluginRuntimeSet.openUiHost(ConfigurationManager,ArtifactManager,Navigation)`被原子替换为`openUiHost(PluginDataRuntime,Navigation)`的Host形状；打开session时DataRuntime按该Backend/Custom exact ref生成caller-bound ConfigurationManager facade，并提供同catalog Artifact/Preparation manager。测试fake只实现H4 public contracts，不保留旧生产重载。这样Backend及其嵌入Provider UI能直接import/export、选择artifact、启动tool并用StateFlow/await显示准备状态，Host仍不解释Backend/Provider业务关系。
