# P-BACKEND-X-002/决策06：IntelliJ-style Plugin / Module / Extension / Service 架构

<a id="record-plugin-sdk-v2"></a>
<a id="record-gl-sfg"></a>
<a id="p-backend-x-002-decision-06"></a>
<a id="retained-i18n-goal"></a>

## 0. 状态与取代关系

本文以**CDA EVOLUTION**重做插件架构。决策06于2026-11-26获用户明确认可（原话：`认可 P-BACKEND-X-002/决策06`），取代未获用户批准的决策05；决策05对旧四角色、设置Document双写和单Object Store的批评仍有效，但其logical contribution facets、exact catalog generation、execution grant、capability lease和严格native resolver不再采用。决策03–05、已完成旧v2 source/test/convention与Compose proof仅作沿革和迁移输入。

2026-11-28用户在H6批准前连续纠正配置、UI、日志和运行控制。以下修订保留决策06的IntelliJ式Plugin/Module/Dependency/Extension/Service基础，但取代本文原`Backend + PreparationTool + Extractor + Custom`业务分类、Host直接保存typed JSON configuration、Tool UI、primary Operation即产品终态以及“不需要RunTransport”的目标。H1–H5已经落地的源码仍是当前状态事实，不因目标修订被改写成未实现；其处置见§12的跨批影响。同日，本修订经作者自检、非作者design-critic关闭全部finding后获用户明确回复“认可”；该认可开放后继replacement exact design，不批准production source、AIDL cutover、AVD或真机。接口命名和精确签名仍待后继exact design。

<a id="current-requirements-ledger"></a>

### 0.1 当前需求账本

| 状态 | 需求或结论 | 对设计的约束 |
| --- | --- | --- |
| USER-STATED | 插件是用户主动安装的可信代码 | 不引入per-call grant或恶意插件sandbox作为首版前置。 |
| USER-STATED | 内置与外部插件使用同一安装、装载和运行路径 | 差别只在seed来源、默认启用、可卸载和更新来源；首次安装由Host把APK内置ZIP走普通installer播种。 |
| USER-STATED | 分发格式明确为可手工修改的`.glplugin.zip` | ZIP内普通文件用manifest hash表或Merkle覆盖；CRC只作容器检查，不要求ZIP字节hash、可复现ZIP字节或任意64 MiB/entry数量等固定限制；允许multidex/JAR roots。 |
| USER-STATED | 支持Android与Desktop KMP，UI共享Compose和统一i18n | Host负责平台壳；Host/builtin/external plugin从同一message registry取得UTF-8 bundle，Android XML不是插件公共合同。 |
| USER-STATED | 插件源码包含Kotlin/Compose/C++，SO/KO/DEX/ZIP是构建产物 | Host/App不持有公共backend native；每个插件package有自己的Gradle构建与unit/conformance/integration tests。 |
| USER-STATED | 多ABI不能让设备安装包无谓膨胀 | code/native插件按Android ABI或Desktop OS/arch发布thin target artifact；data-only可保持Universal。 |
| USER-STATED | 业务角色只分Tool、Middleware、Consumer | Operation、UI、native、resource、configuration repository只是贡献，不是第四到第N种插件。 |
| USER-STATED | 通用Tool独立于43499等具体Consumer | 编译器、工具链和Extractor可被多个Middleware/Custom复用，不因组包变成某Backend私有子插件。 |
| USER-STATED | Tool本体无UI | 通用调用UI和导出由同插件组中的Middleware/Consumer贡献；Tool只公开功能、内容表和算法。 |
| USER-STATED | Provider/Middleware UI由Consumer查询并嵌入 | Host不理解父子字段或替插件编排页面；攻击Consumer拥有完整Compose页。 |
| USER-STATED | Configuration CRUD、持久化、序列化、导入导出由插件注入 | Host只提供受控storage/catalog/picker/transaction原语，不解释格式与编辑语义。 |
| USER-STATED | 配置保持文件心智且用户常手改 | 精确文件bytes是内容authority；Document是按需解码快照；原生导入保留原bytes。 |
| USER-STATED | 导入、提取、编辑与data-only资源进入一个查询面 | Host-owned文件与package-backed只读文件物理分层，统一catalog展示；编辑package record先fork。 |
| USER-STATED | 普通用户不手工拼流水线 | Consumer页面把选择、提取、编辑、运行组合成一条龙；高级配置库仍可进入。 |
| USER-STATED | 攻击插件最终在root execution point执行Host Payload/Finish | primary攻击Operation不是单独的产品成功authority。 |
| USER-STATED | native库由插件Kotlin/JNA声明、装载和调用 | Host只提供经过manifest和workspace验证的路径，不绑定symbol、不持有pointer、不代替插件执行native。 |
| USER-STATED | 插件间依赖和Custom调用都经过统一registry | typed service/extension用于普通依赖；公开Operation供动态发现，Custom无后门但可调用插件明确公开的NativeBinding/JNA/内存操作。 |
| USER-STATED | Transport可以保留并传终止等控制流 | Transport是运行控制面；日志、配置和Artifact不进入该通道。 |
| USER-STATED | 攻击Compose可请求用户决定继续重试或清理停止 | 决策请求必须有typed关联和失去UI时的有界保守终结，不能靠日志文本驱动。 |
| USER-STATED | panic可能让terminal和末尾日志全部丢失 | entry前持久化RunAttempt；遗留未终结attempt只能是`ABRUPT_END_UNKNOWN`，不得判坏配置。 |
| USER-STATED | 日志直接采用成熟库 | 现有LogHub保留为当前源码事实；未来目标是库评估后的adapter迁移，不继续自研通用框架。 |
| DERIVED，待整体批准 | 一个逻辑插件由main加content modules组成；真正独立更新/依赖的能力才是独立插件 | 不建立可单独启停的“子插件”生命周期；`.glplugin.zip`只负责组包和原子安装。 |
| USER-STATED | AUTO先查找精确target fingerprint下已验证/偏好的记录 | 无匹配时调用兼容Middleware/Tool，完整静态有效结果保存、选择并继续；完整但有warning的结果先确认；可恢复partial只保存为不可攻击的draft；完全失败不创建正常配置。 |
| USER-STATED | PINNED只接受固定精确ref | ref缺失或不可用时阻断，不静默替换。 |
| USER-STATED | 攻击结果不能理想化反推配置有效性 | 仅当持久化的合法terminal在崩溃/重启后仍存在，才可为同一精确target记录last-known-success/preferred；panic或无terminal只能记`ABRUPT_END_UNKNOWN`，不得判坏或判永久有效。 |
| OPEN | AUTO同target候选排序/平局规则、交互超时值、具体logging库、repository精确接口 | 已确定的AUTO/PINNED生命周期不是OPEN；这里只保留尚需exact design的参数与签名。 |

