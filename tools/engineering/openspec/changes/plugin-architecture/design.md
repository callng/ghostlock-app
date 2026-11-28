# P-BACKEND-X-002/决策06：IntelliJ-style Plugin / Module / Extension / Service 架构

<a id="record-plugin-sdk-v2"></a>
<a id="record-gl-sfg"></a>
<a id="p-backend-x-002-decision-06"></a>
<a id="retained-i18n-goal"></a>

## 0. 状态与取代关系

本文以**CDA EVOLUTION**重做插件架构。决策06于2026-11-26获用户明确认可（原话：`认可 P-BACKEND-X-002/决策06`），取代未获用户批准的决策05；决策05对旧四角色、设置Document双写和单Object Store的批评仍有效，但其logical contribution facets、exact catalog generation、execution grant、capability lease和严格native resolver不再采用。决策03–05、已完成旧v2 source/test/convention与Compose proof仅作沿革和迁移输入。

用户批准只开放§12.2的串行source replacement，不代表production实现、AVD或真机证据；每一实施批仍须通过其适用门后才能进入下一项。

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
├── ConfigurationManager            GhostLock addition
├── ArtifactManager                 GhostLock addition
├── PreparationRunner               GhostLock addition
└── BackendRunHostAdapter           GhostLock addition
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

Plugin是安装、版本、启停、更新与资源归属单位。一个`.glplugin.zip`安装成一个展开目录；内置和外部插件进入同一个PluginManager。Descriptor包含id、整数versionCode/展示versionName、Host API范围、target variant、main module与content modules。Host API范围和plugin dependency versionCode范围是两种独立合同。

### 3.2 Content Module

Content Module直接参考IntelliJ modular plugin：它是插件内部具有完整descriptor fragment、独立依赖、ClassLoader和装载条件的模块。每个fragment自己拥有code、points/extensions、services/state、native/resources/i18n；未加载module的任何声明都不会注册或解析。普通插件只写main；只有共享contract、平台专属实现或可选integration需要时才增加content module。

```text
backend43499 plugin
├── main                         required
├── extractor-integration       optional; depends on extractor plugin
└── desktop-integration         optional; desktop target
```

首版只支持`required|optional`和target条件，删除尚无consumer的on-demand。main固定required；required module闭包失败则插件不可用；optional module只有在target与全部plugin/module dependencies满足时整片加载，否则整片跳过。可选依赖必须放进optional module，不能让main contribution引用缺失API。plugin依赖以inclusive整数versionCode范围解析。依赖安装不静默发生；enable/disable/uninstall/update展示reverse dependents。当前运行周期不热增删module。

### 3.3 ClassLoader

平台ClassLoader提供Java/Kotlin/Compose/GhostLock SDK。Plugin主ClassLoader看见平台与required dependencies；content module可有自己的child loader，按声明依赖看见API。Android adapter在安装阶段先把DEX/JAR code roots封存为只读、再用`DexClassLoader`加载；Desktop adapter使用隔离的JVM class loader。文件一经装载不覆盖，更新安装到新版本目录。实现通过ExtensionArea/ServiceContainer取得；不鼓励反射私有实现，但不把可信插件间调用包装成安全capability系统。

## 4. Extension Point与Extension

直接采用IntelliJ模型：Host或插件声明Extension Point，其他插件在descriptor中注册Extension。Point owner解释业务意义，Host只负责解析、排序、懒实例化、缓存、错误隔离和卸载/reload边界。

Host只声明少量point：

```text
ghostlock.backend
ghostlock.preparationTool
ghostlock.extractor
ghostlock.customExecutor
ghostlock.configurationType
ghostlock.configurationImporter
ghostlock.configurationExporter
ghostlock.operationSurface
```

43499 contract声明自己的point：

```text
com.ghostlock.backend43499.physicalConfigurationProvider
```

Provider插件required-depends on 43499，并向该point贡献实现或data bean，因此不会出现在98260。43499 backend代码查询该point、决定选择和Compose嵌入位置；Host不知道字段或父子页面关系。

Extension declaration可以像IntelliJ bean extension一样包含标准属性。GhostLock的Backend extension增加`uiFactoryClass`、公开surface列表和`primaryRunOperation`；Provider可增加`uiFactoryClass`/`preparationEntryClass`。这些是具体Host point的bean schema，不上升为所有extension通用facet框架。Backend不再另带一条插件自定义runtime entry。

## 5. Services、公开operation与插件间调用

ServiceContainer直接参考IntelliJ application/project service，提供Host、plugin、UI-session、preparation-session、run-session scope。Descriptor声明interface/implementation/lifecycle；按scope懒实例化、逆序关闭。

