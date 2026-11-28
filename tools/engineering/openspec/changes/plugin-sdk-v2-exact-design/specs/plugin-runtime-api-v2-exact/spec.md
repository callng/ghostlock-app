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

### Requirement: Middleware UI uses a child session

Consumer-listed Middleware points SHALL reuse descriptor admission and ordering but SHALL NOT enter ordinary ExtensionArea instance caching or lookup. Such lookup SHALL reject without constructing an implementation. ConsumerMiddlewareArea SHALL be the only construction path and SHALL create the selected `MiddlewareUiExtension` by exact ref in the parent Consumer UI_SESSION. Consumer SHALL choose which entry to open and where to compose it; Host SHALL only scope and close it.

#### Scenario: Consumer opens one compatible Provider

- **WHEN** the Provider contributes to a typed point listed by that Consumer
- **THEN** Host constructs a fresh session-scoped instance with the Provider PluginContext and closes it before parent UI services.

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

Replacement API SHALL remove `PreparationTool`, `PreparationManager`, `PreparationSession`, `PreparationContext`, `PREPARATION_SESSION` and the Preparation child-run route. Middleware SHALL invoke Tool Operations through a finite parent-UI-owned `OperationExecutor` that freezes explicit inputs, opens the normal RUN_SESSION, awaits one result and closes it; configuration publication SHALL occur only through its type repository.

#### Scenario: Extractor needs a native algorithm

- **WHEN** Middleware requests extraction
- **THEN** it calls the admitted Tool Operation and does not start a parallel Preparation runtime.

### Requirement: OperationExecutor does not become a second workflow engine

OperationExecutor SHALL accept one generated typed OperationClient, typed request, domain and explicit configuration/artifact refs. It SHALL NOT select Middleware, publish Documents, persist configuration or expose polling.

#### Scenario: Extraction Operation completes

- **WHEN** the Tool returns a Document DTO
- **THEN** the KSP-generated source client validates descriptor/owner/success type and decodes it in the caller contract loader before Middleware receives it; only the repository may commit it.

### Requirement: OperationExecutor belongs to its parent UI generation

OperationExecutor SHALL derive every child closure only from the parent UI's fixed PluginSet. Caller cancellation SHALL stop, await and close only that child. Parent close SHALL reject new calls, stop/await/close every child and retain the generation until all owners terminate; cleanup failure SHALL produce UNKNOWN without skipping remaining cleanup.

#### Scenario: Plugin update occurs during extraction

- **WHEN** installed selection changes while the old page has an in-flight Tool Operation
- **THEN** that child keeps the old exact generation and the old generation remains retained through terminal cleanup.

### Requirement: Typed Operation clients share one generated value contract

KSP SHALL generate a source-side OperationClient for every Operation in addition to its destination dispatcher. A Configuration Document used as an Operation request or result SHALL also satisfy the supported Operation DTO algebra and SHALL be defined by a shared contract module. Middleware SHALL NOT hand-code a second OperationValue codec.

#### Scenario: Destination returns the wrong DTO owner

- **WHEN** the encoded success value names another plugin or module owner
- **THEN** the generated client refuses it before repository create or update.