决策06原版及H1–H5各自已经过的批准只证明其历史基线，不能代替本次认可。2026-11-28跨批修订现已完成独立critic关闭并获用户认可，成为后继exact design的需求/架构authority；它仍不授权任何replacement production source，也不代表AIDL、AVD或真机证据。

## 1. 约束与最简基线

### 1.1 默认信任模型

插件是用户主动安装的可信代码，和IDEA插件一样与Host共享应用权限；ClassLoader用于模块化，不是恶意代码沙箱。安装即允许代码/UI/native运行。首版只做ZIP路径安全、文件hash、descriptor/API/target/ABI/依赖校验、安装代码提示、崩溃隔离和safe mode。签名、来源信誉、细粒度permission/grant可后加，但不阻断核心架构。

### 1.2 最简架构

```text
PluginManager
├── PluginDescriptor / ContentModuleDescriptor
├── PluginInstaller / filesystem scanner / disabled state
├── DependencyResolver / PluginClassLoader
├── ExtensionArea
├── ServiceContainer
├── PersistentStateStore
├── PluginUiHost                    GhostLock addition
├── HostStorage / ConfigurationCatalog  GhostLock addition
├── ArtifactManager                 GhostLock addition
├── MiddlewareRunner                GhostLock addition
└── ConsumerRunCoordinator / RunTransport  GhostLock addition
```

不增加通用Contribution facet、全局Object Store、全局catalog transaction、每对象capability权限或热更新框架。

## 2. 候选裁决