插件依赖调用优先使用typed service或extension interface。需要被其他插件或Custom发现和动态调用的正式功能统一贡献到`ghostlock.operationSurface`；不再存在`scriptVisible`、`ScriptBindableService`或另一套脚本专用API。每个Backend必须至少声明一个surface，并把攻击、准备以及作者承诺公开的NativeBinding/JNA入口放在其公开typed interface上；Extractor同样公开内容/算法目录，并把每个算法指向正式operation。私有helper不因注解扫描意外公开。

插件源码用`@GhostLockOperationSurface(localId)`和`@GhostLockOperation(localId, domains)`标注公开interface/method；full surface id由声明plugin id加local id派生。`:plugin:operation-ksp`在编译期生成operation descriptor、动态dispatcher及普通extension声明，插件构建约定把生成fragment合入最终descriptor；运行时只读取这些显式产物，不做classpath扫描或反射猜测。首版公开方法统一为一个serializable request和`OperationOutcome<Result>`，普通Kotlin调用者直接调用同一typed interface，Lua/JS通过generated dispatcher投影；两条入口最终调用同一个RUN_SESSION service实现，不复制业务逻辑。

`NativeMemory`、指定地址写及插件选择公开的JNA mapping方法都是普通operation：Custom可以一步调用；64-bit地址使用精确unsigned integer投影，不经过JavaScript Number。实际JNA对象、pointer、load/call/close仍由提供者插件拥有，Host只注册、查找和路由operation，不代替插件执行native。安装插件即信任这些公开operation，不增加per-call grant/capability permission；Host也不自动重试默认非幂等的native操作。

## 6. Compose UI与i18n

Host提供KMP Compose UI SDK：page shell、主题、locale、navigation、plugin state/config/artifact/service context。插件实现响应式Compose内容；插件可以声明Android、Desktop或both，不要求每个插件自行组织KMP Host模块，也不强制拆UI facet。

Backend extension拥有Backend UI；Backend-owned provider extension拥有Provider UI，由Backend查询并嵌入。Custom core point拥有自己的UI factory；PreparationTool没有Host顶层页面，只由Backend/Provider UI调用。Host不建立字段DSL或fallback form。

Host、builtin和外部插件使用同一KMP message registry。首版直接参考IntelliJ ResourceBundle：每个namespace指向安装目录内的UTF-8 `.properties` bundles，Host core也以保留namespace注册同格式bundle；locale变化由同一observable registry发布给Compose。Android XML resource id不是插件公共合同，插件不另带一套i18n API。

## 7. Persistent State、Configuration与Artifact

### 7.1 Persistent State

普通CPU、尝试次数、route等设置采用IntelliJ `PersistentStateComponent<T>`职责：插件拥有state class/default/validation/UI，Host负责namespace、序列化、原子保存、恢复和observable state。首版固定使用`kotlinx.serialization` JSON；state class只需`@Serializable`，Host从声明插件的同一ClassLoader取得编译器生成的serializer，不要求插件手写codec，也不为每个setting建立immutable revision generation。JSON保留为namespaced可检查文件，原子替换并隔离单文件损坏。

运行前Backend UI session从自己的typed state、provider selection及configuration/artifact refs构造公开typed run input；Host按Backend bean声明的`@Serializable` input class编码并冻结，只负责传输，不解释字段或从state代替Backend组装。跨进程不传UI object。

### 7.2 ConfigurationManager

可导入、提取、共享、导出或独立更新的profile/config由ConfigurationManager管理。插件通过`configurationType` extension注册`@Serializable`类型、validator和UI metadata；Host同样取得编译器生成的serializer。格式插件以该type或backend-owned point的普通extensions贡献Importer/Exporter；Extractor/PreparationTool直接返回同一typed value。package附带配置、用户导入和extractor输出最终都由ConfigurationManager保存并进入同一查询视图，原始导入文件可按需要另存Artifact。数据文件放namespaced目录，轻量metadata/index可在数据库；损坏只影响对应record并显式报告。这里不再为磁盘保存单独创造Storage插件，因为它是Host基础设施；新增格式或提取方式仍是可安装extension。

Backend专属configuration type及其value class由Backend的contract/API module声明；Provider、Importer、Exporter和Extractor required-depend on该contract并产出同一类型，避免Backend反向依赖某个Provider实现或形成ClassLoader环。

Extractor除实现正常Preparation入口外，还必须贡献可读取的`ExtractionCatalog`：列出稳定content id、输出configuration type、可用algorithm id及完整`surfaceId + operationId`。PluginSet构造前验证operation属于Extractor绑定surface，且结果类型完全等于configuration type的value class。正常准备流程调用该operation并把成功typed value交给ConfigurationManager；Custom用目录内完整identity调用同一operation取得相同结果。目录是描述，不保存第二份算法；更新算法实现只更新其operation service。

