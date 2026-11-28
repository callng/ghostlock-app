# 活跃计划最终目标全局 UML（**目标时间视点权威图**）

<a id="global-active-plan-target-view"></a>

> **时间视点**：当前有效活跃计划按依赖顺序完成后的合并目标。当前事实见[当前状态全局 UML](full-process-uml.md#global-current-view)。
>
> **状态边界（2026-11-28）**：本图投影[P-BACKEND-X-002/决策06](../../tools/engineering/openspec/changes/plugin-architecture/design.md#p-backend-x-002-decision-06)及同日已获用户认可的跨批修订。H1、H2、H2.5、H3、H4与H5进程内runtime已实现，但H3–H5部分目标已成为迁移基线；replacement SDK/configuration/Consumer精确合同已完成作者自检及非作者critic（阻断0），现等待用户明确认可，H6 RunTransport/Payload-Finish exact design尚未开始。`diagnostic-v1`仍是唯一production runtime；本图不代表replacement source、Android `IRunHost`/PFD、App UID/Shizuku进程、AVD或真机通过。

## 1. 最终目标

```mermaid
flowchart TB
  subgraph INSTALL[Plugin installation]
    ZIP[BUILTIN / USER .glplugin.zip<br/>one or more logical plugins]
    STAGE[staging + validation]
    DIR[plugins/id/version-target<br/>expanded logical-plugin directory]
    REG[per-plugin selection<br/>selected + last-known-good]
    DIS[disabled-plugins state]
    SET[fixed PluginSet on startup/reload]
    ZIP --> STAGE --> DIR --> SET
    REG --> SET
    DIS --> SET
  end

  subgraph MODEL[IntelliJ-style plugin model]
    DESC[PluginDescriptor]
    MOD[main + Content Modules<br/>same logical-plugin lifecycle]
    DEP[Plugin/module dependencies]
    EP[Extension Points / Extensions]
    SVC[Scoped Services]
    STATE[Persistent State]
    OPS[Generated public Operation surfaces]
    DESC --> MOD --> DEP
    MOD --> EP
    MOD --> SVC
    MOD --> STATE
    MOD --> OPS
  end

  subgraph ROLES[Plugin business roles]
    TOOL[Tool<br/>operations, content/algorithm catalogs<br/>no UI]
    MID[Middleware<br/>Consumer-owned typed EP contribution<br/>UI_SESSION child]
    CON[Consumer core entry<br/>complete Compose task UI<br/>declares Middleware points]
    REPO[Configuration repository contribution<br/>CRUD + persistence + bytes/Document<br/>import/export + editor]
    NATIVE[Plugin Kotlin / JNA / native]
    MID --> TOOL
    CON --> MID
    CON --> OPS
    TOOL --> OPS
    OPS --> NATIVE
  end

  subgraph HOST[Host platform and physical ownership]
    UI[KMP Compose PluginUiHost]
    STORE[Storage primitives<br/>files + metadata DB/catalog<br/>transactions + picker]
    CFG[Unified configuration catalog<br/>package-backed + Host-owned files]
    ART[Artifact file storage]
    RUN[Attack Consumer run coordinator]
    ATTEMPT[Durable RunAttempt]
    SNAP[Frozen run<br/>request + config/artifact files<br/>Payload + Finish + exact closure]
    TRANSPORT[RunTransport control plane<br/>cancel / terminate / decision<br/>progress / unique terminal]
    AIDL[Existing Android IRunHost lifecycle<br/>HOST to App UID<br/>SHIZUKU_SHELL to Shizuku]
    PMAT[PFD private workspace materializer]
    SESSION[PluginRunSession<br/>RunResources + OperationRegistry]
    LOG[Mature logging library<br/>context + IPC/native/shell<br/>Compose + Logcat adapters]
  end

  SET --> DESC
  SET --> UI
  SET --> STORE
  EP --> TOOL
  EP --> MID
  EP --> CON
  EP --> REPO
  STORE --> REPO
  REPO --> CFG
  CFG --> UI
  ART --> UI
  CON --> UI
  RUN --> ATTEMPT
  RUN --> SNAP --> AIDL --> PMAT --> SESSION
  SESSION <--> TRANSPORT
  TRANSPORT --> UI
  SESSION --> OPS
  SESSION --> LOG --> UI
  STATE --> UI
  SVC --> SESSION
```

目标不变量：

- Plugin/Content Module/Dependency/Extension Point/Extension/Service/Persistent State尽量沿用IntelliJ语义，不自创通用facet/capability/generation系统。
- 插件是用户主动安装的可信代码；安装即允许运行。Hash/兼容/ABI/safe mode是质量与恢复措施，不是permission前置。
- 一个逻辑插件由main与Content Modules组成，不建立可单独启停的子插件生命周期；`.glplugin.zip`可以把多个独立逻辑插件作为一次安装事务组包。
- 业务角色只有Tool、Middleware、Consumer。Tool由Operation和可选catalog表达，不另设core bean；Middleware直接贡献到Consumer声明的typed extension point，并由Host按exact ref建立UI_SESSION子实例；Consumer拥有完整任务UI并决定选择与嵌入位置。
- Configuration type owner注入CRUD、持久化、bytes和Document转换、校验、导入导出、编辑/fork与metadata语义；Host只提供物理storage/catalog/picker/transaction原语。
- 配置文件bytes是内容authority。package-backed bytes留在只读插件目录；导入、提取和fork产生Host-owned文件；统一catalog只统一查询，不强制统一物理位置。
- data-only插件卸载只使package record unavailable；Host-owned文件继续存在。攻击中的UNKNOWN或设备panic不改变配置有效性。
- Plugin Kotlin/JNA拥有native；Host只提供已验证路径，不绑定symbol或持有pointer。公开给Custom的底层能力必须是正式Operation。
- Host冻结Payload/Finish；攻击Consumer在root execution point执行它们。核心攻击Operation可被Custom调用，但不单独代表产品成功。
- `RunTransport`只承载控制流和唯一terminal；配置/Artifact大对象走冻结workspace/PFD，日志走logging library adapter。
- Consumer UI可以响应typed decision request，例如高重试时选择继续或清理停止；UI丢失不能让worker无限等待。
- Host在危险entry前持久化RunAttempt。无terminal的设备/worker消失只能恢复为`ABRUPT_END_UNKNOWN`，独立pstore证据不得自动判坏配置。
- Android App UID与Shizuku复用现有bind/prepare/start/cancel/close/destroy/death carrier和同一PFD materializer；Desktop只使用`HOST`并由平台私下决定本地或child JVM。
- 日志未来采用成熟库；GhostLock只补plugin/run/session context、跨进程、native/shell、Compose、Logcat和诊断adapter。现有LogHub在迁移门通过前仍是当前源码事实。

## 2. 43499一条龙流程

```mermaid
sequenceDiagram
  actor User
  participant UI as 43499 Attack Consumer UI
  participant Mid as 43499 Middleware / Provider
  participant Exec as Host OperationExecutor
  participant Tool as Generic Extractor Tool
  participant Repo as 43499 Configuration Repository
  participant Store as Host Storage + Catalog
  participant Run as Run Coordinator
  participant Transport as RunTransport
  participant Worker as 43499 Kotlin/JNA/native
  participant Root as Host Payload / Finish

  User->>UI: choose AUTO, PINNED or import/extract
  alt PINNED exact ref exists
    UI->>Repo: resolve exact fixed ref
    Repo-->>UI: selected ConfigurationRef
  else PINNED missing
    Repo-->>UI: block; no silent replacement
    break no attack-eligible configuration
      UI-->>User: keep task open for another explicit choice
    end
  else AUTO exact target match
    UI->>Repo: query exact fingerprint verified/preferred
    Repo-->>UI: selected ConfigurationRef
  else AUTO has no match
    UI->>Mid: embed source/options UI
    Mid->>Exec: execute(generated client, typed request, refs)
    Exec->>Tool: parent-generation frozen RUN_SESSION
    Tool-->>Exec: encoded Operation result
    Exec-->>Mid: client-decoded typed result; no persistence
    alt complete valid
      Mid->>Repo: save and select
      Repo->>Store: commit authoritative file + metadata + selection
      Store-->>UI: selected ConfigurationRef
    else complete with warnings
      Mid-->>UI: request confirmation before save/select
      alt user confirms
        UI->>Repo: save and select warned result
        Repo->>Store: commit authoritative file + metadata + selection
        Store-->>UI: selected ConfigurationRef
      else user rejects
        UI-->>Mid: zero commit
        break warning not accepted
          UI-->>User: return to preparation choices
        end
      end
    else recoverable partial
      Mid->>Repo: save attack-ineligible draft only
      Repo->>Store: commit draft file + metadata; no selection
      Store-->>UI: editable/exportable draft
      break draft cannot enter attack
        UI-->>User: edit or export draft
      end
    else total failure
      Mid-->>UI: no normal configuration created
      break preparation failed
        UI-->>User: show failure; Store is not called
      end
    end
  end
  UI->>Run: freeze request, config files, Payload/Finish and closure
  Run->>Run: persist RunAttempt STARTED
  Run->>Transport: start frozen run
  Transport->>Worker: execute attack root Operation
  opt retry threshold reached
    Worker->>Transport: DecisionRequested
    Transport-->>UI: pending decision
    User->>UI: continue or cleanup-stop
    UI->>Transport: DecisionAnswered
  end
  Worker->>Root: execute frozen Payload then Finish at root point
  Worker-->>Transport: unique terminal after cleanup
  Transport-->>Run: terminal
  Run->>Run: complete RunAttempt
```

如果设备在`RunAttempt STARTED`后panic而没有terminal，重启后只记录`ABRUPT_END_UNKNOWN`；不把configuration标成失败、删除或降低优先级。只有同一精确target的合法terminal持久存在时，才能更新last-known-success/preferred，且不代表永久验证。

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

后继节点不因本图自动获批。SDK和新H6都属于实质L级差异，必须完成作者自检、非作者design-critic和用户明确认可后才能修改production；真实攻击成功仍须目标真机。

## 4. 新H6边界

```mermaid
sequenceDiagram
  actor User
  participant UI as Attack Consumer Compose
  participant Freeze as Host Run Coordinator
  participant Client as App or Shizuku client
  participant Binder as Existing IRunHost carrier
  participant Worker as PluginRunSession
  participant Transport as RunTransport control plane
  participant Log as Logging library adapter

  User->>UI: start attack task
  UI->>Freeze: freeze request + file refs
  Freeze->>Freeze: persist RunAttempt STARTED
  Freeze->>Client: metadata + read-only PFDs
  Client->>Binder: prepare / start
  Binder->>Worker: materialized workspace
  Worker-->>Log: structured logs
  Worker-->>Transport: progress or decision request
  Transport-->>UI: observable control state
  UI-->>Transport: cancel / terminate / decision response
  Transport-->>Worker: control command
  Worker->>Worker: root attack to Payload to Finish to cleanup
  Worker-->>Transport: unique terminal
  Client->>Binder: requestClose / destroy
  Binder-->>Client: physical death
  Transport-->>UI: final terminal or abrupt unknown
```

`RunTransport`不是第二日志系统、配置传输系统或事实journal。它的exact事件、AIDL映射、默认交互动作和terminal结构尚待重设计；旧H6的per-operation callback、snapshot补读和日志callback不自动保留。
