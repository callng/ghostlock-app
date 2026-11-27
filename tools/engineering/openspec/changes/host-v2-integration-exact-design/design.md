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
