# SDK-v2 replacement design：IntelliJ式底座与GhostLock业务合同修订

## 0. Authority

本设计展开[决策06](../plugin-architecture/design.md#p-backend-x-002-decision-06)。决策06原版和H1–H5已经过的批准只证明历史基线；2026-11-28跨批修订已完成作者自检、非作者critic并获用户明确认可。SDK-R1实施中发现source UI/产出桥接、package source身份及Host存储发布三个精确合同缺口。本次§9–§11修订待独立审查与用户认可；原批准不覆盖这些差异，在此之前不按修订合同继续受影响的SDK-R1实施，也不开放replacement production source。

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

## 2. 角色、页面与唯一运行输入

业务角色仍为Tool、Middleware、Consumer，但角色不决定页面owner。Host拥有统一运行页：backend/Consumer选择、`Load Configuration`行与source picker、existing/import入口、统一`Run`按钮及大型运行状态modal。攻击Consumer只贡献其运行选项UI（43499的CPU/尝试次数）、可选modal内容、带注解的root Operation；其Q字段生成配置/Artifact source slots；Tool无UI。用户可选择的package source Provider必须在Host的`Load Configuration`流程贡献自己的Compose界面（如Extractor、未来在线源）。现有existing/import由Host直接提供；无界面的自动生成或Host内建入口只有在Host/KSP实际生成并拥有时才作为内部入口加入，不用package manifest声明身份。Provider交付typed Document或受管Artifact，负责输出内容正确性；Host不从Consumer取得特殊context/coordinator，也不让core枚举或调用Provider。

每个逻辑Plugin仍是安装与生命周期单位，Content Module不是独立插件；`.glplugin.zip`仅为安装事务包。Host通过source point和声明的type/domain发现、准入Provider；Provider、通用Tool及data-only内容可独立分发。Consumer与Provider仅共享type contract，不形成Consumer→Provider实现依赖。

**唯一运行输入**是root Operation的单一typed request `Q`。配置、Artifact refs和执行选项均为`Q`的字段，Host只用KSP编码及ref collector提取并冻结它们；不保留`ConsumerLaunch`或`OperationInvocation`平行ref列表。`Load Configuration`阶段，Host可为Q中多个由generated request schema声明的source slot分别选择或生成输入；临时选择按slot identity关联，Consumer的窄`ConsumerInputAssembler<Q>`将该映射与options组装为`Q`。这些页面选择只是组装输入，不形成第二个运行引用权威。Provider产出、repository/Artifact提交及校验必须在用户点击`Run`前完成；Run只读取已完成的选项与引用，调用assembler构造Q，再由generated client校验。Run拒绝缺少必需字段、类型/owner/domain不符或DRAFT ref。Run worker用同一生成binder从冻结值还原`Q`并注入已预解码的Document后调用root `method(request)`；该形状保持现有KSP单参数接口，不另加Operation参数，也不让worker读取页面state。

## 3. Configuration repository合同边界

需要持久结构化configuration的type owner必须贡献唯一repository，负责：

- create/read/update/delete；
- authoritative file bytes与Document的双向转换；
- validation、import/export、structured edit和fork；
- metadata projection、package resource projection和selection兼容信息。

Host只提供controlled directory、package-root retention、metadata database/catalog transaction、picker、staging、digest、fsync/atomic commit及corruption isolation，不解释字段或格式。配置文件bytes是内容authority，Document是按需解码快照。

package-backed、用户导入、Middleware输出和编辑fork进入同一typed query view，但保持不同物理owner。编辑package record先fork；卸载只令package record unavailable，不删除Host-owned records。

最低选择语义已经确定：

- `PINNED`只解析固定精确ref；缺失即阻断，不静默替换。
- 43499的Host source flow使用`AUTO`时先选同一精确target fingerprint下verified/preferred记录；无匹配时展示兼容source。其它Consumer不被强制采用AUTO。
- 完整有效结果保存、选择并继续；完整但有warning先确认；recoverable partial只保存为不可攻击draft；完全失败不创建正常记录。
- last-known-success/preferred只可由同一精确target的持久合法terminal更新；panic、reboot或缺失terminal仅产生`ABRUPT_END_UNKNOWN`，不反推configuration有效性。

候选排序/平局规则、repository精确接口和迁移数据形状仍待下一轮exact design。

## 4. UI、state与i18n

Host提供KMP Compose统一运行页、source picker、configuration catalog、Run按钮、modal、navigation、MessageRegistry和平台adapter。Consumer options UI及可选modal内容是Host page的受控slot；Provider UI在Host source flow有独立session。Host协调选择与提交，插件仍拥有自身字段、校验及输出语义。Tool无UI；`PluginStateComponent<T>`保留插件setting的type/default/validation，Host只持久化。43499 CPU/尝试次数可进入`Q`，但不写入configuration文件，除非格式明确要求。

运行modal随run lease而非options/provider Composition存活；关闭或更新页面不会替已接受运行释放generation。pending decision、progress、terminal的exact UI消费合同留H6确定，不在SDK提前制造controller。

## 5. Operation、Extractor与Custom

需要跨插件或被Custom调用的能力必须进入正式Operation surface；私有helper不通过反射自动公开。公开的核心攻击入口、NativeBinding、JNA-backed address read/write等均由提供者插件拥有实现和native生命周期。

Extractor Tool额外发布`ExtractionCatalog`，列出stable content id、输入/输出type、algorithm id及完整OperationRef。Provider和Custom调用同一operation implementation；目录不复制算法。

Custom是消费Lua、JavaScript或WebUI输入的Consumer，只使用当前RunHost的OperationRegistry。`AllCompatible`冻结当前PluginSet在所选domain的兼容surfaces，`Explicit`只缩小closure，不是权限后门。Host不发布任意JVM reflection或脚本专用实现。

## 6. Attack Consumer与RunTransport边界

攻击Consumer的root Operation可被Custom直接调用，但不单独等于GhostLock产品成功。Host冻结root Operation的单一typed request `Q`、其中引用的configuration/artifact文件snapshot、Payload/Finish和精确plugin/module closure；攻击协调器到达root execution point后执行Payload，并按公共合同执行Finish。

`RunTransport`只承载取消/终止、correlated typed decision request/response、必要phase/progress和唯一terminal。配置/Artifact大字节走workspace/PFD，日志走日志adapter，不在Transport复制。

Host在危险entry前持久化`RunAttempt STARTED`。合法terminal必须在必要产品事实和cleanup后持久化；无terminal的设备/worker消失在恢复时只能成为`ABRUPT_END_UNKNOWN`。任何已进入native的未知结果均不自动重试。

## 7. 被取代接口

| 旧SDK目标 | 处置 |
| --- | --- |
| `Backend`、`PreparationTool`、`Extractor`、`Custom`互斥core bean种类 | 由Tool/Middleware/Consumer角色及普通贡献取代 |
| Host顶层Backend/Custom UI与Tool页面 | 由Host统一运行页、Provider source UI、Consumer options/modal slot、Tool无UI取代 |
| Host `ConfigurationManager`统一typed JSON、generated serializer与通用CRUD | 由plugin-injected repository和file authority取代 |
| Preparation直接把Document交给Host持久化 | Provider产出typed Document或Artifact；Host交给type repository或ArtifactManager持久化并取得ref |
| primary Operation outcome等于产品终态 | 由root Operation + Host Payload/Finish + cleanup共同终结取代 |
| 无RunTransport、用结果/callback兼任控制 | 由轻量RunTransport控制面取代 |
| Custom专用runtime/binding或反射后门 | 由普通Consumer + formal OperationRegistry取代 |

<a id="replacement-exact-contracts"></a>

## 8. Replacement exact contracts：设计边界

本批只冻结SDK业务合同及H3–H5迁移闭包。它不冻结H6的AIDL值模型、Transport超时、Payload/Finish编排或RunAttempt数据库形状；这些仍由后继H6 exact design回答。这里仅保留Host从统一Run动作提交root typed request `Q`的边界，不在当前SDK预造H6 controller或第二套运行器。

本次按CDA **EVOLUTION**处理。已核实当前App production没有v2 caller，只有Android ClassLoader instrumentation test；production仍走`diagnostic-v1`。因此最小安全迁移是一次破坏式替换未发布v2业务API，同时保留已工作的Plugin/Module/Extension/Service/Operation底座；双API、临时adapter或重写整个插件loader都没有真实消费者依据。跨进程Transport能力仍未知于本批实现，保持后继可逆决策而不提前冻结。

角色采用IntelliJ式“descriptor + extension point + contribution”，不再给每个业务名词建立Host分派器：

- **Tool没有core bean**。公开算法就是`ghostlock.operationSurface`；需要可发现目录时另贡献`ghostlock.extractionCatalog`。没有目录的编译器/工具链只发布Operation。
- **Middleware没有全局core bean**。SDK/Host声明并拥有`ghostlock.configurationSource` point；configuration type contract声明输出类型，供Provider依赖并用于source匹配。可选择的外部Provider贡献source factory及自己的UI，只有自动生成、core-hosted或Host builtin source可无UI。Host列出并打开兼容source，不由Consumer列举实现。
- **Consumer有`ghostlock.consumer` core bean**，因为Host必须列出backend、校验root Operation、装配options/modal slot与唯一request binder。
- **configuration type与repository合并为`ghostlock.configurationRepository` core bean**。需要耐久结构化配置的type只有一个owner和一个repository；不再并存Host `ConfigurationType` serializer与plugin repository两份权威。

因此“Tool/Middleware/Consumer”是调用拓扑，不是安装时互斥枚举。一个逻辑Plugin或Content Module可以同时贡献多个角色；ZIP边界不改变registry调用规则。

IntelliJ类比只用于检验职责：[Action](https://plugins.jetbrains.com/docs/intellij/plugin-actions.html)提供可由菜单、工具栏等触发的功能入口，不要求每项功能绑定同一种按钮；[Tool Window](https://plugins.jetbrains.com/docs/intellij/tool-windows.html)承载插件页面，不决定业务执行语义；[Extension Point](https://plugins.jetbrains.com/docs/intellij/plugin-extension-points.html)由需要扩展的插件定义、由依赖它的插件贡献实现；[Service](https://plugins.jetbrains.com/docs/intellij/plugin-services.html)封装可复用逻辑并由相应scope管理。因此43499 Consumer贡献options与root Operation，Host拥有统一运行页和source point；GhostLock的Android `IRunHost` prepare/start是跨进程资源生命周期，不等同业务prepare，不从类比导出新Action/ToolWindow框架。

## 9. 精确manifest bean

### 9.1 Host core points

| point | contribution | 精确职责 |
| --- | --- | --- |
| `ghostlock.consumer` | root `OperationRef`、Consumer input assembler、由Q生成的request-slot descriptors/binder、options UI factory、可选modal content factory | Host backend选择与Run装配；不列Provider或复制ref列表 |
| `ghostlock.configurationRepository` | type owner factory、可选editor、明确选择的持久化实现 | 唯一type语义owner；仅耐久结构化配置需要 |
| `ghostlock.configurationSource` | Host-owned source contribution point；type/domain/output kind、单个交互source factory/session；package来源均提供Compose内容 | Host source picker准入；Provider依赖共享type contract，不依赖或注册Consumer-owned point；Provider负责Document或Artifact正确性 |
| `ghostlock.extractionCatalog` | 可选Tool目录 | 目录映射正式Operation |
| `ghostlock.configurationResource` / `ghostlock.artifactResource` | package resource | Host builtin与data-only只读投影 |
| `ghostlock.operationSurface` | KSP生成descriptor/dispatcher/client/binder | 单一typed `Q`与运行ref collector |

删除旧Backend/Preparation/Extractor/Custom及Host typed JSON双authority。`ghostlock.configurationSource`是SDK/Host-owned point，Provider在自己的module contribution中注册source；Consumer bean不含source ids、Provider class或Provider调度方法，也不拥有source point。Provider依赖共享type contract，Host source point按精确输出type/artifact kind与domain过滤，并在exact PluginSet generation中构造source session；缺少type owner依赖、输出不匹配或domain不兼容的source拒绝准入。UI插件代码运行于主进程；攻击Operation及native在隔离worker装载，Host跨边界只传冻结编码值、ref和文件，不把Compose对象或主进程插件实例传入worker。受信插件可能误用进程内能力，此合同以准入、scope和运行隔离防止误接线，不宣称细粒度恶意代码沙箱。

### 9.2 运行与source精确形状

```kotlin
interface ConfigurationDocument
interface ConsumerOptions

sealed interface SelectedSourceInput {
    data class Configuration(val ref: ConfigurationRef<*>) : SelectedSourceInput
    data class Artifact(val ref: ArtifactRef) : SelectedSourceInput
}

data class SourceOpenInput(
    val slot: RequestSlotDescriptor,
    val target: TargetFingerprint?, // Host已选定；无target的slot为null
)

interface SourceContext {
    val identity: ExactExtensionRef
    val plugin: PluginContext
    val executor: OperationExecutor
}

interface ConfigurationSourceFactory<T : Any> {
    val outputClass: KClass<T>
    fun open(input: SourceOpenInput, context: SourceContext): ConfigurationSource<T>
}

interface InteractiveConfigurationSourceFactory<T : Any> : ConfigurationSourceFactory<T> {
    override fun open(input: SourceOpenInput, context: SourceContext): InteractiveConfigurationSource<T>
}

interface ConfigurationSource<T : Any> : AutoCloseable {
    suspend fun produce(): SourceResult<T>
}

interface InteractiveConfigurationSource<T : Any> : ConfigurationSource<T> {
    @Composable fun Content()
}

data class SourceArtifact(
    val kind: String,
    val mediaType: String,
    val displayName: String,
    val payload: ReadablePayload,
)

sealed interface SourceResult<out T : Any> {
    data class Complete<T : Any>(val value: T, val issues: List<ConfigurationIssue>) : SourceResult<T>
    data class Partial<T : Any>(val value: T?, val issues: List<ConfigurationIssue>) : SourceResult<T>
    data class Failed(val code: String, val message: String) : SourceResult<Nothing>
    data object Cancelled : SourceResult<Nothing>
}

interface ConsumerOptionsSession : AutoCloseable {
    @Composable fun Content()
    fun options(): ConsumerOptions
}

@JvmInline value class RequestSlotId(val value: String) // generated from the root request schema

interface ConsumerInputAssembler<Q : Any> {
    fun build(sources: Map<RequestSlotId, SelectedSourceInput>, options: ConsumerOptions): Q
}

interface RootRequestBinder<Q : Any> {
    fun encode(request: Q): EncodedOperationRequest
    fun hydrate(request: Q, resources: RunResources): Q
}
```

`implementationClass`就是本source贡献的唯一factory；不另设`uiFactoryClass`、第二个UI实例或状态同步接口。每个package source的factory必须实现`InteractiveConfigurationSourceFactory<T>`，其`open`返回的同一`InteractiveConfigurationSource<T>`实例同时持有输入状态、渲染`Content()`和执行`produce()`；schema拒绝旧`uiFactoryClass`字段，PluginSet admission在显示picker前检查factory接口、所属module/loader及`outputClass`（CONFIGURATION等于type owner repository的`documentClass`，ARTIFACT等于`SourceArtifact::class`），打开后还检查返回session接口。package manifest不含`sourceKind`，也没有可自报的无UI例外。Host existing/import直接走repository/ArtifactManager；日后若KSP或Host确实生成免UI入口，其身份来自该生成路径本身，不经package contribution或普通插件的自称。这里的泛型T只允许所声明type owner的`ConfigurationDocument`具体类或SDK的`SourceArtifact`，不能是Consumer Q、现成ref或任意值；Host按manifest output kind/type或artifact kind校验运行结果，错型拒绝且不发布。

`SourceOpenInput`由Host从正在编辑的generated slot构造，包含该slot的精确id、输出type/kind、domain及Host已经确定的可选target fingerprint；不是Consumer传来的Provider context。`SourceContext`只提供exact贡献身份、UI_SESSION `PluginContext`（含message访问）及当前generation绑定、由Host持有的有限`OperationExecutor`；它只接受generated typed Tool client/request/domain，经Host冻结显式输入、打开普通child `RUN_SESSION`、等待一个结果并关闭；child的RUN_SESSION与dispatcher由Host run runtime持有，UI_SESSION不构造它们，也不取得`OperationRegistry`或RUN_SESSION scope。此处不定义H6跨进程carrier。它不含configuration repository、ArtifactManager、Host storage或run worker。Provider在`Content()`中编辑自己的表单状态（43499 Extractor例如输入设备/提取参数，在线Provider例如账号或查询条件）；UI动作不得自行发布结果或启动产品Run。Host的“完成来源”动作对当前session调用一次`suspend produce()`；它读取同一实例最新输入快照，内部可通过`SourceContext.executor`调用已准入Tool Operation或自行访问其被允许的在线服务，返回唯一`SourceResult<T>`。Host不解释Provider字段，也不把Extractor特别嵌入core。

Host打开source时持有当前PluginSet generation lease，先创建source child executor owner，再调用factory.open，最后挂载Composition；重组只重调`Content()`，不重建source或隐式调用`produce()`。同一session的`produce()`串行且至多一个在途；用户重试可在上一次完成或取消并终结后对仍打开的同一session再次调用，输入保持由Provider负责。Host只消费当前session与当前slot的返回结果，切换slot、关闭页面或更新generation后到达的旧结果丢弃；取消在途生产时协作取消其child Operation/网络工作，等待child工作终结并清理；若native不响应取消，保留其generation lease直至实际终结或worker处置，不假定已回滚。Host先detach Composition，再停止接收child调用并取消/终结child RUN_SESSION、关闭source session及UI_SESSION services，最后释放generation lease；关闭异常聚合，不跳过后续资源。已接受Run持有独立lease，不由source关闭。

`Complete(ConfigurationDocument, issues)`的issues只表达Provider可确认warning；Host先请用户确认这些warning，再交匹配type owner repository独立验证和原子commit。repository的`Rejected(issues)`表达不可发布的语义/格式失败，不能由Host的warning确认绕过；`Partial`的issues说明未完成原因，仅在type合同允许recoverable partial且有可保存Document时可提交DRAFT，从不作为可运行选择。`Complete(SourceArtifact, issues)`的payload是只读流，内容和元数据由Provider负责；Host在session仍活跃时读取并经ArtifactManager受控staging、kind/digest核验、原子发布后才取得`ArtifactRef`，随后释放payload/session；Artifact不得以partial发布为可运行ref。`Failed`、`Cancelled`、异常、warning拒绝或结果不匹配均不设置slot ref，不发布正常记录，Host显示可重试错误并保留已存在的独立slot选择。成功发布后Host只按原generated slot id保存完成ref，后续Run的唯一引用authority仍是Q的generated collector；source session自身不进入Run。Host builtin existing/import入口分别直接使用repository/ArtifactManager，不伪造Provider factory或source UI。

`ConsumerInputAssembler<Q>`由Consumer实现并在bean中声明，且其`build`必须返回该root Operation声明的`Q`；`SelectedSourceInput`是Host按generated `RequestSlotId`选中的exact `ConfigurationRef`或`ArtifactRef`，不是任意Document。`@RequestSlot(id: String, required: Boolean = true, artifactKind: String = "")`标记在Q的配置/Artifact ref字段上；KSP仅从单个现有`@GhostLockOperation` request DTO及这些字段生成descriptor `requestSlots[]`。`ConfigurationRef<T>`字段的类型参数给出CONFIGURATION的精确type id；非泛型`ArtifactRef`字段须由非空`artifactKind`给出ARTIFACT的精确kind；标记给出slot id与required/optional，root Operation给出可执行domain。descriptor不由Consumer手写，也不新增第二个request形状、反射或通用生成pipeline。Admission验证slot id唯一、注解字段与生成descriptor一一对应、owner/type/kind/domain可解析；source仅在输出type/kind和domain匹配且factory/session满足交互合同才可选择。Load Configuration以生成slot id作key，只允许将匹配slot的已完成ref交给assembler。例如`Q(@RequestSlot(id="profile", required=true) val profile: ConfigurationRef<ProfileType>, @RequestSlot(id="symbols", required=false, artifactKind="symbols") val symbols: ArtifactRef?, val options: Options)`生成两个互不混淆的slot descriptor：`profile`为必需CONFIGURATION/ProfileType，`symbols`为可选ARTIFACT kind `symbols`，二者各自使用root Operation的可执行domain。Host先把ProfileType source/import提交结果存成profile ref，再把kind为`symbols`的既有或source生成managed Artifact存成symbols ref；两份完成选择以各自slot key交assembler，assembler组出同一个Q。KSP binder从Q编码并收集这两份ref，Host核对collector与Q、冻结对应bytes，RUN_SESSION按ref字段核验并预解码/绑定Document，最后仍由唯一dispatcher调用`method(request)`。缺必需profile时Run拒绝；缺可选symbols时Q按其可空字段规则构造；任何第二份run ref list均不存在。Provider产出和提交属于Load Configuration，Run只能消费已完成引用与选项，不得启动Provider、提取或下载。`RootRequestBinder`由KSP根据单个`@GhostLockOperation` request DTO生成；缺失/多余/owner不匹配在编码准入失败，不提供万能反射或UI state扫描。`encode`沿用现有`EncodedOperationRequest`唯一ref collector，Host对编码值与collector交叉校验，拒绝未收集或额外引用；没有`ConsumerLaunch.configurations/artifacts`或`OperationInvocation`第二列表。`hydrate`只在destination RUN_SESSION执行：先对冻结ref做type/revision/digest检查并由type owner的run decoder预解码，再填充`Q`中显式标注`@RunDocument(fromRef = "profile")`的派生字段；该字段不进入编码值和ref collector，编码端必须为空，且只能从指定ref导出；不改变方法的单参数签名。若DTO只有ref字段，则仍按ref传递且Operation显式从`RunResources`读取；binder不凭字段名猜测注入。`@RunDocument`字段要求同一个Q类有匹配的ConfigurationRef字段及可空Document字段，KSP验证owner/type并在目标端生成copy/constructor填充。KSP当前已强制单request参数，dispatcher生成的调用为`method(request)`；因此新增binder必须在该调用之前完成，而不能凭空要求第二个参数。类型/owner/编码/解码失败须在service/native构造前拒绝。

Host `Load Configuration`流程按KSP生成的`requestSlots[]`分别取得已完成输入：选择existing/import，或运行用户选择的Provider source，完成type repository提交（Document）或ArtifactManager保存（Artifact）。每个package source贡献都必须提供带Compose session的单个交互factory；manifest不承载`sourceKind`或免UI身份。Host existing/import是直接入口，未来真正由Host/KSP拥有的无UI入口在内部生成，不由安装包声明。warning确认、partial DRAFT、失败零发布依照type合同处理；Artifact输出由Provider确保内容正确，Host只管受控文件与digest。用户点击`Run`后，Host只读取已完成的slot引用与Consumer options，调用Consumer assembler构造并校验`Q`，冻结其ref collector所得资源与bytes、exact closure、Payload/Finish及locale/domain；Run不得启动Provider生产、提取或下载。source session关闭逆序释放其UI/Operation children；运行已接受后由独立run lease持有generation与资源。Host物理`IRunHost.prepare`保留其跨进程资源准备意义，不出现通用插件业务prepare。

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
    suspend fun create(request: ConfigurationCreate<T>, attribution: HostConfigurationAttribution): ConfigurationCommitResult<T>
    suspend fun update(request: ConfigurationUpdate<T>, attribution: HostConfigurationAttribution): ConfigurationCommitResult<T>
    suspend fun fork(ref: ConfigurationRef<T>, attribution: HostConfigurationAttribution): ConfigurationCommitResult<T>
    suspend fun delete(ref: ConfigurationRef<T>): ConfigurationDeleteResult
    suspend fun import(source: ConfigurationImportSource, attribution: HostConfigurationAttribution): ConfigurationImportResult<T>
    suspend fun export(ref: ConfigurationRef<T>, sink: ConfigurationExportSink): ConfigurationExportResult
    suspend fun resolve(request: ConfigurationSelectionRequest): ConfigurationSelectionResult<T>
    suspend fun setPreferred(request: ConfigurationPreferenceUpdate<T>): ConfigurationPreferenceResult<T>
    fun decode(snapshot: FrozenConfigurationSnapshot): T
    fun encode(document: T, sink: ConfigurationBytesSink): ConfigurationEncodingResult
}

/** Host-derived per-call values; Provider results carry no attribution fields. */
data class HostConfigurationAttribution(
    val origin: ConfigurationOrigin,
)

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

`ConfigurationStorage`以一次stage为一次发布尝试，不接受尚未发布的`FrozenConfigurationSnapshot`作提交输入。最小物理接口如下；它取代当前源码中`stage(typeId, displayName): ConfigurationBytesSink`加`commit(typeId, expectedRevision, snapshot)`的断裂组合，后者没有地方传入record的target、状态和origin，也不能从一个已存在的snapshot取得本次stage字节。

```kotlin
interface ConfigurationStorage {
    suspend fun read(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot?
    fun stage(typeId: ConfigurationTypeId): ConfigurationStage
    suspend fun remove(ref: ConfigurationRef<*>): Boolean
}
interface ConfigurationStage : ConfigurationBytesSink, AutoCloseable {
    suspend fun commit(request: ConfigurationPublication): ConfigurationStorageResult
    // close: 未成功发布时丢弃stage；成功后只释放handle
}
data class ConfigurationPublication(
    val previous: ConfigurationRef<*>?, // null=create；update必须为当前record的exact ref
    val displayName: String,
    val target: TargetFingerprint?,
    val state: ConfigurationRecordState,
    val origin: ConfigurationOrigin,
    val available: Boolean,
    val verification: ConfigurationVerification,
    val repositoryMetadata: ByteArray?, // type owner的opaque namespaced projection
)
sealed interface ConfigurationStorageResult {
    data class Published(val ref: ConfigurationRef<*>) : ConfigurationStorageResult
    data class Conflict(val current: ConfigurationRef<*>?) : ConfigurationStorageResult
    data class Failed(val code: String) : ConfigurationStorageResult
}
sealed interface ArtifactIngestResult {
    data class Committed(val ref: ArtifactRef) : ArtifactIngestResult
    data class Failed(val code: String) : ArtifactIngestResult
}
```

Host在每次repository写操作时随请求传入`HostConfigurationAttribution(origin)`；这不是Provider结果字段，且Provider的`SourceContext`没有repository/storage调用路径。Provider结果的origin由source coordinator从当前被选中的exact contribution identity生成；exact target与READY/DRAFT仍由同一Host调用中的既有`ConfigurationCreate/Update.target/state`传入。Repository按自身既有验证语义处理Document与这些Host值，并将来源及验证结果带入唯一`ConfigurationPublication`；storage只校验其与type namespace、previous ref、target及state的约束，不另造来源或验证结论。 `ConfigurationVerification.VERIFIED`仅表示type owner的既有验证逻辑明确证明该不可变内容对publication中的exact target有效，不表示攻击成功、Provider自报Complete或用户确认warning。若既有验证不能证明exact target/内容，Repository必须发布`UNVERIFIED`，不能由Host提升。用户导入在未编辑时直接写exact input bytes，其他创建/编辑由repository `encode`写入。`ConfigurationOrigin`须表达package、用户导入、Provider的exact source identity、fork和用户创建；旧`Preparation`命名在replacement API中转成Provider来源，不额外建source追踪表。Host从stage计算digest、分配create的record id或update的下一revision并加created/updated时间；只在同一type namespace受理previous、origin、target和opaque metadata。`previous`的revision与digest构成update CAS，若另一个更新已发布则返回当前ref且此次stage零发布。preferred由现有`setPreferred(target, expectedRevision, ref)`的独立selection CAS维护，只有已发布且同type/exact-target的READY ref能成为preferred；record的`preferred`是同一catalog快照的投影，不能作为另一个可写权威。Host的record事务一并发布不可变bytes、common envelope及repository metadata；读者只见旧整体或新整体。`close()`、校验拒绝、CAS冲突、异常和任意写入中断均回收未发布stage，孤儿bytes由Host回收，不返回可选择ref。Package-backed bytes仍只读，编辑走fork。

`ArtifactManager`增设`ingest(kind, displayName, mediaType, payload: ReadablePayload): ArtifactIngestResult`，只给Load Configuration的Host source coordinator和需要受管Artifact的type repository调用；Provider不取得manager。`Committed(ref)`仅在受控stage流复制、kind校验、digest计算、不可变bytes与catalog一同发布后返回；`Failed(code)`表示零可见发布，stage/孤儿bytes由manager清理。调用方拥有`ReadablePayload`，manager只关闭其打开的reader，Host保持source session和generation lease直到reader关闭、ingest结束，再关闭session。用户取消、warning拒绝、结果kind不匹配或`Partial(SourceArtifact)`均不调用ingest；复制/提交中断则不设置slot ref并保留旧选择。此API不做Provider内容语义验证，也不要求预先把KO或其它大文件变成`ByteArray`。

### 11.2 bytes、Document与revision

- 每个record revision的内容authority是一份不可变bytes对象；`ConfigurationRef`至少包含type、record id、revision和digest。
- `read()`每次从指定revision bytes解码成新的typed Document；Document只在同一PluginSet/loader内传递，不能作为数据库值或跨进程参数。
- 用户导入成功时，未编辑的revision保留exact input bytes。结构化编辑、Middleware产出或fork由Repository重新序列化为新revision；旧revision仍可导出/比较，直到其retention允许回收。
- package record的bytes留在sealed plugin root，catalog只存projection；它只读且随插件版本exact identity可用。编辑package record必须fork为Host-owned record。
- data-only插件、用户导入、Middleware产出和编辑fork经同一Repository查询，不另建“配置管理插件”。卸载data-only插件只使其projection unavailable；Host-owned records不随代码插件卸载删除。

`TargetFingerprint`是`(scheme, value)`两个稳定字符串的不可解释值；exact equality必须同时相等。生成规则由type/Consumer contract拥有，Host只比较和索引，不从设备字段猜测兼容。

Common envelope只保存跨插件必须一致的字段：type/ref、revision/digest、origin、display name、availability、verification、`READY|DRAFT`、exact target fingerprint、created/updated时间；preferred由同一catalog的per-type/exact-target selection指针派生，不另存可分叉的record标记。插件特有metadata由repository作为opaque namespaced projection随本次事务写入；Host不据此解释配置。

### 11.3 commit和失败

`ConfigurationCommitResult`只有：

- `Committed(ref, issues)`：bytes、envelope与metadata均已原子可见；preferred更新由独立的`setPreferred` CAS报告；
- `RevisionConflict(current)`：零发布；
- `Rejected(issues)`：零发布；
- `Failed(code, message)`：staging回收、零发布。

43499 Provider只把typed Document及Complete issues交给Host source coordinator；Host不解释Document字段，而依据当前source session的exact Provider contribution identity与Host已选定的exact target构造per-call attribution，再调用其type owner repository完成校验、warning确认后的commit并取得ref。warning先由Host请求用户确认；确认只允许继续，并不提供verification证据。Repository的既有验证若明确证明内容适用于该exact target，可把READY publication标为VERIFIED；不能证明时仍可按type语义发布READY/UNVERIFIED。recoverable partial只能以DRAFT/UNVERIFIED提交；total failure不调用repository。用户拒绝warning即零发布。Repository抛出异常等同`Failed`，不得留下正常record。

来源和verification转换固定如下：用户新建与用户导入默认为`UNVERIFIED`，分别记`UserCreated`与`UserImport`；导入即使通过解析也不隐式变成目标已验证。Provider Complete在warning获确认后仍由type owner既有验证逻辑决定verification：只在其明确证明immutable content适用于request exact target时记Provider exact identity与`VERIFIED`，否则是Provider exact identity与`UNVERIFIED`；Partial恒为DRAFT/UNVERIFIED。对已有record的普通update保留原origin，并由Host显式传回原target/state；DRAFT不得因request默认值自动提升READY，只有type owner既有验证确认可运行且Host明确请求时才可升级。内容bytes或exact target有变化时verification重置为`UNVERIFIED`，只有display name变化时保留verification。Fork创建新origin `UserFork(previous record id)`；由于fork初始bytes和target与源revision完全相同，继承其verification，后续内容/target更新再重置。RunAttempt结果不修改configuration verification。Host不得让Provider请求伪造、覆盖已有record来源，或把update/fork当作新Provider产出。revision CAS冲突及validation/commit失败均零发布，原record的origin、verification与preferred不变。

43499调用链：Host页面选择43499 backend和`AUTO`，以exact target fingerprint查询type repository。若无READY候选，Host source picker列出同type/domain的Extractor Provider；Provider在自己的Compose UI取得输入，调用通用Extractor Tool Operation，返回`Complete(ProfileDocument, issues)`。Host从picker选中的exact contribution ref生成`HostConfigurationAttribution(origin=Provider(exact identity))`，并在同一repository request传入本次exact target及READY state；warning先显示确认，type owner既有验证明确证明内容适用于该target时，publication才是VERIFIED，否则仍UNVERIFIED。partial由Host传DRAFT，始终UNVERIFIED；failed/cancelled/warning拒绝零发布。Host按generated request-slot identity记录每个已完成选择；profile `ConfigurationRef`与该root Q schema声明的任何其它配置/Artifact slot分别关联，交Consumer assembler与options合成Q，不压成单个source参数或另存运行引用表。Provider产出与提交须在Run前完成。点击Run后Host仅校验并冻结Q的generated collector所得refs/bytes、exact closure、Payload/Finish，再持有独立run lease；worker在RUN_SESSION先用同一repository的decoder预解码，再hydrate Q，最后由dispatcher调用`method(request)`；43499 Kotlin/JNA/native到达root点后走Payload/Finish。UI可关闭而run lease继续到terminal/UNKNOWN disposition及cleanup。未来在线Provider走同一source/result/commit边界；用户导入走Host picker与repository.import，不经过Extractor；Host existing/import无需source UI，未来实际由Host/KSP拥有的自动入口才可直接产出。Provider失败无配置；warning拒绝零发布；DRAFT不可攻击；危险entry后设备消失仅`ABRUPT_END_UNKNOWN`。

43284路径：当前build-time `.incbin` KO仍嵌在native，不由Host冻结为外部`ArtifactRef`。仅另行批准未来外部KO迁移时，才在Load Configuration由Provider产出受管Artifact、Host校验type/digest并提交ArtifactRef供Q使用；不要求KO变成`ByteArray`或`ConfigurationDocument`，也不让43499的AUTO、warning或Provider流程强加到43284。实际43284 Payload/Finish和设备结果仍按其真实caller及后继H6/真机门验证。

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

`setPreferred`以`(type, exact target fingerprint)`为selection key并要求expected revision；一次transaction至多保留一个preferred ref，也可以显式清空。冲突返回当前selection且零修改。PINNED ref/run mode属于Host页面状态或root `Q`，不借preferred字段伪装；preferred只影响AUTO。

`AUTO`只考虑`READY`、available、同type、exact target fingerprint的record。Repository按以下公共tuple降序排列：

1. 当前唯一`preferred`；
2. 同target最后一次durable legal success时间；
3. `VERIFIED`高于`UNVERIFIED`；
4. revision更新时间；
5. record id只用于稳定显示，不用来偷偷决定语义平局。

前四项仍完全相同则返回`NeedsChoice`；没有候选返回`NoCandidate`。仅43499的Host AUTO flow在无候选时查询同type/domain的source contributions；其它backend可直接使用其必需输入。Repository不自行选择Provider；Host只按声明过滤并展示，不解释Provider内部算法。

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

admission要求catalog class属于声明module，entry id在该catalog内唯一，Operation属于同一插件已admit surface，request/success类型与entry一致，输出repository在dependency closure可见。对typed Provider，KSP生成的source client及其request/result owner也必须在Host固定generation内可见；不同source/destination loader的round-trip是准入测试。Catalog仅公开目录，不复制算法；Provider经Host source `OperationExecutor`的typed client到达child RUN_SESSION的同一正式dispatcher；Custom在其已接受RunHost RUN_SESSION使用受同一descriptor约束的dynamic value路径。Source UI不得获得可直接dispatch的`OperationRegistry`，且executor拒绝任何Consumer root Operation（包括公开给Custom的攻击root）；攻击launch仍只经RunHost。

Custom插件贡献Consumer options及root Operation；Host仍拥有运行页。脚本解释器可在其RUN_SESSION service中把Lua/JavaScript/WebUI动作映射到当前冻结的OperationRegistry；底层NativeBinding/JNA函数只有显式标为Operation后才能调用。没有reflection扫描、脚本专用binding或Host native后门。

## 14. Loader、scope与失败隔离

- repository factory属于其声明module；它在主Host PLUGIN scope构造具有storage/catalog能力的repository，在run destination以同一贡献身份构造只有frozen decode能力的RUN_SESSION decoder。两种context不可互换，均不得泄漏Document或Class到下一generation。
- Host运行页从exact extension identity装配Consumer options与Provider source UI session。已打开页面在更新安装后继续使用旧PluginSet；已接受run另持有独立lease。
- `ServiceScope.PREPARATION_SESSION`随整套Preparation API删除；Provider UI属于Host source `UI_SESSION`，算法执行使用普通child `RUN_SESSION` Operation。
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
| `BackendUi*` / `CustomUi*` /两种draft | Host统一运行页 + Consumer options/modal slot + Provider source UI |
| `PluginUiContext.configurations/preparations` | Host source coordinator/type repository/ArtifactManager；插件UI取窄context |
| `ConfigurationManagerImpl` generated serializer/typed JSON | repository admission + Host `ConfigurationStorage` primitives |
| `PreparationRunner` / `PreparationManager` | 删除；Host source flow调用Provider/Tool并经type repository或ArtifactManager提交 |
| `FrozenRunResources.configuration()` Host反序列化 | freeze authoritative bytes；destination由同一repository factory的RUN_SESSION decoder解码，H6再冻结跨进程carrier |
| manifest schema、semantic validator、core point常量 | 同批替换并拒绝旧point |
| cached ordinary Extension instance用于UI | Host按exact source/Consumer UI贡献构造独立session并跟踪Composition |
| API dumps、KSP fixtures、testkit、sample manifests、Host tests | 同批更新到replacement；不保留旧ABI测试 |

`ArtifactManager`既有import/open/export/snapshot/delete保留，增加Provider payload的窄ingest；Operation KSP/dispatcher、ExtensionArea、ServiceContainer、PluginState、MessageRegistry、module loaders和PluginSet lease原样复用，除非实现新合同所需的最小签名变化。Android AIDL、production Diagnose、Payload/Finish与Transport不在这个source批偷跑。

## 16. 分阶段验证与批准边界

### SDK source批

- schema/admission正反例：新core bean、consumer-owned session point、普通ExtensionArea lookup零构造拒绝、contract loader、旧point拒绝；
- ABI dump：只出现replacement接口；
- KSP/operation test：Extractor catalog和Custom均到达同一dispatcher；
- typed Operation client test：不同source/destination loader下request/result round-trip，malformed/owner/success-type mismatch在repository前拒绝；
- repository test：exact-byte import、decode新对象、create/update/fork/delete、stage闭合、完整envelope/opaque metadata原子发布、旧revision CAS冲突与写入中断零发布、selection独立CAS、package projection、uninstall retention、draft和零发布失败；主repository与destination decoder对同bytes round-trip一致，run context无法取得live storage/catalog/picker；
- UI test：package source无`sourceKind`、Host existing/import直接入口、Provider Complete warning确认/拒绝与Partial DRAFT、Consumer options/modal slot、exact identity、Composition detach和source session关闭顺序；
- executor test：只裁剪Host source generation、update期间不重绑、并发execute、caller cancel、UI close race、native不响应保留generation及cleanup failure；
- artifact ingest test：SourceArtifact流复制、slot kind不匹配、reader或提交失败的零发布、source lease持续到reader关闭；
- Host integration：需结构化配置却无repository时backend隔离，43499 AUTO/PINNED及source分支、统一Run拒绝/冻结、单一Q与ref collector一致、固定PluginSet更新不重绑。

### 后继H6批

H6另行精确定义Frozen run、Payload/Finish、RunAttempt、RunTransport的值模型、single-terminal、UI decision timeout/fallback、Android PFD/AIDL carrier和Desktop HOST实现；随后才允许AVD和真机门禁。SDK设计批准不等于这些后继合同或production source获批。

原SDK-R1设计已有用户认可；本次source factory/session、source manifest及storage/ingest合同修订须先经非作者critic及用户认可，才恢复受影响的SDK-R1 source实施。H6 source、AIDL cutover、Diagnose v2、AVD和真机继续`NOT_RUN`。
