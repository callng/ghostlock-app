# Host-v2：IntelliJ-style PluginManager集成设计

## 0. Scope

前置为[决策06](../plugin-architecture/design.md#p-backend-x-002-decision-06)与对应SDK exact replacement；本设计随决策06于2026-11-26获用户明确认可。当前`diagnostic-v1`仍是production truth；批准只允许在SDK前置批完成后按既定H批次实施，不表示Host source或cutover已经发生。

## 1. Installed payload, selection and recovery

Installer把builtin/imported ZIP在staging验证后原子rename到`plugins/<id>/<versionCode>-<target>/`。Android在提交前封存DEX/JAR code roots为只读，运行时用`DexClassLoader`；Desktop使用隔离JVM loader。目录扫描重建installed inventory，源ZIP不作runtime authority。

职责分开：

- installed目录：有哪些完整payload；
- `selections/<plugin-id>.json`：该id当前selected identity、last-known-good identity和来源；
- `disabled-plugins.txt`：每行一个disabled plugin id；
- derived inventory/index：可由目录扫描重建。

selection按plugin单文件临时写、flush、atomic rename，避免整库损坏影响所有插件。disabled文件同样原子替换；逐行只接受合法id。单条selection损坏只使该plugin installed-but-unselected并保留坏文件/提示；disabled文件整体不可读时本次启动fail-safe进入minimal Host且不加载external plugins，用户确认重建后才继续。

确定恢复规则：

1. 目录rename成功、selection提交失败：旧selection仍在；新目录显示installed-unselected。
2. 首次builtin目录已安装但selection缺失：seed reconciliation在minimal Host中选择App携带的最高compatible bundled identity；若id在disabled文件中仍保持disabled。
3. external selection缺失/损坏：不任意挑最高版，保持installed-unselected并让用户选择。
4. selection指向缺失/损坏payload：不加载；若last-known-good仍完整则safe mode提供显式rollback，未确认前不静默切换。
5. 新版本PluginSet成功解析并到达Host ready marker后，才把它记为last-known-good；启动crash marker使下次进入minimal Host。
6. builtin ZIP首次/升级也走同一staging、验证、rename和selection API；不从APK资源直接执行。

这不是全局catalog transaction；每项状态只有上述一个owner。

## 2. PluginSet, modules and loaders

Host启动或明确reload时读取installed inventory、selection、disabled、compatibility，解析main/REQUIRED/OPTIONAL完整module fragments和inclusive versionCode dependencies，构造固定PluginSet。

- required closure任一缺失、target/version不兼容或cycle：plugin unavailable；
- optional module依赖不完整：整个fragment跳过，point/extension/service/state/native/resource/i18n均不注册；
- only loaded module declarations进入registry；
- class visibility与dependency-first loader order冻结进PluginSet。

PluginSet持有所有成员安装目录直到UI_SESSION/plugin scopes逆序关闭；独立RunHost另持有其run snapshot closure。安装/update/enable/disable不热改当前set。reload先关闭旧UI sessions，再关闭plugin services/loaders，活动独立RunHost不被替换。

## 3. ExtensionArea, services, state and UI

每个PluginSet建立ExtensionArea；Host先注册core point bean schemas，再注册loaded module points/extensions。Point owner验证bean properties，ExtensionArea负责order、lazy construction、cache和optional failure isolation。

ServiceContainer按HOST/PLUGIN/UI_SESSION/PREPARATION_SESSION/RUN_SESSION scope懒创建并逆序close。OperationRegistry由`ghostlock.operationSurface` extensions建立：surface descriptor/dispatcher必须与同module的RUN_SESSION typed service和生成清单一致；Host不扫描方法、不维护脚本专用service。

PersistentStateStore按plugin/module/state id保存`@Serializable` JSON。serializer必须来自声明module loader；临时写+flush+rename。单文件损坏保留坏副本、恢复默认并只禁用该component。PLUGIN-scoped component在state dispatcher串行load/validate，随后收集StateFlow并串行持久化。

KMP shell列出Backend与Custom UI extensions，提供主题、统一MessageRegistry、navigation、state/config/artifact/services。PreparationTool不拥有Host顶层页面，由Backend/Provider UI调用。Backend UI自己查询backend-owned Provider point并嵌入Provider Compose。Android/Desktop只发布实际实现的平台services；不兼容extension在factory构造前不可见。

## 4. Configuration, Artifact and preparation

ConfigurationManager按SDK exact contract拥有record、origin、validation、selection、fork/delete/snapshot：

- package-origin identity包含plugin/version/target/resource id，payload留在被PluginSet持有的只读目录；
- user-import/preparation/user-fork JSON保存到namespaced data目录；
- metadata/index可重建，payload digest与availability可观察；
- package更新产生新record，不替换selection；disable/uninstall使旧record在下一PluginSet unavailable、selection missing；
- user fork不随package卸载；
- delete被active selection或snapshot占用时返回明确conflict，不悬空删除；
- run只消费已经物化的immutable snapshot bytes/digest。

Importer/Exporter是configuration type或backend-owned point的ordinary extensions。Importer结果、Extractor/Preparation typed output都经同一type generated serializer和validator；Exporter读snapshot并写Host picker输出。Extractor的公开catalog列出content/configuration type/algorithm及完整surface/operation identity；admission验证surface归属及operation result与configuration value class完全相同。正常Preparation在worker内打开并关闭子operation RUN_SESSION，Custom使用自己的RunHost session，两者调用同一typed算法实现类但不共享实例。不存在Storage插件或第二套provider配置仓。

ArtifactManager保存KO/firmware/raw/script/WebUI等file-backed bytes，metadata/index分离；snapshot为run/preparation冻结只读payload。

PreparationRunner冻结tool extension、request typed payload、input snapshots、selection expected revisions和精确module closure。worker有限blocking execute；stop可并发一次。Artifact writer只能seal成Host-owned未发布staging token。只有SUCCESS、request/current token仍有效、result tokens恰好匹配sealed set、所有validation/digest通过且selection compare-revision成功时，Host才一次发布该batch的configuration/artifact records与selection；cancel、FAILED/UNKNOWN、异常、process death、未seal、malformed result、close failure或revision race清除staging且全批不发布。

## 5. Backend RunHost snapshot and execution routing

Backend UI session从typed state/provider/config/artifact选择构造`BackendRunDraft`。Host要求primary request为non-null PluginDto，并用generated converter/serializer编码为OperationValue，不自己组装字段，并冻结：

- backend extension id、primary OperationRef、request/success OperationType；
- 当前PluginSet已解析的精确plugin/module dependency closure及loader order；
- 每个closure成员的plugin identity、module id、file digests、code/native/resource roots；
- configuration/artifact snapshot bytes与digests；
- execution domain、Host API identity。

execution routing：

- HOST：当前平台默认Host身份。Android production映射到现有App UID独立RunHost进程；Desktop Host可直接本地执行或内部创建child JVM，进程拓扑不进入插件API；
- SHIZUKU_SHELL：仅Android可用。Host为closure files及input snapshots打开只读PFD；shell复制到private disposable workspace并重验，绝不直接读取app-private path。

H5的HOST fixture把snapshot owner直接移交PluginRunSession；production Android把`HOST`与`SHIZUKU_SHELL`分别映射到现有App UID与Shizuku `IRunHost`生命周期，其中Shizuku由`prepare`接收metadata/PFD并在关闭input descriptors后单独拥有workspace。Desktop也只请求`HOST`，其Host自行选择本地或child JVM承载。各路径都按冻结顺序建立module loaders、RunResources、RUN_SESSION services与OperationRegistry，解析primary OperationRef并通过generated dispatcher调用一次。存活路径按primary invocation、dispatchers、run services、plugin/module services、loaders、workspace逆序close；materialize/hash/load/service/dispatch任一失败都在native entry前终止并清理。需要协作停止的已实例化service可实现RunSessionStopHandler，Host至多调用一次并同时取消operation coroutine。

Backend Kotlin拥有Flow和JNA load/call/close；`PluginPaths`只解析run workspace内本module声明的native。Host组合runtime/plugin report/cleanup facts；Shizuku再组合现有Binder/process事实。process death、malformed report和close failure保留UNKNOWN external effect，不冒充rollback或SUCCESS。

Custom复用同一PluginRunSession生命周期：draft选择script、execution domain、AllCompatible或Explicit surface selection及configuration/artifact refs。Host冻结Custom module、selected surface providers、Extractor catalogs、immutable input snapshots及精确dependency closure；RunHost先创建RunResources、generated guards/dispatchers和OperationRegistry，provider RUN_SESSION service保持懒创建。Custom可先读取Extractor表，再一步调用Backend公开攻击、Extractor算法及NativeBinding/JNA-backed方法。generated guard按统一OperationType树递归检查DTO/collection内所有ref，并经无副作用RunResources membership API确认type/digest；转换或任一ref不匹配在provider service构造前REFUSED/NONE。Host只路由调用且不自动重试；进入service后的异常、死亡或取消不确定保留UNKNOWN effect。Registry在每次dynamic调用终结后产生不含参数的OperationFact；本地Host直接持有，Shizuku由H6映射到既有run IPC。进程死亡时只保留已实际送达的facts，未送达调用不据此重放。

## 6. Install/update/uninstall behavior

新版本安装到新目录，selection原子切换，当前PluginSet不变。Disable/uninstall/update先展示reverse dependents。卸载先清selection；只有持有目录的PluginSet/RunHost全关闭后才删除，否则写延迟清理标记。selected新版本无法启动时，minimal Host显示last-known-good rollback选项，不自动执行攻击插件代码。

插件payload卸载不默认删除PersistentState、user configurations或artifacts；管理UI可提供单独“删除插件数据”，避免把代码卸载与用户数据生命周期绑定。

## 7. Serial batches

1. SDK decision06 schema/API/testkit replacement。
2. H1 installer/scanner/per-plugin selection/disabled/recovery/dependency/PluginSet。
3. H2 module ClassLoader/ExtensionArea/ServiceContainer/PersistentStateStore。
4. H2.5 SDK seam收口：按[SDK §13](../plugin-sdk-v2-exact-design/design.md#identity-convergence-before-h3)以format-2 extension identity替换旧package/component role，切换Decision06 UI与Configuration/Artifact public seam并删除旧Object Store/capability/wire闭包；不实现Host UI或manager。
5. H3 Compose UI + minimal KMP shell。
6. H4 Configuration/Artifact/Preparation。
7. H5 BackendRunHost进程内runtime与HOST fixture。
8. H6把Android `HOST`/`SHIZUKU_SHELL`接到现有App UID/Shizuku `IRunHost`，完成AIDL/PFD接线、Diagnose atomic cutover/delete v1。
9. 43499/provider/extractor、43284/98260、Custom。

每批只实现到该批可观察合同；前批通过再进入下一批。

## 8. Verification matrix

| Fixture | Trigger | Observable result | Batch |
|---|---|---|---|
| builtin seed | crash between directory rename and selection | next minimal boot selects bundled compatible identity; disabled仍优先 | H1 |
| per-plugin selection | corrupt one selection | only that plugin installed-unselected; others load | H1 |
| disabled file | unreadable file | minimal Host, no external load, explicit repair | H1 |
| required/optional modules | missing dependency/target mismatch | required plugin unavailable; optional full fragment contributes nothing | H1/H2 |
| loader diamond | two consumers of one contract | owner API class has one identity; undeclared visibility rejected | H2 |
| state/config serializer | valid/corrupt JSON from plugin loader | typed restore or isolated failure; no Host field reflection guess | H2/H4 |
| 43499 chain | CPU=4, attempts=20, provider extract/select/run | exact typed input/config snapshots reach runtime | H3-H5 |
| data-only package | update/uninstall/fork | new package identity/missing selection; user fork persists | H4 |
| preparation | success/race/death/close error | only valid current SUCCESS atomically publishes; all other paths publish nothing | H4 |
| preparation artifact staging | seal then FAILED/revision race | no ArtifactRef/record query visibility; selection unchanged; staging cleared | H4 |
| active run + update | select v2 and uninstall v1 | run retains exact v1 closure; v1 directory deleted after close | H1/H5 |
| Android HOST/SHIZUKU_SHELL | same snapshot | existing App UID/Shizuku adapters yield the same verified closure | H6 |
| Desktop | same descriptor | isolated compatible loader; unsupported platform services absent | H3/H5 |
| native failure | malformed result/process death/close error | factual terminal+cleanup, never false SUCCESS/rollback | H5 |
| Backend operation requirement | missing surface/primary, legacy runtime entry or generated mismatch | Backend rejected before PluginSet | SDK |
| operation KSP/admission | invalid signature, owner/interface/domain mismatch | build or PluginSet rejects before implementation load | SDK/H2 |
| operation type algebra | UInt64/bytes/nested collection/plugin DTO | one generated descriptor/converter/admission representation; DTO loader owner exact | SDK/H2 |
| exact 64-bit argument | JS address above 2^53 | generated conversion reaches exact ULong | SDK/Custom |
| Extractor catalog | normal preparation and Custom invoke one algorithm | same typed implementation; only valid preparation publishes configuration | H4/Custom |
| Extractor routing/type | duplicate operation id across surfaces or result/config type mismatch | full surface/operation identity routes exactly; mismatch rejected before PluginSet | SDK/H4/Custom |
| Custom raw memory/JNA | address/bytes or exported binding call | provider plugin executes; Host sees OperationValue/result only | Custom |
| Host Run vs Custom attack | equivalent primary operation input | same RUN_SESSION service/Flow executes; RunSessionStopHandler called at most once | H5/Custom |
| operation scope validation | surface references non-RUN service | descriptor rejected before PluginSet | SDK/Custom |
| Custom closure mode | AllCompatible vs Explicit | complete vs reduced compatible closure; no trust difference; later installs absent | H5/Custom |
| unfrozen input | nested missing/type/digest-mismatched ref | REFUSED/NONE before provider service construction; no method/native entry | H5/Custom |
| uncertain operation | throw/death/cancel after native entry | UNKNOWN effect, independent cleanup facts, exactly one invocation | H5/Custom |

OpenSpec/schema/ABI/KMP/TestKit证明静态和host fixtures；AVD验证DexClassLoader/PFD/process path；攻击成功、设备依赖行为与external effect仍由后继真机门证明。

<a id="host-h3-exact-slice"></a>

## 9. H3 exact slice：Host UI runtime与最小KMP插件壳（待本差异批准）

### 9.1 模式、事实与边界

本节使用CDA **EVOLUTION**：保留已经运行的Android `:app`、H1/H2/H2.5 PluginRuntimeSet与远期`P-UI-CORE-001`，只加入H3真实调用所需的最小Host UI owner。

- **VERIFIED**：`:plugin:host`已经是Android/JVM KMP library，拥有固定PluginSet、module loader、ExtensionArea、`UI_SESSION` ServiceContainer和scope-bound `PluginContext`；`:plugin:ui-api`已经发布Backend/Custom factory-session-draft与`PluginUiContext`。
- **VERIFIED**：当前Android `:app`仍是单一application leaf；`ui-followups`明确把完整`:app:shared/:app:android/:app:desktop`重组、全App UI/i18n迁移和Desktop产品入口留作尚未批准的`P-UI-CORE-001` exact批。
- **DERIVED**：若H3现在创建`:app:shared`或移动现有页面，就会把另一个未批准L级批次混入Host H3；若只提供无调用者的第二套UI schema，又会违背Decision06的插件自有Compose。
- **UNKNOWN且本批不阻断**：最终App shared root的theme、全局navigation和统一App文案迁移形状；H3只接受调用者注入的`PluginNavigation`并复用`PluginContext.messages`，不冻结这些远期App合同。

因此H3的“最小KMP shell”定义为`:plugin:host`内Android/JVM共用的`PluginUiHost`：它列举已准入Backend/Custom UI contribution、打开唯一真实UI session、托管Compose `Content`与关闭顺序。它不是新的App页面体系，也不是Desktop application。

### 9.2 Owner与公共形状

```text
PluginRuntimeSet
  └─ openUiHost(ConfigurationManager, ArtifactManager, PluginNavigation)
       └─ PluginUiHost
            ├─ entries(): List<PluginUiEntry>
            ├─ failures(): List<PluginFailure>
            ├─ open(exactRef): PluginUiSession
            └─ @Composable Content(session)

PluginUiSession
  ├─ entry/exactRef
  ├─ BackendPluginUiSession.buildRunDraft(): BackendRunDraft
  ├─ CustomPluginUiSession.buildRunDraft(): CustomRunDraft
  ├─ caller-owned Compose attachment tracked by Host
  └─ close()
```

`PluginUiEntry`只携带Host需要的role（BACKEND或CUSTOM）和`ExactExtensionRef`；显示文案继续由插件`PluginContext.messages`及后继App shell读取，不在Host复制catalog。`PluginUiSession`是sealed Host view，Backend/Custom子接口各只暴露自己的typed `buildRunDraft`，不存在错误role的draft方法。Host不发布Provider/Tool条目、schema form、Preparation页面或WebUI特例。`Content`运行在调用者提供的Compose theme/locals内，因此Android与未来Desktop共享同一插件树而不建立Host第二套theme authority。

`PluginRuntimeSet`拥有其创建的`PluginUiHost`，但不拥有调用者的Composition。调用者App shell拥有Composition/content attachment；Host在`Content(session)`入口为每个已提交attachment登记一个lease，并在对应`DisposableEffect.onDispose`中释放。唯一合法终结顺序固定为：调用者先从Composition移除`Content`并完成`onDispose` → Host关闭插件session → Host关闭该session的`UI_SESSION` services → `PluginUiHost`关闭 → runtime再关闭state、extensions、services、loaders和PluginSet。这样插件`onDispose`仍可访问活着的UI scoped service，Host也不尝试反向dispose不属于自己的Composition。

生命周期采用**拒绝活跃owner、由调用者重试有序关闭**，不在同步`close()`里等待或取消UI coroutine：

- `PluginUiSession.close()`若仍有attachment、正在重组/执行`Content`或正在执行`buildRunDraft()`，立即抛出`PluginUiBusyException`，不改变OPEN状态、不关闭任何下层owner；调用者dispose/cancel并等待自己的工作结束后再close。不得持锁等待，因此不会与UI dispatcher或插件coroutine互等。
- `PluginUiHost.close()`若仍有OPEN或CLOSING session，立即拒绝且保持OPEN；`PluginRuntimeSet.close()`若仍有OPEN或CLOSING Host，立即拒绝且保持OPEN，绝不越过它们关闭services/loaders。正常App shell shutdown必须按上述顺序显式收口；runtime不会“强制”越过Composition owner。
- `open`、`Content`/attachment登记、`buildRunDraft`和各层`close`在各自owner锁上取得一个线性化点。close先取得线性化点则新调用被拒绝；调用先取得则对应close只会busy-refuse。锁只保护状态/计数，调用插件代码、Compose、suspend或下层close时均不持锁。
- `Content`初始组合或重组抛错时原异常原样传播，登记中的render lease在`finally`释放；已提交attachment仍由调用者Composition dispose，session保持OPEN。`buildRunDraft`成功才在仍为OPEN的同一线性化检查后发布draft；失败或取消原样传播，in-flight lease在`finally`释放，session保持OPEN。不存在close与draft同时成功：close若先赢则draft不进入插件，draft若先赢则close busy-refuse。
- 调用者按序close后，Host先将session线性化为CLOSING，再在锁外依次关闭插件session和scope services；两者都尝试，首个失败为主异常、后续cleanup failure为suppressed。两次cleanup都返回后才在线性化点转为CLOSED并从Host active children移除；即便close最终抛错，该Host session也保持CLOSED且不可重新使用。并发第二次session close在CLOSING时只busy-refuse，不等待、不重复cleanup；Host/runtime在CLOSING期间同样busy-refuse。Host/runtime依同一规则聚合逆序cleanup failure，每个owner最多执行一次。

每个`PluginUiSession`独占一个`UI_SESSION` service scope。打开任一步失败时尚不存在Composition attachment，Host按插件session（若已取得）→ scope services关闭已取得owner，并保留原异常、附加cleanup failure。runtime关闭后禁止再列举、打开或调用Content/build draft。

### 9.3 Admission与调用链

Host创建`PluginUiHost`时读取当前loaded core contributions：

1. 只读取`ghostlock.backend`和`ghostlock.customExecutor`；target不兼容的module早已被PluginSet排除。
2. 从contribution生成Host-owned `ExactExtensionRef`，不接受插件自报身份。
3. 用声明module loader取得`uiFactoryClass`，要求该class由声明module定义、分别实现精确parent-loader `BackendUiFactory`或`CustomUiFactory`，并且恰好有一个public `(PluginContext)` constructor。
4. required module的UI admission失败使Host创建失败；optional module只隔离该contribution并记录既有`PluginFailure`，不会显示不可打开条目。
5. entry保持PluginSet/module/declaration稳定顺序；同一exact ref只能有一个entry。

以Backend为例，调用者选择entry后：

1. `PluginUiHost.open(ref)`用`requireCoreContribution(ref)`逐值回查当前admitted contribution；stable ref不参与打开。
2. Host打开`UI_SESSION` scope，并取得该module绑定此scope的`PluginContext`。
3. Host以唯一public `(PluginContext)` constructor创建`BackendUiFactory`。
4. Host创建`BackendUiContext`，其中`plugin`就是同一scope-bound context，`extension`就是同一exact ref，manager/navigation均为`openUiHost`调用者注入的实例。
5. factory创建`BackendUiSession`；Compose只通过Host `Content(session)`调用插件`Content()`，Host据此跟踪调用者拥有的attachment/render lease；draft只通过role正确的typed方法取得。
6. Backend内部继续用`PluginContext.extensions`查询自己的Provider point并嵌入其Compose；Host不解释Provider关系。

Custom走完全相同的owner链，只把factory/context/session类型换为Custom；Host不实例化`runtimeEntryClass`，不创建operation transport。H3 draft只是返回H2.5 DTO；冻结、serializer/type核对和RunHost调用仍属于H5。

### 9.4 最小实现范围

| 动作 | 文件 | 内容 |
|---|---|---|
| MODIFY | `plugin/host/build.gradle.kts` | `jvmSharedMain`依赖`:plugin:ui-api`与Compose runtime；不引入Material、Android UI或Desktop application plugin。 |
| ADD | `plugin/host/src/jvmSharedMain/kotlin/com/ghostlock/plugin/host/v2/PluginUiHost.kt` | entry/admission、exact open、Backend/Custom context、session owner、Compose shell与失败清理。 |
| MODIFY | `plugin/host/src/jvmSharedMain/kotlin/com/ghostlock/plugin/host/v2/PluginRuntimeSet.kt` | 创建/登记/逆序关闭UI Host，并向它提供scope-bound context；不接App production。 |
| MODIFY | `plugin/host/src/jvmSharedMain/kotlin/com/ghostlock/plugin/host/v2/ExtensionAreaImpl.kt` | 只增加UI admission所需的窄core contribution读取/失败记录，不开放任意反射registry。 |
| MODIFY | `plugin/host/src/jvmTest/kotlin/com/ghostlock/plugin/host/v2/H2ExecutablePluginFixture.kt`及fixture plugin source | Backend/Custom factory、session、draft、Provider嵌入和UI scoped service的真实可加载fixture。 |
| ADD | `plugin/host/src/jvmTest/kotlin/com/ghostlock/plugin/host/v2/PluginUiHostTest.kt` | Android/JVM共同source的Host行为测试；Compose重组使用现有testkit host。 |
| MODIFY | `docs/development/full-process-uml.md` | 实现批完成时只把已存在H3 owner写入当前图。 |

本批不改`settings.gradle.kts`，不创建`:app:shared/:app:desktop`，不移动Android页面/资源，不实现Configuration/Artifact manager、picker、Preparation、RunHost或Diagnose cutover。`P-UI-CORE-001`以后把App页面壳接到本Host owner，不再实现第二套插件session runtime。

### 9.5 备选与裁决

- **选择：`:plugin:host`内的Android/JVM共用UI owner。** 复用现有PluginSet、loader、scope和context，只有一个session生命周期权威；以后Android/Desktop App shell都消费它。
- **拒绝现在新增`:app:shared`。** 这会提前决定仍待设计的App模块重组、theme、全局navigation、i18n和Desktop产品范围；H3真实session runtime并不需要这些决定。
- **拒绝在`:plugin:ui-api`实现Host runtime。** SDK只能声明插件合同，不能依赖Host loader/service实现。
- **拒绝Android `:app`直接反射factory。** 会复制Host的exact identity、class ownership、scope与cleanup规则，并让Desktop再实现一次。
- **拒绝临时manager。** H3通过依赖注入消费批准的manager接口；测试用fake不进入production。H4提供真实owner后无需替换UI合同。

失效条件：若后继证明非JVM平台也必须直接执行同一插件Kotlin/Compose二进制，Java 17 parent API与ClassLoader边界需另行重设计；当前Android与Desktop均为JVM，这一未知不改变H3。

### 9.6 验收与证据边界

- valid Backend/Custom entry按PluginSet顺序列出，exact ref四段与loaded contribution一致；Provider/Tool不会成为Host entry。
- wrong point/id/module/plugin/version/target/content-root ref在factory构造前拒绝。
- factory interface、class owner或constructor错误：required Host创建失败，optional contribution隔离且不显示。
- factory/session只接收同一module、同一`UI_SESSION` scope的PluginContext；UI scoped service同session单例、跨session不同。
- Backend与Custom `Content`能在Compose fixture内执行和dispose；draft走正确typed出口，错误role出口不可调用。
- Content异常不自动关闭session；draft成功/失败/取消后session均保持OPEN，且只有成功并通过OPEN复核才发布draft。调用者dispose Composition、结束draft后才能依次关闭session/Host/runtime。
- attachment或draft活跃时session/Host/runtime close立即busy-refuse且不改变owner状态；释放活跃lease后重试，严格得到`dispose attachment → plugin session → UI_SESSION services → Host → runtime owners`。
- Compose fixture覆盖`DisposableEffect.onDispose`读取UI scoped service后才关闭该service；阻塞draft与session/runtime close竞争时close拒绝且不死锁、不发布closed-scope draft。
- Content/draft原异常与调用者随后执行close得到的异常是两个独立调用结果；只有同一次session close中的plugin-session/scope cleanup failures建立primary/suppressed关系。
- plugin session close可控阻塞时，并发Host/runtime close均busy-refuse且下层owner仍存活；释放后scope cleanup完成、session转为CLOSED，上层close才可成功。多个session/Host按逆序关闭，并发close使每个attachment、plugin session、scope service和Host owner最多清理一次。
- JVM tests、Android target compile、`:plugin:host:check`、相关OpenSpec strict、architecture verify与`git diff --check`通过。
- 本批没有App可见production页面、Desktop window、真实manager、设备行为或攻击路径；UI目视、AVD、真机与端到端均保持`NOT_RUN`，不得以Compose fixture冒充。

<a id="host-h4-exact-slice"></a>

## 10. H4 exact slice：统一数据运行时与Preparation原子发布（待批准）

### 10.1 CDA EVOLUTION事实、约束与裁决

- **VERIFIED**：H1–H3已有固定`PluginSet`、安装目录lease、module ClassLoader、ExtensionArea、五scope services、generated serializer取法及真实UI caller；H3只注入manager接口，未造临时实现。
- **VERIFIED**：现有manifest `ResourceModel(id,path,mediaType)`没有configuration type、artifact kind或显示元数据；H2.5 API没有Preparation source，`ArtifactManager`也不能列出package KO/firmware。直接实现会使data-only plugin必须靠Backend代码私下扫描文件，重新产生第二套配置仓。
- **USER-STATED**：导入、提取、data-only package配置和用户自定义KO必须进入统一管理；插件可信，不要额外permission/guard系统；document对象对插件无感序列化；不使用单独Storage插件。
- **DERIVED**：数据query view必须统一，但payload不应全塞数据库；package payload必须继续由安装目录持有，用户/Preparation数据必须独立于插件卸载。统一API不等于统一物理文件。
- **UNKNOWN且H4不阻断**：Android/Desktop最终picker UI、Android RunHost接线和Extractor子Operation执行。H4的PreparationRunner在Host受控worker thread执行tool编排；平台picker接线及tool调用Extractor Operation所需的H5进程内runtime/H6 Android路由不在本批伪造。

选择一个与`PluginRuntimeSet`绑定的`PluginDataRuntime`，而不是数据库、Storage插件或每Backend自建store。它投影当前PluginSet的typed package resources，持有用户数据catalog/object roots，并拥有Configuration/Artifact manager和PreparationManager/Runner。H4将H3的`openUiHost(ConfigurationManager,ArtifactManager,Navigation)`替换为`openUiHost(dataRuntime,Navigation)`；Host验证DataRuntime属于同一PluginRuntimeSet并为UI Host持有data lease，再把三个manager注入`PluginUiContext`。runtime必须先关闭所有Preparation session和UI Host，再关闭DataRuntime与H2 owners；活动snapshot/reader/job使对应删除或runtime close明确busy/conflict，不产生悬空引用。

H4分三个串行source子批但共用本节一个批准目标：

1. **H4.1 contract convergence**：按SDK §14补API、manifest/core codec/semantic validation和fixtures；删除被替换的未发布签名，不留adapter。
2. **H4.2 data runtime**：实现typed admission、package projection、filesystem catalog/object store、manager与exchange。
3. **H4.3 preparation**：实现有限worker thread、PREPARATION_SESSION owner、staging、stop/terminal/cleanup和单commit发布。

### 10.2 唯一存储权威与磁盘形状

```text
<host-data>/plugin-data-v2/
├── catalog/commits/
│   └── <monotonic-sequence>-<commit-id>.json
├── objects/configuration/<sha256>.json
├── objects/artifact/<sha256>.blob
├── staging/<job-or-write-id>/...
└── quarantine/<original-name>-<reason>/...

<installed plugin root>/...                 # H1 authority，H4只读
└── module resource declared by typed core contribution
```

`catalog/commits`是用户/Preparation record metadata、tombstone和selection revision的唯一持久化发布序列；启动按sequence重放到内存index/StateFlow，不另写第二份数据库或可漂移registry。每个commit manifest是自包含严格schema，带唯一sequence/id和`selfDigest`，不形成hash chain；同一进程单writer取磁盘最大sequence加一。sequence只决定重放顺序，gap允许存在且不表示“截断全部后继”；duplicate sequence/id的候选全部隔离。

commit canonical bytes唯一：UTF-8、固定字段顺序、无BOM/无多余空白、整数十进制、数组保持event声明顺序；schema拒绝unknown/missing字段。`selfDigest`等于SHA-256(`selfDigest`字段完全省略后的整个commit object canonical bytes)，其中sequence/id/全部events及其payload digests均在计算域，filename与payload文件bytes不在域内。验证时先strict parse，重编码无digest对象核hash，再重编码含digest完整对象并要求与磁盘bytes逐字节相等；因此不能用不同JSON拼写或把selfDigest递归包含进自身。

每个commit内的operation都有显式前置条件：record create要求id未存在且payload已finalize并匹配type/kind/digest；PackageSeen要求相同id的metadata逐值相等；tombstone要求目标record当前存在、未删除且metadata digest匹配；selection update要求该key当前revision/ref逐值等于expected previous state。重放时先验证该commit全部schema、payload和前置条件，再整批apply；任一失败隔离整个commit但不改变replay state。后续commit继续按自身前置条件判断：依赖被隔离record/revision的批同样隔离，独立record批仍可恢复。因此损坏不会被解释成空库，也不会在缺前序时猜测tombstone或selection结果。

configuration/artifact payload先写`staging`、flush、校验digest，再以content-addressed名称原子发布到对应immutable object pool；最后一次atomic rename+directory flush发布commit manifest。因此崩溃可能留下不可见orphan object，但不会出现record指向缺失payload或selection先于record。启动按上段逐commit前置条件算法恢复所有可独立应用的批，再删除过期staging；orphan只在确认没有任何已应用commit、活动snapshot或package projection引用后回收。

package resource不复制进object pool：`ghostlock.configurationResource`/`ghostlock.artifactResource`从当前PluginSet的exact module/resource和H1 file digest生成确定record identity，DataRuntime打开期间由PluginRuntimeSet目录lease保证路径存活。DataRuntime首次见到该identity时，在对外发布前用幂等`PackageSeen` commit保存type/kind、exact origin、display/media和digest等轻量metadata，但不保存payload；这样卸载后旧record仍能在统一query view中显示为`available=false`，而不是只剩无法解释的selection裸ref。更新产生另一exact record；旧exact package不在当前set时selection不改写、不猜测新版本。package record不可delete，只能fork或改变selection；`fork`把当前snapshot复制为user configuration object，之后不依赖producer。用户import/created/preparation records和artifacts不因插件卸载删除。

### 10.3 Admission、无感序列化与统一query view

DataRuntime按PluginSet顺序admit：

1. `ghostlock.configurationType` implementation必须由声明module定义、实现精确parent `ConfigurationType`、只有public `(PluginContext)`构造器；`id`全局唯一且`ownerPluginId`与声明plugin一致，`valueClass`必须由该module或其声明依赖的可见owner定义。
2. Host从`valueClass`实际ClassLoader取得compiler-generated `KSerializer`；一次默认/fixture round-trip和validation只证明codec身份，不让Host反射字段或要求插件提供StorageCodec。
3. typed configuration resource必须引用同module已声明resource及一个可见、唯一configuration type；JSON deserialize、digest和type validation全部通过后才投影record。typed artifact resource同样引用本module resource，kind/mediaType/display key完整。
4. required module任一H4 contribution失败使DataRuntime创建失败；optional module隔离其完整H4 fragment并记录`PluginFailure`，不发布半个type/resource/exchange/tool。
5. Importer/Exporter exact contribution的implementation与generic `ConfigurationType<T>`必须在相同loader身份下闭合；Preparation request/report serializer和entry constructor同理。裸local id、class name相同或stable ref不能代替exact admission。

`ConfigurationManager.observe(type)`合并当前package projection与commit catalog records；`available`由当前PluginSet exact producer和payload健康状态实时投影，不改写origin。`load/snapshot`逐值核record id/type/digest再解码；一个payload损坏只隔离该record并保留其metadata/文件供诊断。UI session取得按其Backend/Custom exact ref绑定的manager facade；`save`只生成`UserCreated(callerRef)`，无插件caller的Host管理facade生成null owner。PackageSeen/import/preparation/fork的origin只由对应Host流程生成。`save/fork/delete/select`都在单writer中生成commit；selection revision从0单调增加，expected revision与record availability在同一临界区复核。被selection引用的configuration delete返回Conflict；ConfigurationSnapshot已复制immutable JSON bytes，发布tombstone后不影响既有snapshot。

`ArtifactManager.observe(kind)`使用同一catalog投影package和持久化artifact records；`import`通过调用者注入的platform I/O port把一次性reader复制进artifact object pool，成功commit后才返回ref。`open`返回closeable reader；`snapshot`返回closeable owner并持有payload lease，后续`source.open()`只在snapshot存活时有效。artifact delete可先tombstone阻止新reader，物理object在全部reader/snapshot lease释放后回收；`export`在finally关闭自己的snapshot。Host不把KO/SO/raw bytes放进JSON catalog。

Configuration exchange通过`ConfigurationManager.exchanges/import/export`由Host按exact importer/exporter运行：picker只产生一次性外部reader/writer，插件只转换typed value；Importer Success后Host使用绑定type serializer/validator和`UserImport(exactRef)`发布并只把最终ref返回UI，Unsupported/Failed/Cancelled零写入；Exporter从已冻结snapshot解码typed value，只有Success finish外部writer。插件/UI不接触任意filesystem path。

### 10.4 Preparation owner、调用链与H5边界

```text
Backend/Provider UI
  -> PluginDataRuntime.preparations.start(exactTool, PreparationRequest)
  -> freeze tool contribution + request bytes + request-declared config/artifact snapshots + current token
  -> Host-owned finite worker thread
       -> PREPARATION_SESSION scope-bound PluginContext
       -> construct PreparationTool
       -> execute(PreparationContext, request) exactly once
       -> optional requestStop() at most once from control thread
       -> tool.close -> PREPARATION_SESSION services.close
  -> validate terminal/result/sealed-token exact set
  -> finalize immutable objects
  -> publish one catalog commit(records + selection updates)
  -> expose terminal report
```

`PreparationManager.entries()`列出admitted exact tool refs；bean request class必须实现`PreparationRequest`。`start(exactTool,request)`先用bean serializer制作worker-owned copy，从copy声明的两个input列表枚举并冻结configuration/artifact snapshots，再返回Host-owned `PreparationSession`；任何missing/unavailable/type/digest mismatch在tool和PREPARATION_SESSION service构造前失败。调用者观察只读StateFlow、用suspend `await()`取得一次terminal，并显式`requestStop/close`，不轮询。request/current token保证已被同session stop/close判定过期的结果即使后来SUCCESS也不能发布。tool通过`PreparationContext.inputConfiguration/inputArtifact`读取冻结输入，通过`configuration`产生Host序列化的输出descriptor，并通过session writer写artifact staging；未列出的嵌套ref不能读取且无live manager fallback，它拿不到catalog writer或已发布ArtifactRef。Runner登记Context产生的所有reader/writer；execute后先兜底关闭未关闭context资源，再关闭tool、PREPARATION_SESSION services及input snapshots，任一cleanup失败均零发布，terminal前不遗留data lease。

合法发布同时满足：completion=SUCCESS；request仍current；execute、tool close、scope close及worker transport都无失败；result configuration列表来自本context且type/digest/validation正确；result artifact token集合与本session sealed集合完全相等且kind/media/digest一致；每个selection key最多更新一次且expected revision仍匹配。满足后一个catalog commit同时加入全部configuration/artifact records和selection updates。任一不满足为FAILED/CANCELLED/UNKNOWN事实，清理staging且发布零record、零selection；cleanup failure不能把失败改成SUCCESS。

H4 `PreparationRunner`直接拥有一个有限worker executor；tool Kotlin编排、PREPARATION_SESSION services和staging都在Host进程内，插件UI不直接管理thread。tool若需要调用Extractor算法，H5再提供子Operation RUN_SESSION与`HOST`/`SHIZUKU_SHELL`执行身份；Android跨进程承载属于H6，这不会改变Preparation owner。H4证明原子数据行为、stop/close顺序、execute异常以及App进程死亡后遗留staging的启动恢复，不声称Extractor或设备准备已端到端可用。

### 10.5 生命周期、失败与并发

- 一个PluginRuntimeSet最多打开一个DataRuntime；UI Host必须使用同一DataRuntime managers，避免两个catalog authority。每个UI Host持有data lease，故DataRuntime close在UI Host或Preparation session活动时busy-refuse；runtime close在任一DataRuntime/UI Host/Preparation child活动时busy-refuse。
- manager调用在DataRuntime `OPEN`时取得operation lease；close先赢则新调用拒绝，调用先赢则close busy-refuse。closeable artifact reader/snapshot及Preparation input snapshots也是active child；未关闭时DataRuntime close busy-refuse。插件代码、picker I/O、worker execute及文件hash不在owner锁内执行；catalog commit由单writer串行化。
- Preparation session采用`OPEN→STOP_REQUESTED/EXECUTING→CLOSING→CLOSED`的单终结owner；stop最多调用一次，cancel不等于rollback。context reader/writer、tool、scope、input snapshots按本节顺序全部尝试且exact-once close，首失败为主、后续suppressed；cleanup结束前session保持CLOSING/DataRuntime保持busy。execute异常或Host进程在外部effect后死亡时仍零发布；存活Host用UNKNOWN terminal表达不确定effect，进程死亡由下次启动清理未提交staging，均不得写成已回滚。
- commit前失败可重试为新job；Host不自动重放tool execute。commit manifest一旦发布即为成功事实，返回UI前崩溃由启动重放恢复，不能再次执行tool。
- package payload、user data、catalog和staging使用NOFOLLOW/regular-file检查；这是文件完整性，不引入插件权限模型。

### 10.6 逐文件范围与非目标

| 动作 | 文件/模块 | 内容 |
|---|---|---|
| MODIFY | `plugin/api/.../RunResources.kt`并按职责拆分新增API文件 | SDK §14 manager record/exchange/preparation合同；更新API tests/dump。 |
| MODIFY | `plugin/core/...PluginPackageManifestV2.kt`、codec、validator、schema与tests | 两个typed resource core bean及引用/可见性验证。 |
| ADD | `plugin/host/.../PluginDataRuntime.kt`、`ConfigurationStore.kt`、`ArtifactStore.kt`、`PreparationRunner.kt`及窄文件I/O helpers | catalog/object/staging/admission/manager/有限worker实现。 |
| MODIFY | `PluginRuntimeSet.kt`、`PluginUiHost.kt`、`:plugin:ui-api` context | DataRuntime唯一child owner；以same-runtime DataRuntime替换H3 manager参数，注入Configuration/Artifact/Preparation三个manager，不接第二store。 |
| MODIFY/ADD | Host fixture archive与H4 tests | data-only resources、type/import/export/tool、crash/corruption/race/cleanup fixtures。 |
| MODIFY | schema/API fixtures、architecture checker、当前UML | 新core point和已实现current owner；不改活跃目标拓扑。 |

非目标：Android/Desktop实际picker页面、App production接线、Extractor operation执行、RunResources物化、`HOST`/`SHIZUKU_SHELL`执行接线、Diagnose迁移、43499/43284/98260真实provider、数据库、catalog compaction UI、插件市场更新。H4不需要AVD/真机；涉及平台worker/设备行为全部`NOT_RUN`并由H5/H6保留原门禁。

### 10.7 备选、代价与失效条件

- **选择 filesystem immutable objects + append-only commit catalog。** 单目录atomic publish使Preparation多record/selection具备一个可验证提交点；payload可检查/导出，索引可重建，跨Android/Desktop JVM不引入数据库driver。
- **拒绝把所有payload放SQLite。** 大KO/固件BLOB不利于人工恢复且与用户要求冲突；当前没有查询规模证明需要数据库。
- **拒绝“每record一个metadata文件 + 多次rename selection”。** 无法让Preparation records、artifacts和selection形成一个原子可见批次。
- **拒绝Storage/provider插件。** 存储生命周期、commit和选择是Host authority；Provider仍是Backend-owned业务/UI extension，只生产或选择typed data。
- **拒绝Backend自己扫描package resource。** 会让data-only package与导入/提取配置进入不同query view，并复制ClassLoader/serializer/origin规则。
- **拒绝H4私有Preparation DTO或第二个Preparation进程抽象。** 前者导致H5/插件再迁移；后者与既定Host worker-thread owner重复。H5隔离的是tool调用的Operation/RunHost，不重新拥有Preparation提交。

若实测commit数量使启动重放超出产品可接受时间，再基于测量增加由commit前缀验证生成、可删除重建的checkpoint；checkpoint永不成为第二authority。若非JVM target需要直接运行插件Kotlin，serializer/ClassLoader与filesystem实现另行设计，不在H4假设支持。

### 10.8 验收矩阵

- configuration/artifact typed package resources在同一query view出现；升级形成新exact record，旧selection不自动改写；卸载后package record unavailable，user fork仍load。
- Backend UI经同一`PluginUiContext`实际列举/调用exchange和Preparation；Provider UI继续由Backend嵌入，并由Backend按自己的typed point接口传递manager或经UI_SESSION service共享，不新增Host Provider route。不同PluginRuntimeSet的DataRuntime被`openUiHost`拒绝，旧manager参数重载不存在。
- type value class/serializer owner、resource/type visibility、display metadata、digest或required/optional fragment错误在DataRuntime发布前按规则拒绝/隔离。
- save/import/fork/load/snapshot/select/delete round-trip真实plugin-loader DTO；Host不访问字段、不用Java serialization或手写StorageCodec。ConfigurationSnapshot复制bytes不持lease；ArtifactSnapshot/readers close前阻止物理回收且exact-once release。
- package configuration不复制，用户/Preparation configuration进入configuration object pool；KO/firmware进入artifact object pool；catalog只保存metadata/commit，不保存大BLOB。
- crash点覆盖object finalize前、object finalize后commit前、commit rename后返回前，以及进程死亡遗留staging：分别零可见、orphan不可见、重启恢复一次成功或清理未提交staging；损坏单payload/单commit不清空无关数据。
- two concurrent selection writers只有一个expected revision成功；Preparation request round-trip、显式input snapshot与context读取覆盖正常、缺失、type/digest mismatch和重复id漂移；多configuration/artifact/selection为全有或全无，sealed token缺失/多余/重复、digest错误、revision race、cancel、throw、进程死亡恢复、tool/scope close failure均零发布。
- stop至多一次、execute不自动重试；未关闭context reader/writer由Runner兜底后，再关闭plugin tool→PREPARATION services→input snapshots→session/staging；cleanup failure阻止commit且首失败/suppressed稳定。活动reader/snapshot/job使delete/runtime close返回明确conflict/busy，terminal前无input/context lease残留。
- importer/exporter exact identity和type generic闭合；import非Success不建record，export非Success不保留外部目标。
- H4.1后API/core/testkit gates先绿再进入H4.2；H4.2后store/crash gates先绿再进入H4.3。一批失败连续两次回debug，不并行写同一构建树。
- 最终`:plugin:api/:plugin:core/:plugin:testkit/:plugin:host:check`、strict OpenSpec、architecture tests/verify、API/schema golden和`git diff --check`通过；当前UML只画已实现子批。无App UI、AVD、真机、Extractor或攻击成功声明。

<a id="host-h5-exact-slice"></a>

## 11. H5 exact slice：Backend Run runtime、OperationRegistry与本地fixture（已批准并实现；尚未接入production）

### 11.1 CDA EVOLUTION事实、约束与批次边界

H4完成后，`:plugin:host`已经有固定`PluginSet`、dependency-first module order、module ClassLoader、ExtensionArea、五种service scope、Operation静态准入、统一DataRuntime和可关闭configuration/artifact snapshot；但`OperationRuntimeAdmission`只验证descriptor/dispatcher构造器，尚不构造`OperationRegistry`或调用service，KSP生成的request codec仍是dispatcher文件内private object、Host无法把`BackendRunDraft.typedInput`编码成`OperationValue`，`PluginRuntimeContextFactory`仍故意给出不可用的`PluginPaths`，`PreparationContext`也没有调用子Operation的同步入口。未发布SDK当前仍以`APP`和`DESKTOP_CHILD`混合平台与进程拓扑；H5必须先将API、manifest model、KSP、Host admission、testkit和fixtures原子收口为`HOST`与`SHIZUKU_SHELL`，不保留旧枚举或别名。Android production则仍由旧`RunHostRequest` AIDL、`RunHostPluginLoader`、`PluginBackendFlow`和`DiagnosticBackendRun`驱动。这些是本批的source baseline，不把粗粒度目标当成已实现事实。

H5遵守以下硬约束：

- 一个Backend run只调用manifest声明的`primaryRunOperation`一次；普通Backend、Preparation子Operation和以后Custom调用都使用同一个generated dispatcher、RUN_SESSION service和`OperationRegistry`，不新增插件私有runtime entry、Flow入口或反射扫描。
- 插件Kotlin/JNA拥有native load/call/close；Host只解析本次run workspace中本module已声明且已复核digest的native路径，不加载也不绑定插件SO。
- typed input、configuration/artifact refs、plugin/module closure和执行域在插件RUN_SESSION service构造前冻结；更新、reload或live catalog变化不改变活动run。
- 已进入插件service/native后的异常或取消不确定不得重试，也不得声称rollback；primary outcome、每个OperationFact与cleanup事实分别保留。跨进程worker死亡语义属于H6。
- `PreparationRunner`仍是Preparation唯一owner和发布权威。H5只让其同步调用一个child run；child不接触catalog writer，也不能自行发布configuration/artifact。
- H5本地启动只接受`HOST`。`SHIZUKU_SHELL`可出现在Android-targeted v2 operation声明中，但H6接入真实Shizuku `IRunHost`前，Backend或Preparation child若请求该身份必须在materializer、service与operation构造前报告route unavailable，绝不把shell operation降级到Host进程执行。
- H5不激活App production，也不修改旧v1 AIDL/loader/Flow链。H5新增的snapshot、local materializer和run runtime由H6及后续复用；H6在同一批保留现有`IRunHost`方法与client/service生命周期，以AIDL/PFD适配v2 snapshot/file closure并原子删除v1。禁止在H5加入通用`RunTransport`、兼容字段、v1→v2结果翻译器、第二条production路由或假的Diagnose v2接口。

这里没有把实际Android跨进程验证偷换成JVM测试：H5的HOST fixture只验证同进程runtime/materializer，旧App仍只跑v1；App UID service、SHIZUKU_SHELL、AIDL/PFD process、AVD及production activation明确属于H6，H5记为`NOT_RUN`。Desktop未来无论本地还是child JVM都映射到`HOST`，不新增执行域。

### 11.2 唯一owner图与生命周期

```text
BackendUiSession / PreparationRunner
  -> PluginRunCoordinator (freeze authority; source PluginRuntimeSet + DataRuntime)
    -> FrozenRunSnapshot (typed request + exact closure + immutable payload owners)
      -> LocalRunMaterializer
        -> PluginRunSession (state/stop/terminal owner)
          -> PluginRunRuntime
            -> module loaders -> contexts -> service runtime -> ExtensionArea
            -> operation admission -> RUN_SESSION scope -> RunResources
            -> generated dispatchers -> OperationRegistry
              -> primary or child Operation exactly once
```

`PluginRunCoordinator`是Host侧唯一freeze入口。Backend入口接收Backend exact extension ref及H3产生的`BackendRunDraft`；它从同一core contribution取得primary ref/surface声明，不信任UI重复声明。Preparation入口接收tool owner、目标OperationRef和显式`OperationCall`，只允许调用本次请求所冻结且domain兼容的surface。以后Custom只增加surface selection和script owner，不改变snapshot/runtime/registry owner链。

Backend freeze必须在H3 UI session仍OPEN时由`PluginRunCoordinator`取得一个session operation lease；在同一lease内依次执行`buildRunDraft`、查exact Backend bean/primary descriptor、构造generated encoder、编码并冻结refs。App调用者不得先取出raw `typedInput`、关闭UI session后再要求Host编码。编码及所有DataRuntime snapshots转移成功或失败后才释放该UI lease。

冻结成功返回一个closeable `FrozenRunSnapshot`。它持有本次精确installed-directory retention、configuration byte snapshots、artifact snapshots/readers以及尚未移交的本地payload owner；任何一步失败按逆序关闭已取得的owner且不产生session。`start(snapshot)`原子转移全部owner给唯一`PluginRunSession`；转移后调用者只观察只读`StateFlow`、`await()`、`requestStop()`和`close()`，不能再次启动同一snapshot。

Session状态为`STARTING -> RUNNING -> STOP_REQUESTED? -> CLOSING -> CLOSED`；`TERMINAL`是最终值而不是中间状态。`requestStop()`幂等且非阻塞：先封住新invoke，再至多一次调用所有已实例化且实现`RunSessionStopHandler`的service，同时取消operation coroutine；它不代表rollback。自然完成或stop均先进入CLOSING并执行全部owner cleanup，随后以一次线性化动作发布包含全部cleanup facts的唯一terminal并把状态置为CLOSED；`await()`在该动作后返回同一terminal，`close()`也只在该动作后返回。DataRuntime source leases只存活到materializer验证并接管自己的immutable inputs；接管后立即逆序释放，使UI PluginRuntimeSet/DataRuntime可以独立reload/close。活动session只保留materialized workspace和所需的独立installed-directory retention；copy materializer接管完整副本后也释放source directory retention。

### 11.3 冻结模型、closure算法与进程内值模型

`FrozenRunSnapshot`只包含可跨ClassLoader重建并可由H6显式编码的值，不携带插件对象引用：

- run identity、Host API major/minor、execution domain、调用种类（BACKEND_PRIMARY或PREPARATION_CHILD）；
- Backend/tool exact extension ref、目标`OperationRef`、冻结的request/success `OperationType`及canonical `OperationValue` request；
- dependency-first module表：exact plugin identity、module id、target、直接dependency module ids、该module需要的code/native/resource/i18n相对路径及每文件size/SHA-256；
- configuration表：完整`ConfigurationRef`、media type、canonical JSON payload file id；artifact表：完整`ArtifactRef`、media type、size、payload file id；
- file表：run-local file id、role、size、SHA-256及本地只读payload owner。平台I/O失败按事实返回，不在H5预设Binder envelope。

Caller Backend/tool exact ref只作为freeze provenance和可见性检查，不自动成为runtime root。BACKEND_PRIMARY和PREPARATION_CHILD都以目标Operation的surface provider module为唯一root，再递归加入其manifest dependencies；普通Backend只授权primary OperationRef，child只授权本次call ref。以后Custom才按AllCompatible/Explicit选择多个surface roots。结果必须是当前PluginSet `moduleOrder`的dependency-first子序列；UI/tool module除非也是surface provider或被provider依赖，否则不复制、不在独立run ClassLoader重复加载。surface provider必须在当前PluginSet唯一存在、对调用owner可见且目标operation支持所选domain，否则freeze在任何RUN_SESSION service构造前拒绝。

文件closure不猜测代码“实际会访问什么”：对每个included module取其manifest声明的全部codeRoots、nativeLibraries.path、resources.path与i18n.path的并集，连同每个exact plugin的`manifest.json`完整纳入snapshot；共享path只出现一次。动态代码只能通过这些声明入口取得payload。独立run runtime以其workspace中的manifest重新解析module/dependency/file声明，要求其引用集合与snapshot/file表完全相等；unknown、duplicate、缺失、未被included module声明的file id均拒绝。这样既不复制同包无关module的文件，也不假装静态分析动态资源访问。

H5把原private request codec收口成KSP生成的public `OperationRequestEncoder`实现，并在operation fragment/manifest bean中声明其class。encoder只有public无参构造，Host按声明module ClassLoader校验class owner、唯一构造器、surface descriptor和operation id后调用；它接收`Any`仅发生在同一UI module ClassLoader内，先做精确DTO class检查，再返回`EncodedOperationRequest(OperationValue, configurationRefs, artifactRefs)`，不反射字段。generated encoder在编码同一棵typed DTO树时枚举每个ref；draft显式列出的refs必须与encoder返回的ref集合完全相等（顺序不影响集合身份，重复仍拒绝），然后DataRuntime逐个取得exact snapshot。run runtime中的generated dispatcher仍从OperationValue decode并以RunResources guard复核。这样不会出现UI忘记列出嵌套ref、Host又在runtime内回查live manager的旁路。

H5不规定JSON envelope、JCS、sequence ack或平台无关transport codec。`OperationValue`、`OperationType`、identity/ref、module/configuration/artifact/file records使用SDK已有typed值对象和精确64-bit字段；本地runtime逐值重验closure、type和digest。H6只为现有Binder边界定义这些值对象到generated AIDL parcel及PFD的映射，不建立第二套插件API或通用source-worker协议。

### 11.4 本地materializer与现有`IRunHost`接缝

H5的HOST fixture使用`LocalRunMaterializer`输出只读`MaterializedRunWorkspace`；它是file id到已复核本地Path的不可变表及其owner集合。snapshot持有installed-directory retention；materializer打开并逐文件复核regular/no-symlink/size/digest，code roots保持只读。configuration/artifact variable payload进入本run只读workspace，避免runtime读取live DataRuntime路径。这只证明共享HOST runtime，不证明Android production App UID进程或Desktop产品壳接线。

local materializer逐file重验并持有其root owners；需要变量payload workspace时先写staging、逐file复核，再原子publish为session workspace。失败删除staging并关闭全部owner。runtime只接收已验证file table，source path和临时文件名不参与semantic identity。

H6不新增通用`RunTransport`。它把`HOST`与`SHIZUKU_SHELL`分别映射到App UID与Shizuku两条现有`IRunHost`方法集、client/service生命周期：`setCallback`登记回调，`prepare`接收v2 metadata parcel和所需只读PFD，endpoint物化并重验workspace，`start`调用同一个`PluginRunRuntime`，随后继续使用callback/snapshot、`cancel`、`requestClose`与`destroy`。Shizuku必须逐文件PFD复制；App UID可以使用同UID只读root retention或同一PFD物化，但H6只能按现有client/service事实选择最薄映射。跨进程失败、事实留存及UNKNOWN边界也在H6按真实调用链设计。Desktop只请求`HOST`，其平台壳不实现Android Binder概念。

### 11.5 Run runtime、PluginPaths、RunResources与Registry

`PluginRunRuntime`在destination从本地re-admitted closure打开owners，顺序与现有H2循环依赖的真实构造保持一致：module loaders → context factory → service runtime → ExtensionArea → 绑定context的extension/service views → Operation runtime admission → RUN_SESSION scope → `RunResources`/generated dispatchers/Registry。它不打开PersistentStateStore、UI_SESSION、PREPARATION_SESSION或PluginDataRuntime。service runtime的HOST/PLUGIN实例仍可能被RUN_SESSION service按正式ServiceContainer合同懒创建，但只属于本PluginRunRuntime，绝不复用source实例；关闭时由service runtime负责逆序关闭child scope和这些root instances。

`PluginRuntimeContextFactory`改为按runtime注入module-scoped `PluginPaths`；普通PluginRuntimeSet仍得到不可用run paths，只有materialized run context才能按manifest的`logicalName -> verified local path`映射返回native库。未声明logical name、跨module native或workspace escape在插件调用前拒绝。source侧generated encoder及其Constructor只在source UI lease内使用；snapshot不携带它们。destination必须用自己的module loader重新准入encoder/dispatcher class identity与descriptor，并只实例化destination dispatcher。

`RunResources`只读冻结表：`checkConfiguration/checkArtifact`无副作用且不实例化service；`configuration`按冻结type的module ClassLoader serializer解码canonical JSON并再次validate；`artifact`只返回带exact ref的verified workspace path。它不暴露catalog、manager、任意filesystem path或写入口。

`OperationRuntimeAdmission`在H2验证结果之外保留每个surface的exact owner、generated dispatcher constructor和descriptor。每个session据此建立一个Host-owned Registry：

1. `invoke`先确认surface/operation存在且domain兼容，再以generated recursive guard验证request及ref membership；失败返回`Refused/NONE`，不得构造目标RUN_SESSION service。
2. dispatcher按需构造，构造器仍只接收`RunResources`和scope-bound exact service resolver；RUN_SESSION service懒创建并由scope统一逆序关闭。
3. 每个实际进入dispatcher的调用分配单调run-local invocation id并只执行一次。Registry把合法返回映射为fact；未捕获异常或协程取消不确定记`Unknown`，不自动重放。H6另把process death映射为UNKNOWN。
4. `facts()`只返回invocation id、OperationRef、terminal、effect和stable reason，不保存request/result。每次fact生成即由session保存；H6只把主进程实际收到的facts视为跨进程存活事实。

Backend primary由session直接调用同一个Registry。Preparation不获得Registry对象或异步job；H5在`PreparationContext`增加同步`invokeOperation(executionDomain, OperationCall): OperationCallResult`，内部只从本Preparation已经冻结的configuration/artifact inputs物化一个PREPARATION_CHILD session，启动后等到其cleanup完成才返回；call引用未在父request中声明的输入会在child service构造前拒绝，绝不回查live manager。Context同时登记该child owner；parent stop/close会幂等stop并等待child关闭，之后才按H4既定顺序清理context→tool→PREPARATION scope→input snapshots。该入口不持久化结果，也不改变Preparation成功发布条件。

H5中该同步child入口只为`HOST`建立本地session；请求`SHIZUKU_SHELL`返回pre-entry route-unavailable结果且不构造child service/native。H6把该身份接入现有Shizuku RunHost后才改变路由可用性，不改变Operation声明、request或result合同。

### 11.6 terminal、清理与失败语义

`PluginRunTerminal`分别保存：目标Operation的`OperationOutcome<OperationValue>`（或runtime级未进入结果）、`OperationFact`列表、`RunCleanupFact`列表和runtime事实。cleanup fact至少区分dispatcher、RUN_SESSION services、extensions、module loaders、workspace；第一失败作为cleanup主事实，后续失败仍全部尝试并保留。cleanup failure不能把primary失败改成成功，也不能抹去已完成的primary outcome；若primary宣称Completed但其effect资源是否安全释放无法确定，总体session verdict为UNKNOWN，同时保留原primary Completed与cleanup failure供UI呈现。

H5的`PluginRunTerminal`是进程内typed值：包含run identity、primary outcome、ordered OperationFacts、ordered cleanup facts和runtime事实；Completed result继续按冻结success `OperationType`复验。H5不定义terminal wire envelope、fact ack或digest协议。H6把同一typed terminal投影到现有`RunHostSnapshot`/callback可承载的AIDL结果；shell进程死亡时只保留Host已经实际收到的事实并报告UNKNOWN，不据缺失事实重放operation。

严格终结为：停止接收invoke → 等待/取消active invocation → dispatcher owners → RUN_SESSION scope → ExtensionArea构造实例 → service runtime（含懒创建HOST/PLUGIN roots与plugin JNA close）→ module loaders → input/workspace owners。每个owner内部仍按自身逆序close；全部步骤继续尝试。`PluginRunSession`在最后一步完成前保持CLOSING；上层runtime close必须busy-refuse。仅在dispatcher/service尚未构造且guard/materialize失败时可稳定`Refused/Failed(effect=NONE)`；native已进入后的跨进程死亡由H6报告`Unknown(effect=UNKNOWN)`。

### 11.7 逐文件实施范围与非目标

| 动作 | 范围 |
|---|---|
| MODIFY | `plugin/api/.../OperationIdentity.kt`、`OperationRuntime.kt`、`RunResources.kt`：把未发布`APP`与`DESKTOP_CHILD`原子合并为`HOST`，保留`SHIZUKU_SHELL`且不留旧别名；增加generated `OperationRequestEncoder`/`EncodedOperationRequest`合同及PreparationContext同步child Operation入口；更新API contract tests与ABI dump。 |
| MODIFY | `plugin/core` v2 operation bean/codec/semantic admission、`plugin/operation-ksp`、`plugin/ui-api`及所有Host/testkit/fixture consumers：把v2 operation manifest/KSP/admission/test值统一改为`HOST`/`SHIZUKU_SHELL`，按完整manifest platform矩阵判断兼容；声明、生成并测试public request encoder，保留dispatcher runtime decode/guard；不开放作者手写encoder。现有package schema不枚举v2 operation domain，无需改动。 |
| MODIFY | `plugin/host/.../PluginRuntimeContext.kt`、`ServiceContainerImpl.kt`、`OperationRuntimeAdmission.kt`、`PluginRuntimeSet.kt`、`PluginDataRuntime.kt`：注入run paths、冻结入口、run child lease、stop-handler枚举及admission runtime metadata。 |
| ADD | `plugin/host/.../PluginRunSnapshot.kt`、`LocalRunMaterializer.kt`、`PluginRunRuntime.kt`、`OperationRegistryImpl.kt`及对应tests；文件可按实现职责进一步拆分，但不得另建平行owner。 |
| MODIFY | `plugin/testkit`与H2 executable fixture：提供真实generated Backend primary/child operation、native path和HOST runtime fixture。 |
| MODIFY | 两份全局UML及本change proposal/spec：只反映本批目标/完成状态，不把H5 fixture写成production。 |

H5不修改`app/` production source、AIDL、Manifest、旧RunHost或`:plugin:packages:diagnose`；不实现Custom脚本引擎、43499/43284/98260、真实Extractor算法、Android picker、市场更新、Desktop App壳、AVD或真机攻击。若现有H4 snapshot不能在不复制live manager authority的情况下冻结，或H6确认现有`IRunHost.prepare`无法通过替换parcel/PFD内容承载v2 closure，本设计失效并返回Design，不用临时adapter或通用transport绕过。

### 11.8 备选、裁决与验收矩阵

- **拒绝扩展旧v1 AIDL为v1/v2联合请求。** 它会产生可空字段组合、双validator及H6清理债，且旧字段围绕backendKey/profile/Payload/Finish而非Operation closure。
- **拒绝`APP`、`DESKTOP`、`DESKTOP_CHILD`执行域及通用`RunTransport`。** Android/Desktop兼容由module target表达；默认平台身份统一为`HOST`，只有Android额外发布`SHIZUKU_SHELL`。Android production已有App UID与Shizuku两个真实`IRunHost`进程边界，Desktop拓扑不进入插件API。
- **KMP target与manifest platform分层。** Gradle源码目标仍只有Android与Desktop JVM；manifest保留`ANDROID`、`DESKTOP_LINUX`、`DESKTOP_MACOS`、`DESKTOP_WINDOWS`、`UNIVERSAL`用于包/module准入。`HOST`兼容这五种platform，`SHIZUKU_SHELL`只兼容`ANDROID`；`UNIVERSAL + SHIZUKU_SHELL`与任一Desktop platform + `SHIZUKU_SHELL`均在构造service前拒绝。architecture枚举不改变该矩阵。
- **拒绝H5新增第二套v2 AIDL并与v1并行激活。** H5只交付进程内snapshot/runtime和本地fixture；H6一次替换现有Android `prepare` payload与activation。
- **拒绝在App进程复用UI PluginRuntimeSet的ClassLoader/service实例。** run必须从冻结closure重建独立RUN_SESSION owner，才能在reload/update后保持身份与清理顺序。
- **拒绝把typedInput或插件对象引用直接跨ClassLoader/进程传递。** UI owner只负责generated encode；独立run runtime只消费canonical OperationValue和snapshot文件。
- **拒绝把`BackendRunDraft.typedInput`直接改成作者手组的OperationValue。** KSP public encoder保留typed插件开发体验并提供完整ref枚举；Host仍不理解DTO字段。
- **拒绝让Preparation直接拿全局Registry或suspend/polling job。** 显式execution domain的同步child入口满足Extractor一次调用完成后返回，同时仍复用相同Registry/runtime。

H5通过条件：

- Backend draft中的CPU=4、attempts=20及嵌套configuration/artifact refs经generated public encoder进入FrozenRunSnapshot后精确相等；错误DTO class、encoder identity漂移、漏列、多列、重复、type/digest漂移均在service构造前拒绝。
- snapshot typed-value tests覆盖全部OperationValue与OperationType分支、Long/ULong边界、decimal、UTF-8、bytes、identity/ref/module/file records；独立runtime重建后逐值相等且任一payload digest漂移拒绝。Binder/AIDL字节编码留给H6。
- required/optional dependency、跨plugin surface provider、loader order、file digest和target/domain均按冻结closure重验；无关Backend surface和caller-only UI/tool module不进入run runtime；selection/update/reload发生后活动run仍只看到旧snapshot。
- HOST fixture覆盖snapshot owner transfer、terminal、nonblocking stop、close和runtime failure，得到预期primary outcome与OperationFacts；Android App UID/Shizuku process、PFD copy、process death和AIDL均保持`NOT_RUN（H6）`，Desktop产品壳保持`NOT_RUN（P-UI-CORE-001）`。
- H5本地入口收到`SHIZUKU_SHELL` snapshot或Preparation child request时，在materializer/service/native前稳定拒绝且不降级到Host进程；此结果不冒充H6 Shizuku production验证。
- Android与Desktop target上的兼容module均可声明平台中立`HOST`；Desktop target声明Android专用`SHIZUKU_SHELL`时必须在service、materializer与operation构造前拒绝。旧`APP`、`DESKTOP_CHILD`值不再存在于v2 operation API、生成manifest、Host admission、ui-api、testkit、fixtures或ABI中；H6切换前仍存在的v1 Backend/RunHost `APP`不属于该断言。
- admission矩阵逐项覆盖`ANDROID + HOST/SHIZUKU_SHELL`、三个Desktop platform各自`+ HOST`、`UNIVERSAL + HOST`的接受路径，以及三个Desktop platform和`UNIVERSAL + SHIZUKU_SHELL`的拒绝路径；KMP Desktop JVM承载差异不新增execution identity。
- destination从本地manifest重新admit；source/destination encoder/dispatcher/service Class identity不同且不传反射对象。RUN_SESSION service依赖懒创建root service时，两层均exact-once close；root/extension/service close failure仍继续关闭loader/workspace并形成有序cleanup facts。
- generated dispatcher只懒创建一次对应RUN_SESSION service；普通primary与Preparation child调用相同service实现。invalid guard不构造service/native；valid call恰好执行一次。
- plugin `PluginPaths.nativeLibrary`只能取得本module已声明verified path；Host无`System.load/JNA`调用。native throw、malformed outcome、stop race、runtime failure和service close failure分别保留primary/fact/cleanup且零自动retry；跨进程worker death属于H6。
- parent Preparation stop在child执行中发生时，tool和child stop均至多一次，child cleanup完成后才继续H4 cleanup；失败/UNKNOWN child不能发布Preparation batch。
- 所有Host unit/fixture、SDK ABI、OpenSpec strict、architecture D0适用门通过；Android Binder/AVD/真机为`NOT_RUN（H6）`，不得把fixture PASS写成production或设备证明。

<a id="host-h6-exact-slice"></a>

## 12. H6 exact slice：Android `IRunHost`接线、Diagnose v2与production原子切换（待批准）

### 12.1 CDA EVOLUTION事实、能力与边界

本节使用CDA **EVOLUTION**。H6不另造执行框架：保留已经过真实Android生命周期测试的两条carrier及其唯一方法序列——`setCallback → prepare → start → callback/snapshot → cancel → requestClose → destroy → physical process death`；替换的是carrier内部仍围绕`backendKey/profile/Payload/Finish`、`Flow`和`diagnostic-v1`构造的业务内容。H5已经提供唯一目标执行owner：`FrozenRunSnapshot → MaterializedRunWorkspace → PluginRunSession → PluginRunRuntime/OperationRegistry`。H6的能力是让Android主进程冻结的同一snapshot在App UID `:flowhost`或Shizuku shell UserService中重建并执行，并让现有Diagnose成为第一个真实v2 Backend consumer。

已核对的source baseline：

- **VERIFIED**：`AppRunHostClient`和`ShizukuRunHostClient`都按同一AIDL方法序列运行，terminal后要求`requestClose/destroy`并观察binder物理死亡；异常死亡进入`HOST_DIED`且不会自动重试。
- **VERIFIED**：当前`RunHostRequest`只携带一个v1 plugin archive、profile/Payload/Finish metadata及其PFD；`RunHostController`最终构造`Flow`和旧六层`RunReport`，不能表达H5 module closure、Operation type/value、configuration/artifact snapshot或OperationFacts。
- **VERIFIED**：H5 snapshot只含跨ClassLoader值与文件owner，destination会从workspace manifest/code-root descriptor重新admit；它未定义Android wire。`LocalRunMaterializer`只接受`HOST`，所以不能被伪装成Shizuku实现。
- **VERIFIED**：当前`:plugin:packages:diagnose`仍使用format 1、`DiagnosticBackendEntryPoint/DiagnosticBackendRun`和自制v1 packaging task；`:app`只在androidTest依赖`:plugin:host`，production composition仍初始化v1 catalog/freezer/dispatch。
- **DERIVED**：若保留旧`RunReport`或v1 plugin loader作为v2结果/请求的中间层，就会形成第二个成功判据和双validator；若App UID走直接path而Shizuku走PFD，则会形成两个materializer事实。H6必须让两域共用同一wire、PFD复制、workspace admission和terminal模型。
- **UNKNOWN但不改变拓扑**：代表性真实插件closure的Binder metadata大小与FD数量尚无测量。H6保留现有parcel预算检查，以真实App UID/Shizuku测试测量；超出平台承载能力时在`prepare`阶段拒绝且不进入operation，不为此引入分片协议或通用transport。

H6只覆盖Android production与Diagnose v2。Desktop仍由未来平台Host把`HOST`映射到本地或child JVM；Custom引擎、43499/43284/98260、真实Provider/Extractor、外部插件导入UI和额外ABI不是本批。插件仍是主动安装的可信代码；这里的hash/type/closure复核是质量、身份和失败隔离，不增加permission/grant系统。

`runtime-foundations`、`runhost-foundations`、`diagnose-handoff-foundations`与`builtin-diagnose-plugin`仍是当前v1实现的事实/沿革来源，不被回写成“从未存在”。H6获批并实现后只取代其中旧production Flow/RunReport、format-1 Diagnose和v1 RunHost payload的目标规定；既有native/common-handoff与Android framework生命周期证据继续保留。H6完成前当前事实仍按旧change与当前UML读取。

### 12.2 production owner与唯一调用链

主应用进程新增一个application-scoped Android v2 Host owner（实现名可按源码职责命名，不成为插件API）。它在首次初始化时：把APK内置`.glplugin.zip`复制到一次性安装输入；调用H1 `PluginManager.installBundled`；以Android target/ABI/SDK/Host API构造固定`PluginRuntimeSet`；打开唯一`PluginDataRuntime`、`PluginUiHost`和`PluginRunCoordinator`；成功后`markReady`。内置和外部插件从安装目录起完全同路，内置身份只影响bundled selection/reseed，不获得另一套loader或runtime。

App的Backend route从`PluginUiHost.entries()`取得`ghostlock.backend` exact ref，持久选择只保存`StableExtensionRef`并在当前固定PluginSet解析为exact ref。页面打开该exact Backend UI session并直接嵌入`PluginUiHost.Content(session)`；Host同时把primary operation声明的domains及当前Android carrier可用标记投影为该session唯一`BackendExecutionDomainController`，只有可用交集可被`select`，插件UI负责呈现它。点击运行时不取出插件DTO，而是把仍开放的同一session交给`PluginRunCoordinator.freezeBackend`。freeze在同一session lease内读取controller已选值和当前canonical locale各一次；选中域已不可用就拒绝，不自动fallback。freeze返回snapshot后，App按snapshot的`ExecutionDomain`只选择一个现有client：`HOST → AppRunHostClient`，`SHIZUKU_SHELL → ShizukuRunHostClient`。UI session可在freeze完成、snapshot已接管所有输入后关闭；运行不再依赖UI ClassLoader或live manager。

H6只在cutover时做一次旧App选择迁移：`AttackExecutorKind.APP → HOST`、`SHIZUKU → SHIZUKU_SHELL`；旧Diagnose backend key解析为`StableExtensionRef(com.ghostlock.diagnose, main, ghostlock.backend, diagnose.backend)`。新安装默认Diagnose+HOST；旧backend无法解析时选择内置Diagnose，旧Shizuku选择在迁移当刻不可用时持久为HOST。迁移完成后只保存stable Backend ref和每Backend的Host-owned domain selection；之后Shizuku临时不可用只使选择标记为unavailable并拒绝freeze，不再静默改为HOST。

```text
App PluginUiHost / exact BackendUiSession
  -> PluginRunCoordinator.freezeBackend(session)
    -> FrozenRunSnapshot (唯一跨进程语义输入)
      -> AndroidRunRequestOwner (typed metadata + read-only PFD batch)
        -> existing AppRunHostClient OR ShizukuRunHostClient
          -> existing IRunHost lifecycle
            -> AndroidPfdRunMaterializer (same code for both roles)
              -> MaterializedRunWorkspace
                -> PluginRunRuntime.start()
                  -> PluginRunSession / OperationRegistry / plugin Kotlin+JNA
```

App不再经`BackendDescriptor → AndroidRunInputFreezer → FrozenRunInput → RunHostRequest(v1) → Flow`。H6 final activation同批移除该production chain、`RunHostPluginLoader/PluginBackendFlow/DiagnosticBackendRun`和format-1 Diagnose合同；不得保留隐藏feature flag、v1/v2联合parcel、结果translator或“失败时回退v1”。旧Payload/Finish产品编辑功能可作为尚无v2 Backend消费者的独立UI/持久设置保留，但不能再进入production RunHost，也不能冒充v2 Backend input authority；将来真实Backend只能由自己的Compose draft和公开Operation定义接入。

### 12.3 Android request wire与PFD ownership

`IRunHost`的方法、transaction序号和one-shot client/service生命期不变；`prepare`的参数原子替换为v2 request，旧字段不保留。H5生成run id时同批收口为现有`IRunHost`接受的32位小写hex（不再使用带连字符UUID）；Android外层会话分配positive generation，generation只用于Binder陈旧调用隔离，不进入插件Operation语义或snapshot closure identity。v2 request的metadata是显式typed Parcel记录，不使用Java serialization、JSON envelope、反射字段扫描或zip字节作为wire：

- run id/generation、Host API、run kind、execution domain、canonical locale tag、caller exact ref、primary `OperationRef`；
- frozen request/success `OperationType`与request `OperationValue`的有序扁平node表；node带显式kind、nullable/child count、field name及规范decimal/string/bytes payload，decoder必须完整消费且拒绝未知tag、悬空/多余node和重复object key；
- exact plugin identity表及dependency-first included module `(plugin identity, module id, file ids)`表；module声明本身不重复编码，endpoint必须从随附manifest重新admit并验证module order/model/declared paths；
- plugin file表 `(file id, plugin identity, relative path, role, size, SHA-256, read-only PFD)`；
- configuration表 `(ConfigurationRef, PluginTypeId, media type, payload file id/PFD)`与artifact表`(ArtifactRef, media type, size, payload file id/PFD)`。

主进程的Android request owner是`FrozenRunSnapshot`的唯一接管者。它先为每个installed file打开只读regular FD；configuration bytes和不能直接提供稳定文件FD的artifact reader只复制到本run transfer staging，复核size/digest后以只读regular PFD打开。全部metadata/PFD成功建立后才关闭snapshot的source leases；任何中途失败逆序关闭FD、删除transfer staging并关闭snapshot。client调用`prepare`返回后关闭自己持有的全部PFD并删除transfer staging，因为endpoint在`prepare`同步返回前已经取得独立dup并完成或失败清理。

Binder endpoint先检查parcel预算和结构，再逐个验证PFD为readonly regular、复制为endpoint owner，并在`finally`关闭Binder解码对象中的FD。随后App UID与Shizuku都进入同一个`AndroidPfdRunMaterializer`：创建私有staging workspace，逐文件copy，验证精确byte count/SHA-256、拒绝symlink/path escape，封为只读，原子publish。它以worker实际SDK、process bitness/architecture、Host API和目标domain构造`HostCompatibility`，从本地manifest/code-root descriptor重新admit exact included closure，要求target、module order/model/path set和冻结metadata一致，再产出H5 `MaterializedRunWorkspace`。worker使用自己的`AndroidModuleClassLoaderFactory`和process-private optimized-code directory；不读取主进程live PluginSet、selection、DataRuntime或私有path，App UID也不走“同UID直接path”捷径。

不新增固定的插件包大小、entry数量或单payload上限。平台Binder parcel预算继续约束metadata；大内容全部走PFD。若实际FD数量或metadata超过Android carrier能力，request在任何service/native entry前稳定拒绝；是否需要未来的bundle/分批carrier只能由测量另立设计，H6不预建。

### 12.4 worker controller、callback与终态

旧`RunHostController`围绕`Flow/RunReport`的候选模型被一个v2 one-shot controller替换；现有`RunHostStateMachine`的identity/generation、idempotent prepare/start/cancel/close规则可在去除v1字段后复用。controller只拥有：已物化但未启动的`MaterializedRunWorkspace`，或已启动的唯一`PluginRunSession`，以及callback/snapshot事实。`start`原子把workspace移交`PluginRunRuntime`并启动session；`cancel`只调用幂等非阻塞`requestStop`，不声称rollback；`requestClose`必须等session到`CLOSED`后才释放剩余owner；`destroy`仍只有在无运行中物理owner时授权process exit。

worker的`PluginRuntimeEnvironment.logs`直接映射到现有`onLog` callback；Host不解析日志来决定结果。worker从wire的canonical locale tag和已验证bundle files建立可关闭的run-local `PluginMessages`，不查询主进程locale或registry。H6给`OperationRegistryImpl`增加Host内部fact observer：一个invocation形成最终`OperationFact`并进入session事实表后，按完成顺序best-effort发送新增`onOperationFact` callback；它不是plugin API、没有ack、没有retry。InvocationId仍在调用开始时单调分配，所以并发调用的完成/fact顺序可以是`[2,1]`；wire不对id数值排序。terminal仍只在H5全部cleanup完成后发送一次，并同时可由`getSnapshot`读取。terminal parcel显式携带primary `OperationOutcome<OperationValue>`、ordered facts、ordered cleanup facts、runtime failure和verdict；main decoder用冻结success type重新验证Completed value，拒绝未知tag、非法effect组合及重复或冲突invocation id。

主进程以`runId/generation`过滤所有callback；OperationFact按invocation id只接受一次，重复或冲突值使run为UNKNOWN，但id数值不必递增。terminal必须按相同完成顺序包含主进程已收到facts的同值前缀；缺少、篡改或顺序冲突为malformed UNKNOWN。由于同一个oneway callback binder上worker先发送fact、cleanup后才发送terminal，不增加sequence ack协议。`getSnapshot`只是callback丢失/进程仍存活时的同一事实补读，不成为另一套terminal authority。

失败语义固定如下：

| 最后确定事实 | 主进程结果 |
|---|---|
| `prepare`拒绝/复制或admission失败，`start`未接受 | pre-entry refused/failed，effect `NONE` |
| `start`接受后收到合法worker terminal | 使用该`PluginRunTerminal`，再完成close/destroy/death验收 |
| `start`接受后binder意外死亡或永远无合法terminal | synthetic `UNKNOWN/UNKNOWN`；只保留已收到facts，添加worker-process cleanup failure，零重放 |
| terminal合法但`requestClose/destroy`或预期process death失败 | 保留primary outcome/facts，同时总体verdict降为UNKNOWN并记录transport cleanup failure |
| main client自身在start前取消 | 调用`cancel`/close；若start未接受则NONE，否则遵循UNKNOWN保守边界 |

App UID与Shizuku继续要求terminal drain后`requestClose → destroy → binder death`才向外发布最终结果。物理死亡是carrier cleanup事实，不得把Operation Completed改写为“攻击回滚”；反之仅有日志、native status、callback到达或进程退出也不能升级为Completed。

### 12.5 Diagnose v2 package与App presentation

`:plugin:packages:diagnose`改为format-2单main module插件，并直接使用`com.ghostlock.plugin-package`、Operation KSP与统一`.glplugin.zip` producer；保留本插件C++源码、ARM64 DSO、插件自有JNA依赖与独立tests，但删除format-1 manifest、v1 entry/run类和专用重复manifest/package validator。main module声明：

- 一个`ghostlock.backend` extension及其`BackendUiFactory`；Compose必须呈现Host-owned execution-domain controller：两域可用时用户可在HOST与SHIZUKU_SHELL间选择，某域不可用时显示其不可用状态，只有一个声明域时才可简化为只读状态；仍由插件拥有响应式布局；
- 一个`ghostlock.operationSurface`和唯一primary `run` Operation，domains为`HOST`、`SHIZUKU_SHELL`；
- 一个RUN_SESSION service实现该surface；插件Kotlin在首次触及JNA `Native` class前以`System.load(PluginContext.paths.nativeLibrary("jnidispatch"))`装载本module声明的verified dispatch DSO，再以JNA absolute path装载`nativeLibrary("ghostlock_diagnose")`并拥有call/close；Host不调用`System.load`或JNA；
- request为插件main module拥有的public空字段`@Serializable class DiagnoseRunRequest()` PluginDto，Backend UI session的`buildRunDraft`显式构造该对象；不使用builtin `Unit`充当primary request。success仍为builtin Unit；KSP/descriptor admission测试必须覆盖该零字段class。所有native round-trip、uid/pid/nonce、native log和shell handoff事实都满足才返回`Completed(Unit, NONE)`，已知诊断失败返回稳定`Failed(code, detail, NONE)`，取消不确定或无可信native结果返回`Cancelled/Unknown`，不得用日志文本决定pass。

plugin runtime log通过`PluginContext.logs`进入worker callback。H6同时关闭首次production consumer暴露的i18n合同缺口：当前`I18nBundleModel(namespace,path)`只能为一个namespace声明一个文件，无法表达多locale。由于format 2尚未发布，同批直接把声明改为`(namespace, locale, path)`，唯一键为`namespace+canonical BCP-47 locale`，其中`und`是必需default；不保留旧二字段别名。解析用JVM locale canonicalization产生`toLanguageTag`值，拒绝空、非法或非规范tag，并在规范化后检测`namespace+locale`冲突。App的统一MessageRegistry按exact tag → language-only → `und`选择UTF-8 `.properties`，发布observable locale；run snapshot在同一UI-session freeze线性化点只读一次当前canonical locale，并已包含included modules的全部bundle files。worker在自己的workspace建立同规则可关闭的只读`PluginMessages`，不通过Binder反查主进程；运行中App locale变化不改变该run。不引入Android XML插件合同或Diagnose专用i18n。

App外层会话状态直接保存generic v2 terminal/facts/cleanup，不再保存旧`RunReport`、`DiagnosticOutcome`或backendPrimitive/root-script/Payload/Finish六层投影。Host通用UI可显示运行phase、Operation terminal/reason/effect及cleanup；Diagnose的pass条件就是primary `Completed(Unit)`且session verdict `COMPLETED`、无cleanup/transport failure。诊断报告也序列化这组v2事实，不通过backend-specific mapper重建旧字段。未来插件若要自定义结果呈现，应基于公开Operation结果/插件UI合同另立真实consumer设计；H6不添加无消费者的临时result UI接口。

### 12.6 串行实施、删除范围与失效条件

H6内部按一条写入流串行完成；只有最后一步改变production activation：

1. **H6.1 dormant Android carrier core**：在`:plugin:host` Android source实现snapshot→PFD request owner、PFD→workspace materializer、fact observer及run-local message环境，以不连接production `IRunHost`的Android tests验证owner与codec model；当前v1 service继续是唯一激活路径，不新增第二AIDL service。
2. **H6.2 production原子替换**：同一个可构建批次内完成format-2 i18n三字段收口、Diagnose v2 producer、原`IRunHost` request/callback/snapshot的v2替换、AppContainer/UI/report接线和全部v1删除。中间提交不得留下无法构建的v1 App + v2 builtin，最终APK不生成或备份v1包。
3. **H6.3 Android验证与定点修复**：先跑两域instrumentation/AVD lifecycle与kill matrix，再跑具名ARM64真机Diagnose；只修正观测到的同一设计实现问题。任何需要双路、分片、重试或新owner的发现返回Design，不以验证批新增旁路。

H6允许保留现有AIDL接口名、client绑定、service类名、Manifest process声明、Shizuku binding和物理death/quarantine实现；允许复用去v1化后的identity/state machine、日志connector与poller。以下必须删除而不是改名隐藏：format-1 Diagnose manifest/packager；`DiagnosticBackendEntryPoint/DiagnosticBackendRun`及其loader；v1 `RunHostRequest`的backend/profile/Payload/Finish字段与codec；`RunHostPreparedCandidate.flow`和`PluginBackendFlow`；旧`RunHostSnapshot`六层report parcel/mapper；App production的`AndroidRunInputFreezer/BackendDescriptor` dispatch入口及所有v1→v2 translator。由全树consumer scan确认无消费者后，连同仅服务该链的旧catalog projection、Flow/RunReport model、tests/keep rules一起删除；不能为了减少H6 diff留下已无权威的可编译平行架构。

若Android KMP library无法稳定提供H6所需PFD/platform实现，可把Android-only carrier代码放入一个普通Android library module；这只是`:plugin:host`的Android adapter，不获得独立业务owner或通用transport API。若现有AIDL方法序列无法在不增加第二production route的情况下承载同步PFD materialization，或v2 Diagnose无法在同一RUN_SESSION service保持现有native/JNA/handoff语义，本设计失效并返回Design；不得以旧Flow fallback、联合parcel或Host加载native绕过。

### 12.7 备选裁决与验收矩阵

- **选择两域同一逐PFD materializer。** 多一次App UID copy换来唯一workspace/admission事实和与Shizuku相同的所有权；拒绝App UID直接path捷径。
- **选择保留`IRunHost`生命周期、替换payload/controller。** 现有bind/death/quarantine已经解决Android进程所有权；拒绝新建`RunTransport`、第二AIDL service或Desktop carrier抽象。
- **选择v2 terminal作为App结果authority。** 拒绝把OperationOutcome翻译为旧六层`RunReport`，也拒绝让日志文字成为Diagnose结果。
- **选择worker推送final fact、main保存已见前缀。** 这满足进程死亡后不伪造事实；拒绝ack/replay journal，因为operation不可自动重放且当前无断线续跑需求。
- **选择最终activation同批删除v1。** dormant H6.1测试不构成第二production route；H6.3后不存在runtime fallback。拒绝长期兼容层。

H6通过条件：

- wire round-trip覆盖全部`OperationType/OperationValue`分支、Long/ULong/decimal/bytes、identity/module/file/configuration/artifact records；未知tag、node未完整消费、重复key、非法effect、重复/冲突fact id、Completed type mismatch均在App呈现成功前拒绝。并发调用按完成顺序传输`[2,1]`是合法情形；terminal必须以同一顺序包含已收前缀。
- snapshot→request owner→Binder decoded FD→App UID/Shizuku private workspace逐owner测试；任何open/dup/copy/hash/admission/atomic publish失败都逆序关闭并零operation entry，prepare返回后主进程transfer staging可删除。
- App UID与Shizuku instrumentation各执行同一v2 Diagnose package：worker UID/domain符合目标，generated dispatcher只调用primary一次，JNA从本module verified path装载，native与shell日志走callback，合法terminal后物理process death；两域不读取installed path。
- kill matrix至少覆盖prepare复制中、start接受前、dispatcher/native进入后、fact发送后terminal前、terminal后close前、destroy后death未到；分别证明NONE或UNKNOWN边界、已见facts前缀、零retry及workspace/FD清理。真实process kill证据仍由既有具名device/AVD门记录，普通unit测试不得替代。
- Diagnose v2插件自己的unit/native/package tests、KSP descriptor/admission、独立ClassLoader/JNA close和Host contract tests通过；最终APK只含format-2 builtin archive，format-1字符串/class/manifest/packager无production consumer。
- App UI真实嵌入Diagnose Backend Compose session，运行按钮在同一open session冻结draft；terminal/facts/cleanup进入通用UI与diagnostic report。旧`BackendDescriptor/FrozenRunInput/RunReport/diagnostic-v1`不再是production authority。
- 适用`:plugin:api/:plugin:ui-api/:plugin:core/:plugin:host/:plugin:packages:diagnose/:app`构建测试、AIDL/ABI/schema golden、OpenSpec strict、architecture D0与`git diff --check`通过。AVD可证明framework wiring；任何“Diagnose真机通过”仍要求目标ARM64真机日志与产物身份，不因设计、unit或AVD通过自动成立。
