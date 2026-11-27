# 活跃计划最终目标全局 UML（**目标时间视点权威图**）

<a id="global-active-plan-target-view"></a>

> **时间视点**：当前有效活跃计划按依赖顺序完成后的合并目标。当前事实见[当前状态全局 UML](full-process-uml.md#global-current-view)。
>
> **状态边界（2026-11-26）**：本图投影[P-BACKEND-X-002/决策06](../../tools/engineering/openspec/changes/plugin-architecture/design.md#p-backend-x-002-decision-06)。统一operation surface的D6-OPS-01及进一步设计的D6-OPX-01/02均已由非作者critic关闭，用户已明确认可`P-BACKEND-X-002/决策06`，现按设计§12.2开放串行source replacement。决策05未获批准并被取代；当前旧v2 source/convention仍是待迁移事实，`diagnostic-v1`仍是唯一production runtime；设计批准不代表source、AVD或真机通过。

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
    CFG[ConfigurationManager]
    ART[ArtifactManager]
    PREP[PreparationRunner]
    RUN[BackendRunHostAdapter]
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
  SET --> PREP
  SET --> RUN
  EP --> B
  EP --> P
  EP --> T
  EP --> C
  EP --> X
  EP --> OPS
  STATE --> UI
  SVC --> UI
  SVC --> PREP
  SVC --> RUN
  SVC --> OPS
  CFG --> UI
  ART --> UI
  PREP --> CFG
  PREP --> ART
  RUN --> B
  CUSTOM --> C
  CUSTOM --> OPS
```

目标不变量：

- Plugin/Content Module/Dependency/Extension Point/Extension/Service/Persistent State尽量沿用IntelliJ语义，不自创通用facet/capability/generation系统。
- 插件是用户主动安装的可信代码；安装即允许运行。Hash/兼容/ABI/safe mode是质量与恢复措施，不是permission前置。
- Provider通过Backend-owned extension point严格归属；Backend决定Provider UI位置。
- Host负责Compose平台壳，插件只做响应式UI并声明target。
- Host core、builtin和external plugin通过同一namespaced UTF-8 bundle registry取得i18n资源。
- Settings由PersistentStateStore托管；可交换配置和大文件分别进入ConfigurationManager/ArtifactManager。
- Importer/Exporter是普通extensions，Extractor公开content/algorithm目录并以正式operation实现算法；正常Preparation直接把typed value交给ConfigurationManager，不额外建立Storage插件。
- 文件系统展开目录是installed payload权威；registry选择版本，disabled状态决定启用；启动/reload构造固定PluginSet。
- Android以安装器封存的只读code roots建立DexClassLoader；内置ZIP首次启动也走同一安装路径。
- 活动BackendRun持有从PluginSet冻结的精确plugin/module dependency closure与物化输入；更新下次reload生效，不需要全系统generation lease。
- Plugin Kotlin/JNA拥有native，Host只提供本run workspace中对应module声明的native路径。
- 每个Backend至少贡献一个公开operation surface；普通插件typed调用与Custom动态调用经生成dispatcher抵达同一实现，NativeBinding/JNA公开方法也走该surface而非脚本后门。
- Custom默认冻结所选执行域全部兼容surface，也可显式缩小物化闭包；这只是run closure选择，不是permission。operation使用精确64-bit值、typed outcome/effect且Host不自动重试native调用。
- Operation request使用同一builtin/collection/plugin-DTO类型代数；generated guard在provider service构造前递归拒绝未冻结或type/digest不匹配的配置/Artifact ref。

## 2. 43499流程

```mermaid
sequenceDiagram
  actor User
  participant Host as Compose Host
  participant Backend as 43499 Backend extension
  participant Provider as 43499 Provider extension
  participant Tool as Extractor extension/service
  participant Config as ConfigurationManager
  participant RunHost as Backend RunHost
  participant Native as Plugin native

  Host->>Backend: load ghostlock.backend extension
  Backend->>Backend: observe persistent CPU/attempt state
  Backend->>Provider: query backend-owned provider point
  Backend->>Provider: embed responsive Compose UI
  Provider->>Tool: call typed extension/service
  Tool->>Config: publish extracted profile
  Backend-->>Host: typed run input + selected refs
  Host->>Host: serialize input + snapshot config/artifact + freeze dependency closure
  Host->>RunHost: APP pinned roots / SHIZUKU PFD workspace / Desktop roots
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
  H5[Backend RunHost fixture]
  H6[Diagnose cutover / delete v1]
  REAL[43499 / providers / extractor<br/>43284 / 98260 / Custom]
  D6 --> SDK --> H1 --> H2 --> H3 --> H4 --> H5 --> H6 --> REAL
```

后继节点不因本图自动获批；H6前v1仍是production runtime，真实攻击成功仍需目标真机。
