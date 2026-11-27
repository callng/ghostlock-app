## ADDED Requirements

### Requirement: Extensions and services are typed trusted-plugin APIs

ExtensionArea SHALL provide ordered typed extension instances and ServiceContainer SHALL provide lazy scoped services. Trusted plugin calls SHALL not require a generic capability permission/value protocol.

#### Scenario: Provider obtains a tool service

- **WHEN** its dependency is resolved
- **THEN** ordinary typed lookup returns the declared implementation under the appropriate scope.

Public dynamic calls SHALL be generated projections of explicitly annotated typed RUN_SESSION services registered through `ghostlock.operationSurface`. Custom and ordinary plugin callers SHALL reach the same implementation; Host SHALL NOT infer public methods through runtime reflection or maintain a script-only service contract.

### Requirement: Primary operation and preparation calls are finite

Backend SHALL expose one primary public operation rather than a separate runtime entry. PreparationTool SHALL retain its finite execute/result contract. RunHost SHALL invoke the primary operation once, call each instantiated RunSessionStopHandler at most once during stop, cancel the operation coroutine and reverse-close services with no caller polling. Failures SHALL map to explicit plugin/run facts; process death SHALL not imply rollback.

#### Scenario: Run process dies after native entry

- **WHEN** the worker dies before returning a valid terminal result
- **THEN** Host reports process death and unknown external effect without claiming rollback.

### Requirement: Backend owns the typed run input

BackendUiSession SHALL build the typed run input from its state/provider/configuration/artifact choices. The primary request SHALL be a non-null PluginDto whose full PluginTypeId equals that input class. Host SHALL serialize, freeze and transport it without interpreting fields; the generated dispatcher SHALL receive that exact type.

#### Scenario: 43499 builds a run

- **WHEN** CPU is 4, attempts is 20 and a profile is selected
- **THEN** Backend constructs those values into its typed input and RunHost receives the same deserialized object.

### Requirement: Native remains plugin-owned

PluginPaths SHALL resolve only declared target-compatible native files beneath the trusted plugin install directory. Plugin Kotlin/JNA owns mapping/load/call/close; Host owns path/hash/ABI validation and process facts.

#### Scenario: Backend loads its declared library

- **WHEN** Backend Kotlin asks PluginPaths for a compatible logical native name
- **THEN** it receives that plugin's verified installed path and performs the JNA binding itself.

### Requirement: Public native functions use formal operations

Backend plugins SHALL expose NativeBinding or JNA-backed calls intended for cross-plugin use as formal operations. Custom SHALL invoke those operations through OperationRegistry, while raw JNA objects and pointers remain plugin-owned implementation state.

#### Scenario: Custom invokes an address write

- **WHEN** a Backend marks its JNA-backed write method as an operation
- **THEN** Custom invokes the generated dispatcher and the Backend implementation owns the native call and its lifecycle.

### Requirement: Operation calls use frozen run resources

RUN_SESSION SHALL provide RunResources for the selected execution domain and frozen configuration/artifact snapshots. Its check methods SHALL compare membership/type/digest without opening data. Generated dispatch SHALL validate all nested refs before resolving the provider service; operation services SHALL NOT receive Host-private storage objects or open arbitrary unfrozen refs.

#### Scenario: Script requests an unfrozen artifact

- **WHEN** an operation request references an artifact absent from the Custom snapshot
- **THEN** dispatch returns REFUSED with no external effect before constructing the provider service or invoking its method.

### Requirement: Configuration and artifact origins identify real producers

Configuration and artifact metadata SHALL identify package resources by exact plugin/module/resource and producing Importer or PreparationTool by exact extension reference. ArtifactRef SHALL remain an opaque Host record identity; its origin SHALL live in Host-owned record metadata rather than being copied into operation arguments. Plugin update or uninstall SHALL NOT silently rewrite an old exact origin.

#### Scenario: Two plugins declare the same tool id

- **WHEN** each tool publishes an output with the same local id
- **THEN** their origins remain distinct by plugin, module, point and extension id.

#### Scenario: A producer is uninstalled

- **WHEN** a record's exact producer is absent from the next PluginSet
- **THEN** Host keeps the record and payload under its normal lifecycle, marks producer-dependent availability false, and does not reassign the origin to a same-named extension.

### Requirement: Operation cancellation has no polling API

RequestStop SHALL cancel all operation child coroutines in that Custom run and use the existing RunHost stop path. OperationRegistry SHALL add no retry, queue, timeout or caller polling API; blocking native calls remain subject to process termination and unknown-effect reporting.

#### Scenario: Blocking JNA ignores cancellation

- **WHEN** cooperative cancellation cannot stop the native call
- **THEN** RunHost termination reports UNKNOWN effect and does not invoke the operation again.

### Requirement: Native allocation tokens are run-scoped

Plugin-defined owned-allocation tokens SHALL remain valid only in their creating RUN_SESSION/service instance. Explicit free SHALL be an operation; service close SHALL release remaining owned allocations and report cleanup without claiming rollback of arbitrary address writes.

#### Scenario: Custom leaves an owned allocation open

- **WHEN** the Custom run closes without calling its free operation
- **THEN** the provider service closes the allocation and reports the cleanup result before its native library owner closes.

### Requirement: Platform code loaders use sealed installed roots

Android SHALL load verified read-only DEX/JAR roots with `DexClassLoader`; Desktop SHALL use an isolated JVM class loader. Updates SHALL install new roots instead of overwriting loaded files.

#### Scenario: Android loads a multidex plugin

- **WHEN** all ordered code roots were verified and sealed read-only during installation
- **THEN** the Android adapter constructs the plugin loader from those installed roots without injecting code into Host classes.
