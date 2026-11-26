## ADDED Requirements

### Requirement: Each UI role has a complete KMP Compose session contract

The system SHALL expose versioned KMP interfaces for Backend, Backend Provider, Tool and Custom Executor UI entries. Creation, `Content`, status publication, freeze and close SHALL have explicit UI-thread and ownership rules; Host SHALL render only its shell and SHALL NOT synthesize plugin field schemas.

#### Scenario: 43499 renders physical and execution configuration

- **WHEN** its backend UI opens a mutually bound provider lease
- **THEN** the backend renders CPU/attempt/retry controls, embeds provider `Content` at its chosen location, and freezes only its execution Document plus the provider binding reference.

### Requirement: UI readiness and freeze use one monotonic revision

The system SHALL require a session to publish monotonic status revisions. `freeze()` SHALL succeed only for the latest `READY` revision and return that exact revision. Repeated freeze of the same ready revision SHALL be equivalent and SHALL NOT transfer ownership. Concurrent option, preparation or catalog changes SHALL make the attempted freeze stale rather than silently substituting data.

#### Scenario: Preparation completes after the user changes provider

- **WHEN** an older provider/job revision publishes after a newer selection
- **THEN** the stale output cannot make the backend ready or enter the new snapshot.

### Requirement: Nested UI readiness is Compose-observable

Provider and Tool handles SHALL expose Host-owned Compose-observable status. A parent composition that reads it SHALL recompose when revision, state or message changes.

#### Scenario: A provider finishes preparation while embedded

- **WHEN** its Host-owned status changes from `BUSY` to a newer `READY` revision
- **THEN** the backend composition that read the provider status is invalidated and can enable run without polling.

### Requirement: Backend owns provider selection and lease placement

The system SHALL give only Backend UI a provider directory scoped to its mutually matched slots. Opening a provider SHALL return a lifecycle-bound UI lease whose `Content`, status and freeze are controlled by the Backend; Host SHALL cache/validate and force-close leases but SHALL NOT select or route provider UI.

#### Scenario: Backend changes selected provider

- **WHEN** it atomically selects another compatible candidate through its scoped directory
- **THEN** the old snapshot/revision becomes invalid, the old Host-owned lease closes after its composition disposes, the new provider starts independently, and Host never treats both as selected bindings.

### Requirement: Preparation calls are synchronous at the SDK boundary

The system SHALL expose finite blocking preparation execution and explicit cancellation, not polling/future APIs. Plugin UI MAY call it from its own worker and publish `BUSY`/`READY`; the Host controller SHALL reject blocking execution from the composition/UI thread.

#### Scenario: Extractor produces a Document

- **WHEN** provider UI invokes a declared extractor Tool from a worker context
- **THEN** the call returns only after atomic output publication or terminal failure, and provider UI may freeze the returned exact handle without an intermediate conf/json file.

### Requirement: Provider UI sequences only declared finite jobs

Provider UI MAY resolve and sequence declared Tool jobs through the Host controller. Each job SHALL remain independently resolved, executed and atomically published. A preparation job SHALL NOT recursively invoke another job; v2 SHALL NOT include a generic preparation DAG without a headless multi-job consumer.

#### Scenario: Extraction output feeds a serializer preview

- **WHEN** provider UI needs both declared jobs
- **THEN** it waits for the extractor's published handle before submitting the serializer and neither job invokes the other.

#### Scenario: Provider invokes a headless Decoder Tool

- **WHEN** the declared Tool descriptor has no UI entry
- **THEN** provider resolves its exact job and executes it through `PreparationController` without constructing `ToolUiHandle`, synthetic Compose content, status or freeze state; requesting Tool UI fails `NOT_READY`.

### Requirement: User file exchange is Host-owned and object-scoped

The system SHALL give UI contexts one Host-owned exchange that restores or selects a component-and-slot-scoped immutable Artifact and exports an authorized Artifact. It SHALL expose no paths, object ids or Object Store management. Selection state SHALL distinguish restored, none, stale, missing and cancelled. Decoding and serialization SHALL remain declared Tool jobs; raw Artifact export SHALL not require a Tool.

#### Scenario: User imports an existing backend configuration

- **WHEN** provider UI imports a conf/json file and invokes its declared Decoder Tool
- **THEN** Host first produces only a raw Artifact handle, the Tool atomically publishes the typed Document, and neither plugin receives an external filesystem path.

#### Scenario: User cancels an artifact export picker

- **WHEN** no destination is selected
- **THEN** the exchange reports cancellation without mutating the object, publishing a new output or treating cancellation as I/O failure.

#### Scenario: Provider UI is recreated after importing a KO

- **WHEN** the same stable provider requests the same selection slot and kind/target still match
- **THEN** Host restores a fresh UI-lifecycle handle without exposing or accepting an object id; stale or missing selections are removed and reported without a substitute object.

### Requirement: Prepared outputs re-enter only through scoped selections

Host SHALL bind a successful preparation record to stable context, declared component/job and plugin selection slot. A later UI session MAY restore or select only visible records whose exact package, trust, target and expected input/parameter digests still match. Returned output handles SHALL be fresh for that UI lifecycle. Clearing or invalidating a selection SHALL release its GC roots without exposing delete.

#### Scenario: Extracted profile is restored after application restart

- **WHEN** provider first restores its imported source Artifact, supplies the same input/parameter digests, and restores the selected extractor record
- **THEN** Host returns fresh published output handles that may be frozen or exported without rerunning extraction.

#### Scenario: Selected preparation output disappeared or inputs changed

- **WHEN** the output is missing/corrupt or expected input/parameter digest differs
- **THEN** Host returns `MISSING` or `STALE`, removes the unusable selection/reusable entry and releases its roots; it never silently selects another record.

### Requirement: Host and all plugin UI use one namespaced message engine

The system SHALL resolve Host and plugin message references through one locale/fallback registry. Message namespace SHALL be bound to verified package/component identity; Android resources and already-localized strings SHALL NOT cross the UI API.

#### Scenario: Locale changes while a plugin page is open

- **WHEN** Host changes the active locale
- **THEN** Host, backend, provider and Tool Compose content re-resolve their own message keys from the same locale decision without APK repackaging.

### Requirement: Custom WebUI is local and typed

The system SHALL expose a Custom-only WebUI lease for verified local assets with network/file navigation denied and a bounded `PluginValue` message bridge. Host SHALL bind the bridge only to the exact active Custom runtime execution from the same frozen component/session and transport messages without interpreting them. The bridge SHALL expose no Host object, arbitrary JavaScript interface, reflection or native object.

#### Scenario: WebUI requests a raw-memory operation

- **WHEN** local WebUI sends a typed script request
- **THEN** Custom Executor validates it, calls the frozen capability directory, and sends a typed result/error; WebUI cannot bypass the executor to call Host or JNA directly.

#### Scenario: No matching Custom runtime is active

- **WHEN** WebUI sends a request before binding, after runtime termination, or to a stale session
- **THEN** the scoped gateway returns `NOT_READY` or `CANCELLED` and never rebinds the request to another execution.

### Requirement: WebUI bundle identity retains its entry path

Verified WebUI assets SHALL be identified by Artifact, normalized bundle entry path and content SHA-256. `ScriptArtifact` SHALL retain that complete reference across storage and freeze rather than infer the entry path from a manifest or filename.

#### Scenario: A stored script uses a nested WebUI entry

- **WHEN** it is reopened and frozen for execution
- **THEN** the exact verified nested entry path is supplied to the WebUI host and no filename or manifest guess replaces it.