| 候选 | 结果 | 理由 |
|---|---|---|
| 继续决策05自创运行时 | 拒绝 | 需要自行证明facet映射、generation、grant、lease、serializer/native resolver，超过真实需求。 |
| 只保留当前Diagnose v1逐步扩展 | 拒绝 | 仍无法支持正式第三方插件、Provider/UI/多target。 |
| IntelliJ-style模型 + 少量GhostLock扩展 | 选择 | 大多数语义有成熟文档/实现可参考，自创面最小。 |
| 每插件独立APK/OS沙箱 | 延后 | 当前可信插件前提不需要承担安装/Binder/Desktop差异。 |

## 3. Plugin、Content Module与依赖

### 3.1 Plugin

Plugin是安装、版本、启停、更新与资源归属单位；内置和外部插件进入同一个PluginManager。Descriptor包含id、整数versionCode/展示versionName、Host API范围、target variant、main module与content modules。Host API范围和plugin dependency versionCode范围是两种独立合同。

`.glplugin.zip`是明确可修改的ZIP安装事务包，不等于运行时Plugin identity。默认一个包携带一个逻辑Plugin；组包可以携带多个独立Plugin并一次验证、解析依赖和原子安装，安装后仍按各自id/version启停、更新和卸载。组包关系不创建父子生命周期，也不使通用Tool隶属某Backend。

### 3.2 Content Module

Content Module直接参考IntelliJ modular plugin：它是同一逻辑插件内部具有完整descriptor fragment、依赖、ClassLoader和装载条件的模块，不是可独立安装的子插件。每个fragment自己拥有code、points/extensions、services/state、native/resources/i18n；未加载module的任何声明都不会注册或解析。普通插件只写main；共享contract、Consumer UI、平台/ABI实现或可选integration需要时才增加content module。

```text
backend43499 plugin
├── main / contract             required; configuration type + repository point
├── attack-consumer             required; Compose + root attack operation
├── extractor-integration       optional; Middleware, depends on extractor plugin
└── native-android-arm64        target module; Kotlin/JNA/C++ product
```

首版只支持`required|optional`和target条件，删除尚无consumer的on-demand。main固定required；required module闭包失败则插件不可用；optional module只有在target与全部plugin/module dependencies满足时整片加载，否则整片跳过。可选依赖必须放进optional module，不能让main contribution引用缺失API。plugin依赖以inclusive整数versionCode范围解析。依赖安装不静默发生；enable/disable/uninstall/update展示reverse dependents。当前运行周期不热增删module。

### 3.3 ClassLoader

平台ClassLoader提供Java/Kotlin/Compose/GhostLock SDK。Plugin主ClassLoader看见平台与required dependencies；content module可有自己的child loader，按声明依赖看见API。Android adapter在安装阶段先把DEX/JAR code roots封存为只读、再用`DexClassLoader`加载；Desktop adapter使用隔离的JVM class loader。文件一经装载不覆盖，更新安装到新版本目录。实现通过ExtensionArea/ServiceContainer取得；不鼓励反射私有实现，但不把可信插件间调用包装成安全capability系统。

## 4. Extension Point与Extension

直接采用IntelliJ模型：Host或插件声明Extension Point，其他插件在descriptor中注册Extension。Point owner解释业务意义，Host只负责解析、排序、懒实例化、缓存、错误隔离和卸载/reload边界。

Host只声明少量point。下列名称表达当前角色语义；exact design可以机械调整命名，但不得恢复重叠的旧角色分类：

```text
ghostlock.tool
ghostlock.middleware
ghostlock.consumer
ghostlock.configurationType
ghostlock.configurationRepository
ghostlock.operationSurface
```

43499 contract声明自己的point：

```text
com.ghostlock.backend43499.physicalConfigurationProvider
```

Provider插件required-depends on 43499 contract，并向该point贡献Middleware实现或data bean，因此不会出现在98260。43499 attack Consumer查询该point、决定选择和Compose嵌入位置；Host不知道字段或父子页面关系。

Extension declaration可以像IntelliJ bean extension一样包含标准属性。Consumer声明UI factory、接受的configuration types和公开operation；攻击Consumer另声明root attack operation与支持的execution domains。Middleware声明输入、输出configuration type、可选嵌入UI及调用的Tool operations。Tool声明公开surface；Extractor Tool另发布内容/算法目录。Configuration type owner声明单一repository contribution。它们是point-specific bean schema，不上升为所有extension通用facet框架。

