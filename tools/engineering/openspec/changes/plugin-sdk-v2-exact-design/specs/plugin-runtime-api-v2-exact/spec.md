## ADDED Requirements

### Requirement: Extensions and services are typed trusted-plugin APIs

ExtensionArea SHALL provide ordered typed extension instances and ServiceContainer SHALL provide lazy scoped services. Trusted plugin calls SHALL not require a generic capability permission/value protocol.

#### Scenario: Middleware obtains a Tool service

- **WHEN** a Middleware module declares and resolves a required Tool dependency
- **THEN** it receives the declared typed service or Operation without a capability grant transaction

### Requirement: Runtime roles are Tool, Middleware and Consumer

The public runtime SHALL model Tool, Middleware and Consumer as business roles. Operation, UI, native, resource and configuration repository SHALL remain contributions rather than additional mutually exclusive plugin kinds.

#### Scenario: One extractor distribution exposes a user task

- **WHEN** an extractor distribution provides extraction algorithms and an import/export task
- **THEN** its Tool contribution has no UI while its Middleware and Consumer contributions own the user interaction

### Requirement: Host opens typed source contributions

A Provider SHALL contribute an exact typed source matched by Host to a generated request slot. An external Provider SHALL produce a typed Document or `SourceArtifact` through its one interactive session. Host SHALL commit a valid result before recording a completed slot ref. The Provider owns output correctness; Consumer core SHALL NOT enumerate or invoke Providers.

#### Scenario: 43499 opens Extractor source

- **WHEN** the user chooses Extractor in Host Load Configuration
- **THEN** Host opens that exact interactive source session with the generated slot and selected target fingerprint, renders its `Content()`, then invokes its `produce()` after the user completes its inputs; Host passes a complete Document to the 43499 type repository for semantic commit.

#### Scenario: Source output is not runnable

- **WHEN** `produce()` fails, is cancelled, returns the wrong type, or its warning is rejected
- **THEN** Host publishes no runnable ref for that result; a result from a superseded session is also discarded.

#### Scenario: Source artifact completes

- **WHEN** a Provider returns a complete `SourceArtifact` of the requested kind
- **THEN** Host reads its payload while the session is alive, saves it through controlled Artifact storage, and records the resulting `ArtifactRef` for that slot only after publication.

### Requirement: Native remains plugin-owned

Host SHALL provide only verified module-scoped native paths. Plugin Kotlin/JNA SHALL declare, load, invoke and close its own native binding; Host SHALL NOT bind symbols or own pointers.

#### Scenario: Attack Consumer loads its declared library

- **WHEN** the Consumer's RUN_SESSION service requests a declared logical native name
- **THEN** PluginPaths returns only that verified path and the plugin performs the load and call

### Requirement: Public native functions use formal operations

Native-backed functionality intended for other plugins or Custom SHALL be exposed through a generated formal Operation. Raw JNA objects and pointer ownership SHALL remain inside the provider plugin.

#### Scenario: Custom invokes an address write

- **WHEN** a plugin deliberately publishes its address-write method
- **THEN** Custom invokes its generated dispatcher and the provider plugin owns the native call lifecycle

### Requirement: Operation calls use frozen run resources

Run-scoped operations SHALL receive only admitted configuration/artifact file snapshots, declared plugin files and generated request values from the frozen closure. They SHALL NOT consult a live catalog or arbitrary Host path.

#### Scenario: Script requests an unfrozen artifact

- **WHEN** Custom invokes an Operation with an ArtifactRef absent from the frozen run
- **THEN** the generated guard refuses before constructing the target service or entering native code

### Requirement: Operation cancellation has no polling API

Public callers SHALL use finite execute/await semantics. Stop SHALL be cooperative and at most once; process death or a native call that ignores cancellation SHALL retain unknown-effect semantics rather than fabricate rollback.

#### Scenario: Blocking JNA ignores cancellation

- **WHEN** cancellation is requested after native entry and the worker dies without a terminal
- **THEN** Host records abrupt unknown effect and does not replay the Operation

### Requirement: Platform code loaders use sealed installed roots

Android SHALL load admitted DEX/JAR roots from sealed installed or materialized directories; Desktop SHALL use equivalent isolated JVM loaders. Generated Operation descriptors and implementations SHALL resolve under declared module dependencies.

