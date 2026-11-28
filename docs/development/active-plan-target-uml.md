# 活跃计划最终目标全局 UML（**目标时间视点权威图**）

<a id="global-active-plan-target-view"></a>

> **时间视点**：当前有效活跃计划按依赖顺序完成后的合并目标。当前事实见[当前状态全局 UML](full-process-uml.md#global-current-view)。
>
> **状态边界（2026-11-28）**：本图投影[P-BACKEND-X-002/决策06](../../tools/engineering/openspec/changes/plugin-architecture/design.md#p-backend-x-002-decision-06)及已批准串行实施的合并最终目标。H1、H2、H2.5、H3、H4与H5进程内runtime已实现；H6 exact design已完成作者自检和非作者独立审查，尚待用户认可。`diagnostic-v1`仍是唯一production runtime；H5 JVM fixture及H6设计均不代表Android `IRunHost`/PFD、App UID/Shizuku进程、AVD或真机通过。

## 1. 最终目标

```mermaid
flowchart TB
  subgraph INSTALL[Plugin installation]
    ZIP[BUILTIN / USER .glplugin.zip]
    STAGE[staging + basic validation]
    DIR[plugins/id/version-target<br/>expanded installed directory]
    REG[per-plugin selection<br/>selected + last-known-good]
    DIS[disabled-plugins state]
    SET[fixed PluginSet on startup/reload]
    ZIP --> STAGE --> DIR
    DIR --> SET
    REG --> SET
    DIS --> SET
  end

  subgraph MODEL[IntelliJ-style plugin model]
    DESC[PluginDescriptor]
    MOD[complete Content Module fragments<br/>required / optional]
    DEP[Plugin/module dependencies]
    EP[Extension Points]
    EXT[Extensions]
    SVC[Scoped Services]
    STATE[Persistent State Components]
    DESC --> MOD --> DEP
    MOD --> EP
    MOD --> EXT --> EP
    MOD --> SVC
    MOD --> STATE
  end

  subgraph HOST[Host additions]
    UI[KMP Compose PluginUiHost]
    DATA[PluginDataRuntime<br/>one per fixed PluginSet]
    CFG[ConfigurationManager<br/>typed package + user records]
    ART[ArtifactManager<br/>file-backed objects]
    PREP[PreparationManager / Runner<br/>atomic batch commit]
    CAT[append-only commit catalog<br/>rebuildable in-memory indexes]
    RUN[BackendRunHostAdapter]
    SNAP[FrozenRunSnapshot<br/>typed input + exact closure + immutable payloads]
    MAT[LocalRunMaterializer<br/>HOST fixture]
    AIDL[existing IRunHost lifecycle<br/>v2 typed metadata + read-only PFDs<br/>HOST→App UID / SHIZUKU_SHELL→Shizuku]
    PMAT[one Android PFD materializer<br/>copy / hash / read-only / re-admit]
    SESSION[PluginRunSession<br/>RunResources + RUN_SESSION scope]
    CUSTOM[Custom Executor<br/>OperationRegistry]
    OPS[Public operation surfaces<br/>generated typed/dynamic dispatch]
  end

  subgraph PLUGIN[Trusted plugin]
    B[Backend extension]
    P[Backend-owned Provider point/extensions]
    T[Tool extension/service]
    C[Custom Executor extension]
    X[Extractor catalog + algorithms]
    N[Plugin Kotlin/JNA native]
    B --> P
    B --> N
    T --> N
    X --> OPS
    B --> OPS
    C --> OPS
    OPS --> N
    C --> SVC
  end

  SET --> DESC
  SET --> UI
  SET --> DATA
  DATA --> CFG
  DATA --> ART
  DATA --> PREP
  DATA --> CAT
  DATA --> UI
  SET --> RUN
  RUN --> SNAP --> MAT --> SESSION
  SNAP --> AIDL --> PMAT --> SESSION
  EP --> B
  EP --> P
  EP --> T
  EP --> C
  EP --> X
  EP --> OPS
  STATE --> UI
  SVC --> UI
  SVC --> PREP
  SVC --> SESSION
  SVC --> OPS
  CFG --> UI
  ART --> UI
  PREP --> CFG
  PREP --> ART
  SESSION --> OPS
  OPS --> B
  CUSTOM --> C
  CUSTOM --> OPS
```

目标不变量：

- Plugin/Content Module/Dependency/Extension Point/Extension/Service/Persistent State尽量沿用IntelliJ语义，不自创通用facet/capability/generation系统。
- 插件是用户主动安装的可信代码；安装即允许运行。Hash/兼容/ABI/safe mode是质量与恢复措施，不是permission前置。
- Provider通过Backend-owned extension point严格归属；Backend决定Provider UI位置。
- Host负责Compose平台壳，插件只做响应式UI并声明target。
- Host core、builtin和external plugin通过同一namespaced UTF-8 bundle registry取得i18n资源。
- Settings由PersistentStateStore托管；一个PluginSet-bound PluginDataRuntime把typed package resources、用户导入与Preparation输出投影到同一查询面，可交换配置和大文件分别进入ConfigurationManager/ArtifactManager。
- package payload留在只读插件目录，用户configuration JSON与大artifact分别进入immutable object目录；append-only commit catalog只保存metadata/selection并原子发布Preparation batch，不把KO/固件BLOB塞进数据库。
- Importer/Exporter是普通extensions，Extractor公开content/algorithm目录并以正式operation实现算法；正常Preparation直接把typed value交给ConfigurationManager，不额外建立Storage插件。
- 文件系统展开目录是installed payload权威；registry选择版本，disabled状态决定启用；启动/reload构造固定PluginSet。
- Android以安装器封存的只读code roots建立DexClassLoader；内置ZIP首次启动也走同一安装路径。
- 活动BackendRun持有从PluginSet冻结的精确plugin/module dependency closure与物化输入；更新下次reload生效，不需要全系统generation lease。
- KMP源码目标只有Android与Desktop JVM；manifest module platform仍区分Android、三个Desktop OS与Universal。`HOST`兼容全部manifest platform，`SHIZUKU_SHELL`只兼容Android。Android production把二者映射到现有App UID/Shizuku `IRunHost`，Desktop Host自行选择本地或child JVM承载。不新增通用`RunTransport`，不把平台或进程拓扑写入执行身份。
- Plugin Kotlin/JNA拥有native，Host只提供本run workspace中对应module声明的native路径。
- 每个Backend至少贡献一个公开operation surface；普通插件typed调用与Custom动态调用经生成dispatcher抵达同一实现，NativeBinding/JNA公开方法也走该surface而非脚本后门。
- Custom默认冻结所选执行域全部兼容surface，也可显式缩小物化闭包；这只是run closure选择，不是permission。operation使用精确64-bit值、typed outcome/effect且Host不自动重试native调用。
- Operation request使用同一builtin/collection/plugin-DTO类型代数；generated guard在provider service构造前递归拒绝未冻结或type/digest不匹配的配置/Artifact ref。
- Android App UID与Shizuku使用同一typed parcel、逐文件只读PFD和私有workspace materializer；现有bind/callback/close/destroy/death生命周期保留，不保留v1/v2联合请求、App UID直接path捷径或通用`RunTransport`。
- main只保存实际收到且一致的OperationFacts；合法worker terminal必须包含该前缀。start接受后的意外process death为UNKNOWN且零retry；terminal后carrier close/destroy/death失败保留primary事实并降级总体结果。
- Diagnose最终是format-2 Backend UI + generated primary Operation + RUN_SESSION JNA service；App直接呈现v2 terminal/facts/cleanup，format-1 `diagnostic-v1`、旧Flow与六层RunReport不再是production authority。

## 2. 43499流程

```mermaid
sequenceDiagram
  actor User
  participant Host as Compose Host
  participant Backend as 43499 Backend extension
  participant Provider as 43499 Provider extension
  participant Prep as Preparation tool
  participant Operation as Extractor Operation via H5 RunHost
  participant Config as ConfigurationManager
  participant RunHost as Backend RunHost
  participant Native as Plugin native

  Host->>Backend: load ghostlock.backend extension
  Backend->>Backend: observe persistent CPU/attempt state
  Backend->>Provider: query backend-owned provider point
  Backend->>Provider: embed responsive Compose UI
  Provider->>Host: PreparationManager.start(exact tool, typed request)
  Host->>Prep: PREPARATION_SESSION execute once
  Prep->>Operation: invoke declared extractor algorithm
  Operation-->>Prep: typed configuration value
  Prep-->>Host: typed configuration + sealed artifact tokens
  Host->>Config: atomically commit records + selection
  Backend-->>Host: typed run input + selected refs
  Host->>Host: serialize input + snapshot config/artifact + freeze dependency closure
  Host->>RunHost: HOST或SHIZUKU_SHELL；平台Host选择carrier
  RunHost->>Backend: invoke primaryRunOperation
  Backend->>Native: plugin-owned JNA load/call/close
  RunHost-->>Host: factual report/cleanup
```

## 3. 串行实施

```mermaid
flowchart LR
  D6[Decision 06<br/>critic passed; user approved]
  SDK[IntelliJ-style SDK replacement]
  H1[Installer / scan / registry / disabled / PluginSet]
  H2[ClassLoader / ExtensionArea / Services / State]
  H3[Compose UI + minimal KMP shell]
  H4[Configuration / Artifact / Preparation]
  H5[Backend in-process runtime<br/>HOST fixture]
  H6[HOST/SHIZUKU_SHELL→existing IRunHost<br/>Diagnose cutover / delete v1]
  REAL[43499 / providers / extractor<br/>43284 / 98260 / Custom]
  D6 --> SDK --> H1 --> H2 --> H3 --> H4 --> H5 --> H6 --> REAL
```

后继节点不因本图自动获批；H6前v1仍是production runtime，真实攻击成功仍需目标真机。

## 4. H6 Android最终调用链

```mermaid
sequenceDiagram
  actor User
  participant UI as App Compose + PluginUiHost
  participant Domain as Host-owned BackendExecutionDomainController
  participant Freeze as PluginRunCoordinator
  participant Client as Existing App/Shizuku Client
  participant Binder as Existing IRunHost lifecycle
  participant Materializer as Shared Android PFD Materializer
  participant Session as PluginRunSession
  participant Plugin as Diagnose v2 Kotlin/JNA

  User->>UI: run exact Backend UI session
  UI->>Domain: select available HOST or SHIZUKU_SHELL
  UI->>Freeze: freezeBackend(open session)
  Freeze->>Domain: read selected domain once under session lease
  Freeze-->>UI: FrozenRunSnapshot + frozen canonical locale
  UI->>Client: v2 metadata + read-only PFD owner
  Client->>Binder: setCallback / prepare
  Binder->>Materializer: copy + size/hash + re-admit
  Materializer-->>Binder: MaterializedRunWorkspace
  Client->>Binder: start
  Binder->>Session: PluginRunRuntime.start(workspace)
  Session->>Plugin: generated primary Operation once
  Plugin-->>Binder: logs + OperationOutcome
  Binder-->>Client: ordered facts, then cleaned terminal
  Client->>Binder: requestClose / destroy
  Binder-->>Client: physical binder death
  Client-->>UI: final v2 terminal/facts/cleanup
```

H6的App UID与Shizuku只在client binding和worker UID/domain不同；request、materializer、run-local message环境、runtime、fact/terminal与cleanup判据相同。执行域由Host的session controller单一持有，插件UI只呈现和选择；并发operation facts按完成顺序传输，不按InvocationId排序。H6仍未获本图自动批准，当前图只表达活跃计划最终目标。