## 5. Services、公开operation与插件间调用

ServiceContainer直接参考IntelliJ application/project service，提供Host、plugin、UI-session、preparation-session、run-session scope。Descriptor声明interface/implementation/lifecycle；按scope懒实例化、逆序关闭。

插件依赖调用优先使用typed service或extension interface。需要被其他插件或Custom发现和动态调用的正式功能统一贡献到`ghostlock.operationSurface`；不再存在`scriptVisible`、`ScriptBindableService`或另一套脚本专用API。每个攻击Consumer必须至少声明一个surface，并把核心攻击入口以及作者承诺公开的NativeBinding/JNA入口放在其公开typed interface上；Tool把承诺公开的功能放入surface，Extractor Tool还公开内容/算法目录并把每个算法指向正式operation。私有helper不因注解扫描意外公开。

插件源码用`@GhostLockOperationSurface(localId)`和`@GhostLockOperation(localId, domains)`标注公开interface/method；full surface id由声明plugin id加local id派生。`:plugin:operation-ksp`在编译期生成operation descriptor、动态dispatcher及普通extension声明，插件构建约定把生成fragment合入最终descriptor；运行时只读取这些显式产物，不做classpath扫描或反射猜测。首版公开方法统一为一个serializable request和`OperationOutcome<Result>`，普通Kotlin调用者直接调用同一typed interface，Lua/JS通过generated dispatcher投影；两条入口最终调用同一个RUN_SESSION service实现，不复制业务逻辑。

`NativeMemory`、指定地址写及插件选择公开的JNA mapping方法都是普通operation：Custom可以一步调用；64-bit地址使用精确unsigned integer投影，不经过JavaScript Number。实际JNA对象、pointer、load/call/close仍由提供者插件拥有，Host只注册、查找和路由operation，不代替插件执行native。安装插件即信任这些公开operation，不增加per-call grant/capability permission；Host也不自动重试默认非幂等的native操作。

## 6. Compose UI与i18n

Host提供KMP Compose UI SDK：page shell、主题、locale、navigation、plugin state/config/artifact/service context。插件实现响应式Compose内容；插件可以声明Android、Desktop或both，不要求每个插件自行组织KMP Host模块，也不强制拆UI facet。

Consumer拥有完整任务UI。攻击Consumer查询自己contract声明的Middleware/Provider extensions并嵌入其Compose内容；Host只提供Composition环境、navigation、配置catalog controller、日志视图等可复用组件，不建立字段DSL、fallback form或Provider顶层路由。Tool本体没有UI；需要直接面向用户的通用调用和导出时，同一分发组增加Middleware/Consumer贡献，例如Extractor Tool配套导入请求UI和导出Consumer。Custom是消费Lua/JS/WebUI输入并调用公开Operation的Consumer，而不是第四种顶层UI类型。

Host、builtin和外部插件使用同一KMP message registry。首版直接参考IntelliJ ResourceBundle：每个namespace指向安装目录内的UTF-8 `.properties` bundles，Host core也以保留namespace注册同格式bundle；locale变化由同一observable registry发布给Compose。Android XML resource id不是插件公共合同，插件不另带一套i18n API。

## 7. Persistent State、Configuration与Artifact

### 7.1 Persistent State

普通CPU、尝试次数、route等设置采用IntelliJ `PersistentStateComponent<T>`职责：插件拥有state class/default/validation/UI，Host负责namespace、序列化、原子保存、恢复和observable state。首版固定使用`kotlinx.serialization` JSON；state class只需`@Serializable`，Host从声明插件的同一ClassLoader取得编译器生成的serializer，不要求插件手写codec，也不为每个setting建立immutable revision generation。JSON保留为namespaced可检查文件，原子替换并隔离单文件损坏。

运行前Consumer UI session从自己的typed state、Middleware selection及configuration/artifact refs构造公开typed run input；Host按Consumer合同编码并冻结跨loader值，只负责传输，不解释字段或从state代替Consumer组装。跨进程不传UI object。

### 7.2 Configuration Repository与Host Catalog

