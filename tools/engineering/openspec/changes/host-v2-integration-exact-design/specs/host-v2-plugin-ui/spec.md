## ADDED Requirements

### Requirement: Host composes plugin-owned responsive UI

Host SHALL provide KMP shell/context and load eligible Compose extensions. Plugins own field semantics/layout; backend code queries/embeds provider extensions; Host creates no schema fallback.

#### Scenario: Provider offers its own settings UI

- **WHEN** a backend selects that provider extension
- **THEN** backend-owned Compose embeds the provider-owned Compose content using the shared Host context.

### Requirement: Platform support is declared and real

Android/Desktop Host SHALL expose only implemented platform services; unsupported plugin target/runtime SHALL be unavailable before entry creation.

#### Scenario: Android-only backend is viewed on Desktop

- **WHEN** Desktop resolves the installed plugins
- **THEN** the incompatible backend extension is unavailable before its UI or runtime class is instantiated.

### Requirement: One Host owner controls plugin UI sessions

The Android/JVM Host runtime SHALL enumerate only admitted Backend and Custom UI contributions from the fixed PluginSet. It SHALL derive each exact reference from the loaded contribution, validate the declared factory against the parent UI API and its declaring module, and create every plugin UI session inside a dedicated UI_SESSION service scope. Provider and Tool extensions SHALL NOT become Host top-level entries.

#### Scenario: Host opens a Backend UI

- **WHEN** the caller opens an admitted Backend entry by its exact extension reference
- **THEN** Host constructs its factory with the same module's scope-bound PluginContext, passes that context and exact reference through BackendUiContext, and exposes the resulting Backend session through the single Host session owner.

#### Scenario: An exact reference drifts

- **WHEN** plugin release, target, content root, module, point or extension id differs from the current admitted contribution
- **THEN** Host rejects the open before constructing the factory or any plugin UI session.

### Requirement: Host owns one Backend execution-domain selection

Host SHALL expose one observable `BackendExecutionDomainController` per Backend UI session through `BackendUiContext`. Its options SHALL list the primary operation domains with current carrier availability, and only the available intersection may be selected. `BackendRunDraft` SHALL NOT carry an execution domain.

#### Scenario: Backend selects HOST

- **WHEN** the Backend UI calls the session controller to select an available HOST option and then requests run
- **THEN** freeze reads that value once under the same UI-session lease, records HOST in the immutable snapshot, and the App chooses only the existing App UID RunHost client.

#### Scenario: Backend selects Shizuku

- **WHEN** the Backend UI calls the session controller to select an available SHIZUKU_SHELL option and then requests run
- **THEN** freeze records SHIZUKU_SHELL in the immutable snapshot and the App chooses only the existing Shizuku RunHost client.

#### Scenario: Domain is missing or unavailable

- **WHEN** freeze observes no selection or a selected carrier that is no longer available
- **THEN** it refuses without silently choosing another domain.

### Requirement: H6 migrates the legacy App selection once

At production cutover H6 SHALL migrate APP to HOST and SHIZUKU to SHIZUKU_SHELL, map the legacy Diagnose backend key to its stable format-2 Backend reference, and store only stable Backend plus Host-owned per-Backend domain selection afterward. Fresh install SHALL default to bundled Diagnose and HOST. An unresolvable legacy backend SHALL select bundled Diagnose; a legacy Shizuku selection unavailable at migration SHALL persist HOST. Later availability loss SHALL NOT trigger fallback.

#### Scenario: Legacy Shizuku is absent during migration

- **WHEN** H6 first reads a legacy Diagnose plus SHIZUKU selection and the Shizuku carrier is unavailable
- **THEN** it persists the format-2 Diagnose stable reference plus HOST exactly once rather than keeping two selection authorities.

### Requirement: Plugin UI cleanup follows Composition ownership

The caller App shell SHALL own and dispose the Compose attachment. Host SHALL only track attachments and active calls. Successful shutdown SHALL proceed in this order: attachment, plugin UI session, UI_SESSION services, UI Host, then remaining runtime owners. Cleanup failure SHALL NOT skip a later acquired owner.

#### Scenario: Runtime close is requested while plugin content is mounted

- **WHEN** a caller-owned Composition still has a committed plugin Content attachment
- **THEN** session, Host and runtime close refuse without changing owner state or closing UI_SESSION services
- **AND WHEN** the caller disposes that attachment and retries shutdown in owner order
- **THEN** its DisposableEffect can access the live scoped service before the plugin session and that service are each closed exactly once.

### Requirement: Active plugin UI work makes synchronous close refuse

Session close SHALL immediately refuse while an attachment, Content/render call or draft call is active. An admitted close SHALL mark the session CLOSING until plugin-session and scope cleanup both finish. Host close SHALL refuse while any session is OPEN or CLOSING; runtime close SHALL refuse while a UI Host is OPEN or CLOSING. Refusal SHALL NOT close a lower owner. No close SHALL wait while holding an owner lock.

#### Scenario: Draft execution races shutdown

- **WHEN** buildRunDraft is already in flight before session or runtime close reaches its linearization point
- **THEN** close refuses without waiting or cancelling the caller-owned coroutine
- **AND** draft completion, failure or cancellation releases its lease before an ordered close may succeed.

#### Scenario: Session cleanup is still in progress

- **WHEN** plugin-session close blocks after the session entered CLOSING
- **THEN** concurrent session close refuses without repeating cleanup, and Host/runtime close refuse while lower owners remain live
- **AND WHEN** plugin-session and scope cleanup both finish
- **THEN** the session becomes CLOSED and the upper owners may close.

### Requirement: Plugin UI operation outcomes preserve session ownership

Content failure SHALL propagate without automatically closing an otherwise open session. Draft success, failure and cancellation SHALL release the in-flight lease and leave the session open; only a successful draft whose session is open at publication may be returned. Ordered close SHALL attempt plugin-session then scope-service cleanup once, retain its first close failure, suppress later cleanup failures, then mark the session CLOSED.

#### Scenario: Content or draft fails before later cleanup also fails

- **WHEN** Content or draft propagates its original failure and the caller subsequently closes the session
- **THEN** the operation failure and later close result remain two independent call results
- **AND** only failures within that close use first-failure plus suppressed-cleanup ordering.

#### Scenario: Session creation fails after opening its service scope

- **WHEN** factory construction or session creation throws
- **THEN** Host closes the acquired UI_SESSION scope, preserves the original failure and attaches any cleanup failure without publishing a usable session.

### Requirement: Plugin UI uses the runtime's single data authority

H4 SHALL replace caller-supplied independent managers with one PluginDataRuntime owned by the same PluginRuntimeSet. PluginUiContext SHALL expose that runtime's ConfigurationManager, ArtifactManager and PreparationManager. A UI Host SHALL retain a data lease until all its sessions and the Host are closed; a DataRuntime from another PluginRuntimeSet SHALL be rejected.

#### Scenario: Backend embeds a provider preparation page

- **WHEN** Backend passes its Configuration/Artifact/Preparation managers through its own typed provider UI contract
- **THEN** provider import, artifact selection and preparation state use the same catalog and session owner as the Backend, without a Host-level Provider route.

#### Scenario: Caller mixes runtime generations

- **WHEN** a caller attempts to open a UI Host with a DataRuntime owned by another fixed PluginRuntimeSet
- **THEN** Host rejects it before constructing any plugin factory or UI_SESSION scope.
