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
