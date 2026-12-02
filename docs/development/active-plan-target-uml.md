# 活跃计划最终目标全局 UML（**目标时间视点权威图**）

<a id="global-active-plan-target-view"></a>

> **时间视点**：当前有效活跃计划按依赖顺序完成后的合并目标。当前事实见[当前状态全局 UML](full-process-uml.md#global-current-view)。
>
> **状态边界（2026-12-02）**：本图投影[P-BACKEND-X-002/决策06](../../tools/engineering/openspec/changes/plugin-architecture/design.md#p-backend-x-002-decision-06)及已获用户认可的跨批修订。H6 replacement exact design已起草，H6-CRITIC-01/02已关闭，用户批准仍PENDING；日志方向为组件各自有logger并汇入Kermit，Kermit兼容性及持久化/UI/IPC/顺序/sink处理仍未核实或决定；插件内部JVM/native回调logger拆分只是建议。用户已将H6暂置并要求先做日志：下图保留H6为长期目标，不表示H6仍在当前执行范围；日志工作完成后，须由用户明确要求才恢复H6。production source/AIDL/AVD/真机仍NOT_RUN。H1–H5进程内runtime已实现，但部分业务目标仅作迁移基线；`diagnostic-v1`仍是唯一production runtime；本图不代表replacement source、Android `IRunHost`/PFD、App UID/Shizuku进程、AVD或真机通过。

## 1. 最终目标

```mermaid
flowchart LR
  ZIP[Plugin package / builtins] --> SET[Fixed PluginSet]
  SET --> OPS[Generated Operation surfaces]
  SET --> SRC[Typed source Providers: one factory/session]
  SET --> REPO[Configuration type repository]
  SET --> CON[Consumer root Operation + full Compose run UI]
  TOOL[UI-free Tool] --> OPS
  SRC --> TOOL
  SRC --> HOST[Host task entry, catalog, Run, modal container]
  CON --> HOST
  REPO --> HOST
  HOST --> STORE[Host physical config/artifact storage]
  HOST --> Q[One typed root request Q + generated ref collector]
  Q --> FREEZE[Frozen files, Payload/Finish, exact closure]
  FREEZE --> WORKER[Worker binder hydrates Q, then method(request)]
  WORKER --> NATIVE[Plugin Kotlin/JNA/native]
  WORKER --> TRANSPORT[RunTransport control + typed decision + terminal]
  TRANSPORT --> HOST
```

目标不变量：Host拥有任务入口、catalog/source flow与modal容器；Consumer拥有完整Compose运行页，可通过Host组合Provider/Middleware UI，不自行枚举Provider。用户可选择的外部Provider由单个factory创建同一session，在Load Configuration显示其Compose UI并由Host触发produce；Host existing/import是直接入口；所有package source都提供交互UI，未来Host/KSP实际生成的内部入口才可省UI，package不自报来源类别。Provider对Document或受管Artifact输出负责；Tool无UI。SDK/Host-owned source point发现Provider；KSP从单个Q中带slot标记的ref字段生成含精确type/kind、required/optional和domain的source-slot descriptors，Host只匹配兼容source。Load Configuration按generated source-slot identity分别完成选择/产出，临时映射交Consumer assembler，组装后的唯一run输入root `Q`仍是ref/options权威，refs由KSP collector提取，Host不复制列表。Provider生产、提取、下载与发布在Run之前完成；source UI只得到Host持有的child Tool OperationExecutor，不能直接dispatch或启动Consumer root Operation；Run只组装、校验、冻结已完成refs和options，不调用Provider。worker在单参数调用前由生成binder预解码并注入Document。需要耐久结构化配置的type owner贡献repository，可显式选择SDK简单默认实现；Host以一次stage发布不可变bytes、common envelope、opaque repository metadata；preferred仍由独立的selection CAS维护，失败零发布。Provider Artifact经Host ArtifactManager流式ingest后才取得ref。43284当前build-time `.incbin` KO仍嵌在native，Host不冻结为外部ArtifactRef；仅未来单独批准外部KO选择迁移使用ArtifactRef/file ref，均不强制ByteArray/Document。UI插件代码在主进程，攻击/native在worker；UI session与已接受run的lease独立。`IRunHost.prepare`保留物理意义；H6细化见Host exact design §9，具名未知、独立审查、批准与真机判据仍保持原门。

## 2. 43499输入到运行

```mermaid
sequenceDiagram
  actor User
  participant Host as Host task entry / Consumer page
  participant Provider as Extractor Provider UI
  participant Tool as Generic Extractor Tool
  participant Repo as 43499 type repository
  participant Store as Host storage
  participant Worker as RunHost worker
  User->>Host: select 43499 and Load Configuration
  Host->>Repo: AUTO exact target / PINNED exact ref
  alt existing READY record
    Repo-->>Host: ConfigurationRef
  else no AUTO candidate
    Host->>Provider: open exact source session(slot, target)
    Provider-->>Host: interactive session with Content + produce
    Host->>Provider: compose Content; user edits Provider input
    Host->>Provider: produce() on same session
    Provider->>Host: generated typed Tool client via Host child executor
    Host->>Tool: frozen input in child RUN_SESSION
    Tool-->>Provider: typed result
    Provider-->>Host: Complete Document or Partial/Failed/Cancelled
    alt Complete valid or warning confirmed
      Host->>Repo: Document + exact Provider origin; request target + READY
      Repo->>Repo: existing type-owner validation determines verification
      Repo->>Store: stage bytes; commit origin + validation result in envelope with record CAS
      Repo-->>Host: READY ref, VERIFIED only if exact-target proof; otherwise UNVERIFIED
    else Partial
      Host->>Repo: Document + same exact Provider origin; request target + DRAFT/UNVERIFIED
    else Failed or warning rejected
      Host-->>User: no publication; retry current session or close
    end
  end
  Host->>Host: associate each completed ref with its generated Q source-slot identity
  User->>Host: set CPU/tries and press Run
  Host->>Host: assembler builds Q from slot-keyed refs and options; collector validates refs
  Host->>Host: freeze Q, files, closure, Payload/Finish; take run lease
  Host->>Worker: frozen Q and resources via existing carrier
  Worker->>Worker: decode refs, hydrate Q, invoke method(request)
  Worker-->>Host: unique terminal or UNKNOWN after cleanup disposition
```

用户导入经过Host picker和type repository.import，Host提供UserImport且repository保留被接受的exact bytes；用户新建为UserCreated；二者默认UNVERIFIED。Provider result不含origin/verification，Host source coordinator以picker已选exact contribution identity生成per-call origin，并在同一request传入本次exact target和READY/DRAFT。type-owner既有验证只有明确证明不可变内容适用于该exact target才能写VERIFIED；Provider Complete、warning确认和攻击RunAttempt都不是证明，不能证明时READY仍是UNVERIFIED。Partial恒为DRAFT/UNVERIFIED，失败或拒绝不发布；repository context identity仍只是type owner。普通update保留原origin，bytes或target变化重置UNVERIFIED，display-name-only更新保留verification；无变化fork记UserFork(previous record id)并继承verification。更新revision冲突零发布、旧值不变。未来在线Provider经过同一source/result边界，并在Load Configuration阶段完成。43284当前`.incbin` KO仍是native内嵌资源；只有单独批准未来外部KO迁移时才以ArtifactRef接入，未被此图的43499配置分支约束。危险entry后无terminal只记录`ABRUPT_END_UNKNOWN`，不改变配置有效性。

## 3. 修订后的串行实施

```mermaid
flowchart LR
  BASE[H1-H5 implemented baseline]
  AUDIT[Cross-plan supersession audit]
  SDK[Replace SDK business contracts]
  STORE[Replace configuration semantics]
  LOG[Select logging library + adapter design]
  H6[Redesign H6 control and product terminal]
  CUT[Android Diagnose production cutover]
  REAL[43499 / 43284 / 98260 / Custom]
  BASE --> AUDIT --> SDK --> STORE --> H6 --> CUT --> REAL
  LOG --> H6
```

后继节点不因本图自动获批。当前先处理日志；H6按用户指示暂置，日志完成且用户明确要求恢复后才继续。SDK和新H6都属于实质L级差异，必须完成作者自检、非作者design-critic和用户明确认可后才能修改production；真实攻击成功仍须目标真机。

## 4. 新H6边界

```mermaid
sequenceDiagram
  actor User
  participant Host as Host container and Consumer UI
  participant Freeze as Host run coordinator
  participant Binder as Existing IRunHost carrier
  participant Worker as PluginRunSession
  participant Transport as RunTransport
  User->>Host: press unified Run
  Host->>Freeze: generated root Q and collected refs
  Freeze->>Freeze: validate/freeze files, Payload/Finish, exact closure
  Freeze->>Freeze: take independent generation/run lease
  Freeze->>Binder: prepare / start with metadata and read-only PFDs
  Binder->>Worker: materialized workspace and Q
  Worker->>Worker: hydrate typed Document; method(request)
  Worker->>Transport: progress/decision/terminal
  Transport-->>Host: observable modal state
  Host-->>Transport: cancel/decision response
  Worker->>Worker: root, Payload/Finish, cleanup
  Binder-->>Freeze: close / destroy / death
  Freeze-->>Host: terminal or abrupt UNKNOWN disposition
```

`RunTransport`只承载控制、typed decision、phase/progress与唯一terminal；配置文件经PFD，日志目标为各组件独立logger汇入Kermit。插件内部JVM/native回调logger拆分仍是建议；Kermit兼容性、日志处理及下游持久化/UI/IPC/顺序/sink均未验证或决定。decision上限与v2 AIDL数值仍是H6具名未知；物理`IRunHost.prepare`与插件业务source准备不同。