Data-only插件可以只有descriptor、resources和bean extensions，无DEX/DSO。它向backend-owned configuration point注册resource；首次被ConfigurationManager索引时，以同一configuration type形成只读package-origin record；编辑会保存user-origin副本，不把安装目录变成第二套用户配置存储。解析语义由backend contract或configuration type提供。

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

## 10. Backend、Preparation与Custom增量

Backend extension的UI session管理配置并产出typed run input；Host以bean的`primaryRunOperation`作为唯一完整攻击入口。Host冻结backend id、operation request、configuration/artifact snapshots以及当前PluginSet已经解析的精确plugin/module dependency closure、file digests和loader order。插件可选执行身份只有平台中立`HOST`与Android专用`SHIZUKU_SHELL`：Android production分别映射到现有App UID/Shizuku `IRunHost`，Desktop只请求`HOST`并由平台Host私下选择本地或child JVM承载。这只是一个BackendRun snapshot，不是全插件系统cutoff框架。RunHost通过同一OperationRegistry/dispatcher调用primary operation；Backend Kotlin service拥有攻击Flow/编排和native。H5只建立进程内runtime，不新增通用transport；H6才由Android平台适配器复用现有process/IPC生命周期并汇总terminal facts。

PreparationTool提供有限阻塞`execute(request): result`，在app-user worker运行；无caller polling。Configuration/Artifact output成功后原子发布，失败/进程死亡不发布selection。

Custom是`ghostlock.customExecutor`上最多一个active extension。Lua/JS/WebUI是Artifact输入。Custom从当前RunHost的OperationRegistry枚举正式operation surface并通过generated dispatcher调用；它不获得另一套后门API。默认`AllCompatible`冻结当前PluginSet在所选domain的全部surface以支持调用任意已加载插件，`Explicit`只用于减小物化闭包而不是permission。Custom可直接调用Backend公开攻击操作、Extractor内容/算法以及Backend公开的NativeBinding/JNA方法。Host不替插件执行native，也不向脚本开放未声明方法的任意JVM反射；过程死亡或未确认取消保留UNKNOWN effect。

## 11. 多target与包体

参照IDEA target platform，code-bearing插件按Android ABI或Desktop OS/arch发布thin variant；同plugin id/version可有多个target artifact，安装只选择当前目标。Universal data-only插件不分ABI。Multidex/JAR roots由descriptor有序列出；不设置此前拒绝的固定ZIP/entry/manifest/解压大小合同上限，CRC只作ZIP容器检查，普通文件仍有manifest hash。

## 12. 迁移顺序

1. 决策06设计、critic、用户认可。
2. 用IntelliJ-style descriptor/model替换尚无production Host consumer的旧v2 schema/API/testkit/convention；不做决策04/05 adapter。
3. PluginInstaller、filesystem scan、disabled state、DependencyResolver、PluginSet。
4. ExtensionArea、ServiceContainer、PersistentStateStore fixtures。
5. Compose PluginUiHost与最小KMP shell。
6. ConfigurationManager、ArtifactManager、PreparationRunner。
7. BackendRunHostAdapter fixture。
8. Diagnose迁移后同批删除`diagnostic-v1`。
9. 43499/provider/extractor公开operation，再做43284、98260和Custom。

每个`plugin/packages/<name>/`有独立Gradle build script、unit/conformance/integration tests和`.glplugin.zip`产物。Host/App不持有公共backend native实现。

## 13. Fitness functions

- descriptor/schema、依赖required/optional整片装载、versionCode边界、cycle、target、reverse dependent；
- extension point owner/contract、extension ordering/lazy creation/error isolation；
- service scope/lazy singleton/close；
- Backend强制operation surface、Extractor内容/算法目录、annotation/KSP生成一致性、typed与dynamic调用同实现；
- state save/restore/corruption isolation；
- staging install/atomic rename/directory scan/restart activation/safe mode；
- Compose UI/provider嵌入/i18n/响应式布局；
- Configuration/Artifact import/prepare/export及worker death；
- plugin path/native ABI/basic ELF/JNA smoke；
- BackendRun snapshot、process death、unknown effect/cleanup；攻击成功仍需真机。

## 14. 延后项

签名/信誉、细粒度permission、恶意插件sandbox、live hot swap、repository/TUF、macOS/Windows native、JS engine/WebUI库和真实backend schema随consumer另行设计，不阻断插件核心。