可导入、提取、共享、导出或独立更新的profile/config进入一个Host catalog，但Host不实现其业务CRUD。定义`configurationType`的插件同时贡献一个repository/persistence实现，集中注入该类型的create/read/update/delete、bytes↔Document、校验、原生导入/导出、编辑/fork与metadata投影逻辑。Document只需继承公共marker或使用公开annotation；首个未发布版本不为兼容旧schema增加version adapter。Host向repository提供受控文件目录、metadata database/catalog transaction、staging/fsync/atomic rename、digest、picker和只读安装资源句柄，并负责事务终结；Host不解释字段、格式或编辑语义。

配置文件bytes是内容authority，内存Document只是一次解码快照。导入默认保留插件确认接受的原始bytes，包括注释、顺序和用户可读格式；提取或结构化编辑若产生Document，由同一repository序列化成文件后再提交。普通原生格式导出是repository经Host picker执行的配置动作；额外格式可以由同插件组的Consumer提供，但不得迫使普通用户在“攻击”和“保存配置”之间选择平级任务。

package附带配置、用户导入、Middleware输出和编辑结果进入同一查询视图，但不强制同一物理位置：package-backed record的bytes留在插件只读安装目录；Host-owned record保存为用户可管理文件。编辑package record先fork为Host-owned revision。卸载data-only插件只使其package records unavailable，不删除Host-owned导入、提取或fork结果。损坏隔离到record；攻击中的未知结束只进入attempt history，不改变配置有效性。

Consumer专属configuration type、Document marker/class、repository point及Provider point由其逻辑插件的contract module声明。外部Middleware、data-only插件和额外格式Consumer required-depend on该contract；攻击Consumer不反向依赖具体Provider实现，避免ClassLoader环。

Extractor Tool必须贡献可读取的`ExtractionCatalog`：列出稳定content id、输入/输出类型、可用algorithm id及完整`surfaceId + operationId`。PluginSet构造前验证operation属于Extractor绑定surface且类型匹配。Middleware和Custom都调用同一operation；目录是描述，不保存第二份算法。面向用户的导入请求、参数和结果保存由Tool之外的Middleware/Consumer负责。

Data-only插件可以只有descriptor、resources和bean extensions，无DEX/DSO。它向Consumer-owned configuration point注册resource；Host用configuration type owner的repository投影只读package record，编辑时fork为Host-owned文件。data-only插件不重复实现repository，也不把安装目录变成第二套用户配置存储。

### 7.3 ArtifactManager

KO、固件、原始输入、脚本、WebUI bundle、编译输出等大字节由ArtifactManager保存为namespaced文件；metadata/index与payload分离。Picker import/export由Host平台adapter处理，插件不直接依赖Android filesystem URI。

## 8. 安装、启停、更新与恢复

```text
.glplugin.zip
  -> staging extract
  -> descriptor/path/hash/API/target/ABI validation
  -> atomic rename to plugins/<id>/<version>-<target>/
  -> refresh installed plugin list
```

文件系统展开目录是installed payload权威；源ZIP是用户文件或有界download cache，不是运行前提。插件列表可通过扫描目录重建；每plugin selection文件记录当前选定版本/来源/last-known-good。`disabled-plugins.txt`每行只记录禁用id，和IDEA一样是独立恢复状态，不要求所有事实进入单一catalog transaction。

内置插件不走Host私有注册捷径。APK/App bundle携带普通`.glplugin.zip`；首次启动或内置版本升级时，PluginManager把它复制到staging并执行同一验证、展开、原子安装和版本选择。源ZIP只是可重新播种的应用资源，不是runtime读取位置。

安装/更新新版本不覆盖活动目录。当前PluginSet在App/Host启动或明确reload时解析并固定，并持有其成员安装目录直到PluginSet关闭；独立RunHost持有自己的精确版本目录直到run关闭。更新、启停、依赖改变在下一PluginSet生效，卸载仅先取消选择并把仍被持有的目录标记为延迟清理；不建立全系统generation lease。Safe mode在加载外部插件前读取disabled/crash marker，启动minimal Host/plugin manager。

Selection按plugin id分别原子写：安装目录已提交但selection失败时旧selection不变，新目录只是installed-unselected；builtin缺selection由minimal Host按bundled compatible版本补选，external不自动猜版本。单个selection损坏只隔离该plugin；disabled文件整体不可读时本次启动不加载external plugins并要求显式修复。新set到达Host ready后才更新last-known-good，失败时safe mode只提供显式rollback。

