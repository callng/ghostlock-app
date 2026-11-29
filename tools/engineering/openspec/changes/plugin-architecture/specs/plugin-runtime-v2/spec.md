## ADDED Requirements

### Requirement: ExtensionArea and ServiceContainer are the standard call path

Host/plugins SHALL declare extension points, extensions and scoped services in descriptors. ExtensionArea SHALL handle discovery/order/lazy instantiation; ServiceContainer SHALL handle typed lookup/scope/lifecycle. Trusted plugins SHALL NOT require a parallel generic capability-permission runtime.

#### Scenario: Middleware calls a Tool

- **WHEN** its required dependency and target are satisfied
- **THEN** it resolves the typed extension/service through the ordinary container and invokes its finite API

### Requirement: Runtime business roles are Tool Middleware and Consumer

Tool, Middleware and Consumer SHALL be the only business roles. Operation, UI, native, resource, persistent state and configuration repository SHALL remain contributions rather than extra mutually exclusive plugin kinds.

#### Scenario: Extractor distribution includes a user-facing task

- **WHEN** the Tool itself has no UI
- **THEN** the distribution exposes any import/request/export flow through Provider source or Consumer options contributions

### Requirement: Public operations project normal typed services

Host SHALL register generated `ghostlock.operationSurface` descriptors/dispatchers against the same RUN_SESSION typed services used by ordinary callers. Consumer and Tool functions promised to other plugins or Custom SHALL be explicitly published; private helpers SHALL not be discovered by reflection.

#### Scenario: Typed and dynamic callers invoke one method

- **WHEN** a dependent plugin calls the typed interface and Custom calls the matching OperationRef
- **THEN** both reach the same scoped service implementation and declared result semantics

### Requirement: Attack run freezes complete product input

Host SHALL freeze the root Operation's one typed request `Q` and its generated collector refs, authoritative configuration/artifact file snapshots, Host Payload/Finish, exact plugin/module closure, loader order, file digests, locale and execution domain. Install/update/disable SHALL affect a later PluginSet, not mutate an active run.

#### Scenario: Plugin updates during attack

- **WHEN** a newer version becomes selected
- **THEN** the active run retains its exact old closure and immutable inputs

### Requirement: Attack Operation is public but not the product terminal

An attack Consumer SHALL publish its root attack Operation so ordinary callers and Custom can invoke the same implementation. The attack coordinator SHALL additionally execute Host-frozen Payload/Finish at the root execution point, and product success SHALL include surviving product facts and cleanup.

#### Scenario: Root Operation completes but Finish fails

- **WHEN** no legal product terminal survives
- **THEN** Host does not report success from the Operation outcome alone

### Requirement: RunTransport carries only control flow

RunTransport SHALL carry cancellation/termination, correlated typed decisions, necessary phase/progress and one terminal. It SHALL not duplicate configuration/artifact bytes or logs.

#### Scenario: Worker asks whether to continue retrying

- **WHEN** the owning UI is unavailable or the response deadline ends
- **THEN** the frozen conservative fallback resolves the request without an infinite wait

### Requirement: Plugin owns native execution

Host SHALL provide a declared native path inside the verified run workspace. Plugin Kotlin/JNA SHALL own mapping/load/call/close. Public NativeBinding/JNA-backed methods SHALL be formal Operations; Host SHALL not expose or retain JNA objects or pointers.

#### Scenario: Custom requests an address write

- **WHEN** the plugin has explicitly published that Operation
- **THEN** the provider plugin performs it under the normal RUN_SESSION lifecycle

### Requirement: Unknown attack effects are never retried automatically

Host SHALL persist RunAttempt STARTED before dangerous entry and SHALL record a surviving legal terminal only after required cleanup. Missing terminal, process death or reboot SHALL become `ABRUPT_END_UNKNOWN` without automatic replay or inferred configuration validity.

#### Scenario: Device panics after native entry

- **WHEN** no legal terminal survives restart
- **THEN** Host keeps the configuration unchanged and records only the unknown attempt

### Requirement: Single root request is the run input authority

Host SHALL collect completed Load Configuration inputs by generated request-slot identity. The Consumer assembler SHALL combine them with options into `Q`, the sole run-ref authority. Provider production/extraction/download SHALL finish before Run; Run SHALL only assemble, validate and freeze completed inputs, never invoke a Provider. Host SHALL NOT duplicate refs in launch lists. The worker SHALL hydrate annotated Documents before the single-parameter root call.

#### Scenario: 43499 profile run

- **WHEN** Host freezes a valid 43499 `Q` with a profile ConfigurationRef
- **THEN** the worker validates exact owner/type/digest, predecodes the Document and calls `method(request)` with that hydrated `Q`.