#### Scenario: Android loads a multidex plugin

- **WHEN** a module declares multiple ordered code roots
- **THEN** its loader admits only those verified roots and resolves declared dependency APIs

### Requirement: Revised attack contract gates production integration

The implemented H5 primary-operation runtime SHALL remain a migration asset, but production SHALL NOT treat its primary Operation outcome as product success, exclude Host-owned Payload/Finish or prohibit a RunTransport control plane.

#### Scenario: H6 attempts production integration

- **WHEN** H6 needs the attack terminal or cross-process control contract
- **THEN** it is blocked until the Consumer, Payload/Finish, RunAttempt and RunTransport exact design is approved

### Requirement: Preparation runtime is removed rather than renamed

Replacement API SHALL remove `PreparationTool`, `PreparationManager`, `PreparationSession`, `PreparationContext`, `PREPARATION_SESSION` and its child-run route. Provider SHALL call Tool Operations only through the Host-source-session-owned finite `OperationExecutor`, which opens and closes a normal child RUN_SESSION. Source UI SHALL receive no directly dispatchable `OperationRegistry` or RUN_SESSION scope. Consumer root launch remains owned by RunHost.

#### Scenario: Extractor needs a native algorithm

- **WHEN** Middleware requests extraction
- **THEN** it calls the admitted Tool Operation and does not start a parallel Preparation runtime.

### Requirement: OperationExecutor does not become a second workflow engine

OperationExecutor SHALL accept one generated typed OperationClient, typed request and domain; the request encoder SHALL collect its configuration/artifact refs. It SHALL NOT select Middleware, publish Documents, persist configuration or expose polling.

#### Scenario: Source attempts a Consumer root Operation

- **WHEN** a source session calls its executor with a Consumer root Operation ref
- **THEN** Host rejects the call before constructing a dispatcher; source UI cannot obtain the ordinary `OperationRegistry` to bypass that boundary.

#### Scenario: Extraction Operation completes

- **WHEN** the Tool returns a Document DTO
- **THEN** the KSP-generated source client validates descriptor/owner/success type and decodes it in the caller contract loader before Provider receives it; only the repository may commit it.

### Requirement: OperationExecutor belongs to its parent UI generation

OperationExecutor SHALL derive child closures from the Host source UI's fixed PluginSet. Caller cancellation SHALL stop/await/close only that child. Source-session close SHALL reject calls, stop/await/close children, and retain the UI lease until they terminate; cleanup failure SHALL produce UNKNOWN without skipping cleanup. An Accepted physical launch has a separate run owner and generation lease through its disposition and cleanup.

#### Scenario: Plugin update occurs during extraction

- **WHEN** installed selection changes while the old page has an in-flight Tool Operation
- **THEN** that child keeps the old exact generation and the old generation remains retained through terminal cleanup.

### Requirement: Typed Operation clients share one generated value contract

KSP SHALL generate a source-side OperationClient for every Operation in addition to its destination dispatcher. A Configuration Document used as an Operation request or result SHALL also satisfy the supported Operation DTO algebra and SHALL be defined by a shared contract module. Provider SHALL NOT hand-code a second OperationValue codec.

#### Scenario: Destination returns the wrong DTO owner

- **WHEN** the encoded success value names another plugin or module owner
- **THEN** the generated client refuses it before repository create or update.

### Requirement: Root Operation has one request authority and generated hydration

KSP SHALL continue to require exactly one request parameter and emit `method(request)` after a generated binder hydrates typed Documents from frozen refs in the worker. The existing `EncodedOperationRequest` collector SHALL be the sole ref list. `Q` SHALL carry options and configuration/artifact refs; worker hydration SHALL validate owner/type/revision/digest and reject before service/native construction.

#### Scenario: 43284 uses its current embedded KO

- **WHEN** the existing 43284 implementation runs with its build-time `.incbin` KO
- **THEN** the KO remains embedded in native and Host does not freeze it as an external ArtifactRef.

#### Scenario: A future 43284 external KO is selected

- **WHEN** a separately approved future source lets the user select an external KO before Run
- **THEN** Load Configuration completes Provider output and managed-artifact publication, and `Q` carries its ArtifactRef; the KO is not forced into ByteArray or ConfigurationDocument.