Builtin与外部插件的运行路径相同，区别仅是seed位置、默认enabled、removable和更新来源。

## 9. Native约定

插件源码包含C/C++；DSO/KO/DEX/ZIP只在build目录产生。产物约定：

```text
native/<platform>/<abi>/libname.so
```

Host在安装时验证路径、hash、目标ABI及必要的ELF基本信息，并向插件提供自己的安装/native目录：

```kotlin
context.pluginPaths.nativeLibrary("backend43499")
```

插件Kotlin/JNA自行声明mapping、load/call/close。Host不绑定symbol、不持有pointer。首版不设计DT_NEEDED allowlist、native lease或跨插件native permission；真实冲突证明需要时再增强。

## 10. Tool、Middleware、Consumer与运行控制

Tool只公开有限Operation、输入输出类型及必要目录。Extractor Tool公开内容/算法表；编译器或工具链Tool公开任意源文件/构建参数合同。Tool不拥有顶层或嵌入式UI。需要用户直接调用时，同一插件组增加Middleware接收文件/参数，再由Consumer提供完整任务页或导出结果。

Middleware把文件、设备信息、其他Document或用户选择转换为Consumer接受的configuration Document，可以调用一个或多个Tool。Consumer查询与自己contract严格匹配的Middleware并嵌入其UI；Host只搬运context和提供catalog/storage/navigation组件。Middleware产生完整静态有效结果时，经configuration repository保存为Host-owned文件并返回ref供当前Consumer选择；partial只能作为明确draft，完全失败不创建正常配置。

配置选择的最低行为不再留作开放项：`PINNED`只解析固定exact ref，缺失或unavailable即阻断；`AUTO`先查询同一精确target fingerprint下verified/preferred且兼容的record，无匹配才让Consumer调用Middleware/Tool。完整有效结果保存、选择并继续；完整但带warning的结果先由Consumer确认；可恢复partial只保存为attack-ineligible draft；完全失败不创建正常record。候选排序和平局规则留给repository exact design。

Consumer消费Document完成一个用户任务。攻击Consumer拥有完整Compose页、配置选择、嵌套Middleware、进度、可嵌日志视图和交互控制；其root attack Operation是Custom可调用的公开核心入口，但不是产品成功本身。插件Kotlin service拥有攻击编排、Flow（若该插件选择使用）和native；到达root execution point后必须执行Host冻结/发布的Payload，随后按公共合同执行Finish。只有保留下来的产品事实和cleanup共同决定最终结果。

Host冻结Consumer request、configuration/artifact文件snapshot、Payload/Finish和当前PluginSet解析的精确plugin/module dependency closure、file digests和loader order。执行身份仍只有平台中立`HOST`与Android专用`SHIZUKU_SHELL`。`RunTransport`保留为轻量运行控制面：传递取消/终止、typed decision request/response、必要的phase/progress和唯一terminal；不传配置大对象、日志或第二套结果authority。高重试攻击可以请求用户选择继续或清理停止，Consumer Compose从Host controller观察pending decision并负责弹窗；UI不可用或响应终结必须使用冻结的保守默认动作，不无限等待。精确事件集合、超时和Android wire留给H6重设计。

Custom是消费Lua/JS/WebUI输入的Consumer。它从当前RunHost的OperationRegistry枚举正式operation surface并通过generated dispatcher调用；不获得另一套后门API。默认`AllCompatible`冻结当前PluginSet在所选domain的全部surface，`Explicit`只用于减小物化闭包而不是permission。Custom可直接调用攻击Consumer公开操作、Extractor内容/算法以及插件公开的NativeBinding/JNA方法。Host不替插件执行native，也不向脚本开放未声明方法的任意JVM反射；过程死亡或未确认取消保留UNKNOWN effect。

Host在允许进入危险攻击点前原子持久化`RunAttempt STARTED`。只有合法terminal连同必要产品事实与cleanup持久存在时，repository才可为同一精确target fingerprint更新last-known-success/preferred；该标记不是永久验证。设备或进程突然消失后遗留marker只能投影为`ABRUPT_END_UNKNOWN`，pstore/ramoops/boot reason仅作为独立证据附加。任何攻击中/攻击后失联都不得删除、降级或判坏configuration；只有进入危险点前的确定decode/validation/target/digest拒绝可以改变其可用性。

