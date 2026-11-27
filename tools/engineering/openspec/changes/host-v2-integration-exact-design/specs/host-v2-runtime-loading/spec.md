## ADDED Requirements

### Requirement: RunHost loads the frozen Backend primary operation

Host SHALL freeze Backend primary OperationRef/types, opaque typed input, materialized configuration/artifact snapshots and the exact resolved plugin/module dependency closure with identities, digests, roots and loader order. RunHost SHALL revalidate that closure and invoke the primary operation through the same registry used by Custom.

#### Scenario: Selected plugin updates before execute

- **WHEN** a newer installed version becomes selected after this run snapshot was created
- **THEN** RunHost still validates and loads the exact old dependency closure frozen for this run.

### Requirement: Execution domains receive readable immutable inputs

APP SHALL use pinned same-UID read-only roots; SHIZUKU_SHELL SHALL receive closure and input files as read-only PFDs and materialize a private digest-checked workspace; Desktop SHALL use pinned local roots or the same materialization interface.

#### Scenario: Shizuku cannot read app-private plugin paths

- **WHEN** Host starts a shell-domain run
- **THEN** RunHost receives PFD-backed files, rebuilds the exact closure in its workspace and never relies on direct app-private path access.

### Requirement: Plugin owns native and Host preserves facts

Plugin Kotlin/JNA SHALL use declared files beneath its run workspace. Host SHALL own transport/process/IPC/result combination and preserve unknown effect/cleanup on death or malformed result. Surviving runs SHALL close primary invocation, dispatchers, run/plugin services, loaders and workspace in reverse order.

#### Scenario: Native runtime returns malformed result

- **WHEN** plugin execution entered native code but IPC result validation fails
- **THEN** Host reports the malformed result and unknown external effect while preserving independently observed cleanup facts.

### Requirement: OperationRegistry routes only generated public operations

Host SHALL construct OperationRegistry from `ghostlock.operationSurface` contributions whose generated descriptor and dispatcher match the same RUN_SESSION typed service. Every Backend SHALL expose at least one surface. Custom SHALL receive this registry rather than a script-only binding API, and Host SHALL NOT discover private methods by runtime reflection.

#### Scenario: Custom calls an exported JNA method

- **WHEN** a selected Backend surface declares a JNA-backed address-write operation
- **THEN** OperationRegistry routes the dynamic values through the generated dispatcher to the same typed plugin service used by ordinary callers, while the plugin retains its JNA objects and native lifecycle.

### Requirement: Custom freezes all compatible or explicit surfaces

AllCompatible SHALL snapshot every active surface containing a chosen-domain operation; Explicit SHALL snapshot only named surfaces and reject a surface with no compatible operation. Neither selection mode SHALL alter plugin trust, and an active run SHALL never inject newly installed or unselected code.

#### Scenario: Plugin installs during a Custom run

- **WHEN** a new compatible operation provider becomes active in a later PluginSet
- **THEN** the current registry remains unchanged and the new surface is available only to a later run.

### Requirement: Operation failure preserves facts without retry

Host SHALL use the generated recursive request guard and side-effect-free RunResources membership checks to reject invalid conversion or unfrozen resources before provider service construction. After service entry, uncaught exception, cancellation uncertainty or process death SHALL preserve UNKNOWN external effect, independent cleanup facts and zero automatic retries.

#### Scenario: Address write returns no valid result

- **WHEN** the process dies after dispatcher entry
- **THEN** Host reports unknown effect and cleanup facts without rerunning the operation or claiming rollback.

### Requirement: Registry facts are minimal and Host-owned

OperationRegistry SHALL assign run-local invocation ids and retain operation ref, terminal, effect and stable reason code. It SHALL NOT retain request/result values; Host SHALL combine surviving facts with Custom and cleanup terminal facts.

#### Scenario: Custom passes a sensitive address

- **WHEN** the operation completes
- **THEN** the fact identifies the operation and outcome but does not contain the address or written bytes.
