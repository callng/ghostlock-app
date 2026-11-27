## ADDED Requirements

### Requirement: ExtensionArea and ServiceContainer are the standard call path

Host/plugins SHALL declare extension points, extensions and scoped services in descriptors. ExtensionArea SHALL handle discovery/order/lazy instantiation; ServiceContainer SHALL handle typed lookup/scope/lifecycle. A separate generic capability-permission runtime SHALL NOT be required for trusted plugins.

#### Scenario: Provider calls extractor

- **WHEN** its plugin/module dependency is satisfied
- **THEN** it obtains the typed tool extension/service through the ordinary container and invokes its finite API.

### Requirement: Operation surfaces project normal typed services

Host SHALL register build-generated `ghostlock.operationSurface` extensions and validate their descriptors/dispatchers against the same RUN_SESSION typed services used by ordinary plugin callers. Each Backend SHALL expose at least one surface, and Custom SHALL receive an OperationRegistry over selected surfaces rather than a separate script-binding API.

#### Scenario: Typed and dynamic callers invoke one Backend method

- **WHEN** a dependent Kotlin plugin calls the typed interface and Custom calls the corresponding operation id
- **THEN** both invocations reach the same scoped service implementation and observe the same declared result semantics.

### Requirement: Backend run uses a run-specific snapshot

Backend UI SHALL build an opaque typed run input from its state/provider/configuration/artifact choices. Host SHALL freeze that input plus the active PluginSet's exact resolved plugin/module closure, loader order, file digests, materialized configuration/artifact snapshots and execution domain for one BackendRun. Install/update/disable SHALL affect a later PluginSet, not mutate an active run.

#### Scenario: Plugin updates during attack

- **WHEN** a new version is installed
- **THEN** the active run retains its frozen old dependency closure and inputs; the update becomes active only after reload/restart.

### Requirement: Backend primary operation is the only attack entry

The Backend bean SHALL identify a primary public operation. Normal Host Run and Custom SHALL invoke that same RUN_SESSION service through OperationRegistry; a separate plugin-defined BackendRuntimeEntry SHALL NOT exist.

#### Scenario: Host and Custom run the full attack

- **WHEN** each supplies the primary operation request in equivalent snapshots
- **THEN** both dispatch to the same Backend service implementation and Flow orchestration.

### Requirement: Plugin owns native execution

Host SHALL provide the trusted plugin's declared native path inside the verified run workspace. Plugin Kotlin/JNA SHALL own mapping/load/call/close, while Host owns transport/process/IPC and factual terminal reporting.

NativeBinding and JNA-backed methods selected by the Backend as public SHALL be declared operations and directly callable by Custom through OperationRegistry; Host SHALL NOT expose or retain the underlying JNA object or pointer.

#### Scenario: Runtime loads its library

- **WHEN** backend requests its declared library path
- **THEN** it receives a path inside its verified run workspace and Host does not bind symbols or retain native pointers.