## 11. 多target与包体

参照IDEA target platform，code-bearing插件按Android ABI或Desktop OS/arch发布thin variant；同plugin id/version可有多个target artifact，安装只选择当前目标。Universal data-only插件不分ABI。Multidex/JAR roots由descriptor有序列出；不设置此前拒绝的固定ZIP/entry/manifest/解压大小合同上限，CRC只作ZIP容器检查，普通文件仍有manifest hash。

## 12. 迁移顺序

<a id="cross-plan-supersession-audit"></a>

### 12.1 过去计划的处置

| 既有计划/实现 | 当前处置 | 保留 | 被取代或必须重做 |
| --- | --- | --- | --- |
| 决策06 Plugin/Module/Dependency/Extension/Service | 保留 | IntelliJ式组织、可信安装、固定PluginSet、ClassLoader、scoped service、safe mode | “一个ZIP只能是一个Plugin”扩展为安装事务组包；不增加真正子插件生命周期。 |
| SDK H1/H2/H2.5 | 保留 | manifest/module identity、依赖解析、ExtensionArea、ServiceContainer、公开Operation/KSP、native owner | core point bean从Backend/Preparation/Extractor/Custom迁移为Tool/Middleware/Consumer/repository；旧名不再指导新consumer。 |
| Host H3 | 部分保留 | KMP Compose宿主、UI_SESSION owner、PluginContext、i18n基础 | 顶层Backend/Custom UI枚举改为Consumer；Tool UI删除；Middleware UI由Consumer嵌入。 |
| Host H4 Configuration/Artifact/Preparation | 目标被实质取代，源码作为迁移基线 | Host物理文件、catalog、package projection、artifact大字节、staging/原子提交和lease可复用 | Host generated serializer、canonical JSON内容authority、Host通用CRUD、Preparation直接发布typed value和Importer/Exporter分离合同必须由plugin-injected repository/file authority替换。 |
| Host H5 PluginRunRuntime | 部分保留 | exact closure、materializer、PluginPaths、RunResources、OperationRegistry、RUN_SESSION和逆序cleanup | JSON ConfigurationSnapshot、Backend primary outcome即总结果、无RunTransport、Payload/Finish不进入v2 run和逐Operation fact作为产品模型被取代。 |
| 原H6 exact design | 撤回，回到Design | App UID/Shizuku两个现有carrier、PFD私有workspace、bind/close/destroy/death物理生命周期、Diagnose走普通builtin插件路径 | callback/fact/snapshot前缀协议、日志callback、primary Operation terminal、Payload/Finish排除、固定Host结果页和“拒绝RunTransport”全部失效。 |
| runtime-foundations旧BackendDefinition/Flow | 部分历史、部分仍有效 | Host Payload/Finish authority、root script协议、产品成功与突然死亡保守语义 | static BackendDefinition/catalog与Host公共Flow不恢复；Flow只可作为插件内部编排实现。 |
| datastore-runtime / typed DataStore | 部分保留 | 应用设置、普通插件settings、Payload与Finish的小型typed state及UI进程单writer | profile/configuration Document不进入DataStore；其分发、导入、提取、编辑和选择转由configuration repository + file/catalog。 |
| plugin-followups `gl-9lz` | 需求保留，旧exact design取代 | profile可独立分发、只匹配所属Consumer、data-only包与用户数据统一查询 | Host typed Document/`ConfigurationManager`与旧Provider角色改为Consumer-owned Middleware point、repository和file authority。 |
| BXP3-B1 builtin Diagnose | 当前production基线，未来接入取代 | `.glplugin.zip`、插件Kotlin/JNA/native owner、现有carrier与builtin seed经验 | format-1 BackendDefinition/Flow、旧wire/log callback和Diagnose专用装配不进入新H6；迁移为普通builtin Consumer。 |
| runhost-foundations / diagnose-handoff | 物理基线保留，业务wire取代 | App UID/Shizuku生命周期、PFD、process-death UNKNOWN、native/handoff资源终结 | static backend/profile/RunReport、同APK Flow/JNA owner、专用callback由frozen Consumer/Payload/Finish/RunTransport替换。 |
| diagnose-stress候选 | 场景需求保留，方案重开 | producer churn、动态FD、drain、>10 MiB、stop/cleanup压力判据 | `DiagnoseFlow/BackendDefinition`、自研LogHub扩建和旧wire必须按Consumer与成熟logging adapter重设计。 |
| logging-runtime自研LogHub目标 | 后继迁移取代，当前源码暂留 | 当前已实现日志能力和真实caller作为迁移需求/回归基线 | 不再把LogHub扩成通用logging framework；需先评估成熟库，再只写plugin/run context、cross-process/native/shell/Compose/Logcat adapters。 |
| data-only package设计 | 保留并修正 | package bytes留只读安装目录、统一catalog投影、卸载后unavailable、编辑fork | 解析/CRUD不由Host serializer负责，统一调用configuration type owner的repository。 |
| Custom公开Operation设计 | 保留 | 无脚本后门、所有可调用能力走正式Operation、可深入NativeBinding/JNA公开方法 | Custom从独立插件种类改为Consumer角色；它仍不能反射未公开实现。 |

