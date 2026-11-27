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

## 5. Backend RunHost snapshot and transport

Backend UI session从typed state/provider/config/artifact选择构造`BackendRunDraft`。Host要求primary request为non-null PluginDto，并用generated converter/serializer编码为OperationValue，不自己组装字段，并冻结：

- backend extension id、primary OperationRef、request/success OperationType；
- 当前PluginSet已解析的精确plugin/module dependency closure及loader order；
- 每个closure成员的plugin identity、module id、file digests、code/native/resource roots；
- configuration/artifact snapshot bytes与digests；
- execution domain、Host API identity。

domain transport：

- APP：持有同UID只读installed roots，RunHost逐file重验digest；
- SHIZUKU_SHELL：Host为closure files及input snapshots打开只读PFD，wire传metadata+PFD；shell复制到private disposable workspace并重验，绝不直接读取app-private path；
- DESKTOP_CHILD：持有本地只读roots，权限不同时使用相同workspace materialization接口。

transport关闭input descriptors后，RunHost单独拥有workspace。它按冻结顺序建立module loaders、RunResources、RUN_SESSION services与OperationRegistry，解析primary OperationRef并通过generated dispatcher调用一次。存活路径按primary invocation、dispatchers、run services、plugin/module services、loaders、workspace逆序close；materialize/hash/load/service/dispatch任一失败都在native entry前终止并清理。需要协作停止的已实例化service可实现RunSessionStopHandler，Host至多调用一次并同时取消operation coroutine。

Backend Kotlin拥有Flow和JNA load/call/close；`PluginPaths`只解析run workspace内本module声明的native。Host组合transport/process/plugin report/cleanup facts；process death、malformed report和close failure保留UNKNOWN external effect，不冒充rollback或SUCCESS。

Custom复用同一transport/lifecycle：draft选择script、execution domain、AllCompatible或Explicit surface selection及configuration/artifact refs。Host冻结Custom module、selected surface providers、Extractor catalogs、immutable input snapshots及精确dependency closure；RunHost先创建RunResources、generated guards/dispatchers和OperationRegistry，provider RUN_SESSION service保持懒创建。Custom可先读取Extractor表，再一步调用Backend公开攻击、Extractor算法及NativeBinding/JNA-backed方法。generated guard按统一OperationType树递归检查DTO/collection内所有ref，并经无副作用RunResources membership API确认type/digest；转换或任一ref不匹配在provider service构造前REFUSED/NONE。Host只路由调用且不自动重试；进入service后的异常、死亡或取消不确定保留UNKNOWN effect。Registry在每次dynamic调用终结后通过既有run IPC发送不含参数的OperationFact，主Host累积已送达facts并在worker死亡时保留它们；未送达调用不据此重放。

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
7. H5 BackendRunHost APP/SHIZUKU/Desktop fixture。
8. H6 Diagnose atomic cutover/delete v1。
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
| Android APP/SHIZUKU | same snapshot | APP pinned roots and shell PFD workspace yield same verified closure | H5 |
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
- **UNKNOWN且H4不阻断**：Android/Desktop最终picker UI、真正child process协议和Extractor子Operation执行。H4的PreparationRunner在Host受控worker thread执行tool编排；平台picker接线及tool调用Extractor Operation所需的H5 transport不在本批伪造。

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

H4 `PreparationRunner`直接拥有一个有限worker executor；tool Kotlin编排、PREPARATION_SESSION services和staging都在Host进程内，插件UI不直接管理thread。tool若需要调用Extractor算法，H5再提供子Operation RUN_SESSION与APP/SHIZUKU/Desktop transport；这不会改变Preparation owner。H4证明原子数据行为、stop/close顺序、execute异常以及App进程死亡后遗留staging的启动恢复，不声称Extractor或设备准备已端到端可用。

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

非目标：Android/Desktop实际picker页面、App production接线、Extractor operation执行、RunResources物化、APP/SHIZUKU/Desktop transport、Diagnose迁移、43499/43284/98260真实provider、数据库、catalog compaction UI、插件市场更新。H4不需要AVD/真机；涉及平台worker/设备行为全部`NOT_RUN`并由H5/H6保留原门禁。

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