### 12.2 新迁移顺序

1. 2026-11-28跨批修订完成作者自检、critic关闭和用户认可；决策06原版批准不能代替本次批准。
2. 用IntelliJ-style descriptor/model替换尚无production Host consumer的旧v2 schema/API/testkit/convention；不做决策04/05 adapter。
3. PluginInstaller、filesystem scan、disabled state、DependencyResolver、PluginSet。
4. ExtensionArea、ServiceContainer、PersistentStateStore fixtures。
5. Compose PluginUiHost与最小KMP shell。
6. 已实现的Configuration/Preparation H4与Run H5作为迁移基线冻结；先完成§12所列合同差异设计，不继续扩张旧API。
7. 用plugin-injected configuration repository、Tool/Middleware/Consumer points和Consumer UI contract原子替换未发布旧合同，并迁移H4/H5 caller。
8. H6重新设计`RunTransport`控制面、Payload/Finish产品终态、RunAttempt和Android carrier；获批后才迁移Diagnose并同批删除`diagnostic-v1`。
9. 选择成熟logging library并设计最薄adapter迁移；库兼容性研究与当前日志功能对照必须先完成。
10. 43499 Consumer/Provider Middleware/Extractor Tool纵向完成后，再做43284、98260和Custom Consumer。

每个`plugin/packages/<name>/`有独立Gradle build script、unit/conformance/integration tests和`.glplugin.zip`产物。Host/App不持有公共backend native实现。

## 13. Fitness functions

- descriptor、content module、required/optional dependency、target variant、cycle、reverse dependent、builtin/external同路和安装事务组包；
- Extension Point/Extension、scoped Service、Persistent State、固定PluginSet与活动session/run持有旧精确closure；
- Tool无UI；Consumer完整Compose页嵌入严格匹配Middleware；Android/Desktop共享UI/i18n合同；
- configuration repository独占CRUD、bytes与Document转换、校验、导入导出和编辑语义；Host只提供受控文件/catalog事务且不存在第二个typed JSON authority；
- package-backed、import、Middleware输出和fork进入统一查询视图；卸载、损坏、selection missing和活动snapshot遵守各自物理owner；
- AUTO/PINNED、warning确认、partial draft、total failure与last-known-success只按§7.2和§10的最低语义执行，未知中断不得反推配置有效性；
- Operation/KSP typed与dynamic调用同一实现，Custom只能调用正式surface且可到达插件公开的NativeBinding/JNA operation；
- Extractor内容/算法目录与operation descriptor一致，Middleware与Custom不复制算法；
- frozen run包含Consumer request、配置/Artifact文件、Payload/Finish和精确closure；插件Kotlin/JNA独占native binding；
- RunTransport只传控制、decision、必要phase/progress和唯一terminal，不复制文件或日志；UI失联不无限等待；
- RunAttempt在危险entry前持久化STARTED，合法terminal、process death、panic/reboot和cleanup failure均保持保守事实；
- H3–H5迁移资产通过caller replacement复用；旧Backend/Preparation typed JSON、primary outcome产品终态、日志callback和无Transport合同不得重新成为production authority；
- Android Binder/PFD、App UID/Shizuku、AVD与真机仍属后继H6门；本次文档验证不得冒充实现或设备证据。
