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

### Requirement: H5 freezes one exact wire-neutral run snapshot

Before constructing any RUN_SESSION service, Host SHALL use the surface module's generated and declared OperationRequestEncoder to produce an EncodedOperationRequest. Its refs SHALL equal the draft-declared sets. Host SHALL freeze those payloads and a dependency-first module closure into canonical values and immutable files, never plugin objects, live managers or source paths.

#### Scenario: Request encoder identity drifts

- **WHEN** the declared encoder is not owned by the surface module, has the wrong descriptor or accepts the wrong DTO class
- **THEN** runtime admission or snapshot creation rejects it before any RUN_SESSION service construction.

#### Scenario: Draft omits one nested configuration reference

- **WHEN** the generated OperationValue contains a ConfigurationRef that is absent from the draft's declared configuration list
- **THEN** snapshot creation fails before transport, service construction or native entry and releases every snapshot already acquired.

#### Scenario: Selected plugin changes after freeze

- **WHEN** selection or PluginSet reload changes after a FrozenRunSnapshot has retained its exact installed directories
- **THEN** the active run materializes and executes only the frozen identities, module order and file digests.

#### Scenario: Backend declares unrelated public surfaces

- **WHEN** a normal Backend run targets its primary operation
- **THEN** only the primary surface provider and its dependency closure become worker roots; unrelated surface and caller-only UI/tool modules are not materialized unless required by that closure.

#### Scenario: UI session closes during freeze

- **WHEN** App requests a Backend run
- **THEN** PluginRunCoordinator holds one UI session operation lease across buildRunDraft, generated encoding and input snapshot acquisition, so the typed DTO's defining loader cannot close before encoding finishes.

### Requirement: H5 materializers share one verified workspace contract

APP, SHIZUKU_SHELL and DESKTOP_CHILD SHALL implement one RunMaterializer contract and revalidate every file before runtime construction. APP MAY use retained read-only roots; shell SHALL copy opaque read-only handles into private staging; Desktop MAY use retained roots or the copy path. Every route SHALL publish the same module/file identities, independent of transport paths or descriptor numbers.

#### Scenario: Shell cannot read the app store

- **WHEN** the shell fixture receives a complete snapshot through file handles
- **THEN** it materializes and verifies the run without reading any app-private source path, closes transferred handles and owns the resulting workspace independently.

#### Scenario: One copied file changes

- **WHEN** size or SHA-256 differs during workspace materialization
- **THEN** the materializer deletes staging, closes all remaining handles and returns a pre-entry failure without constructing a module loader.

#### Scenario: Materializer takes ownership

- **WHEN** all plugin and input files have been verified into a MaterializedRunWorkspace
- **THEN** source DataRuntime snapshots and any no-longer-needed installed-directory retention are released, and the run survives source runtime reload using only its workspace owners.

#### Scenario: Included module has dynamically accessed resources

- **WHEN** Host freezes a module closure
- **THEN** it includes the union of every included module's declared code root, native, resource and i18n path plus the exact manifests; it does not guess runtime access or include unrelated modules' files.

### Requirement: One independent PluginRunRuntime owns one run session

Destination SHALL re-read its local manifests, repeat semantic admission and rebuild only the frozen closure. It SHALL open module loaders, contexts, service runtime, ExtensionArea, bound views, operation admission, RUN_SESSION scope, RunResources, dispatchers and Registry in that order. It SHALL receive no source reflection object. Cleanup SHALL close dispatchers, RUN scope, extensions, service runtime roots, loaders and workspace while preserving every failure.

#### Scenario: UI PluginSet reloads during execution

- **WHEN** the source PluginRuntimeSet closes after the run snapshot has transferred its retained closure
- **THEN** the independent PluginRunRuntime continues with no shared plugin service or ClassLoader instance and closes its own owners at terminal.

#### Scenario: Run service resolves a root-scoped service

- **WHEN** a destination RUN_SESSION service lazily resolves a HOST or PLUGIN service
- **THEN** that root instance belongs only to the destination PluginRunRuntime and service-runtime cleanup closes it before module loaders and workspace, even when another close step fails.

#### Scenario: Source and destination use different class loaders

- **WHEN** source encoding completes and destination reconstructs the same frozen closure
- **THEN** destination obtains its own admitted encoder/dispatcher/service classes and constructors from its local module loaders and compares descriptor values, never casting or invoking a source Class, Constructor or instance.

### Requirement: PluginPaths resolves only verified module native declarations

Only a materialized run context SHALL provide PluginPaths. `nativeLibrary(logicalName)` SHALL resolve exactly one native declaration owned by the requesting module beneath the verified run workspace. Host SHALL NOT load or bind the library itself.

#### Scenario: Backend requests another module's native library

- **WHEN** plugin code asks for a logical name not declared by its own module
- **THEN** resolution fails before returning a path and no Host native load occurs.

### Requirement: H5 OperationRegistry constructs services lazily and invokes once

OperationRegistry SHALL reject unknown/domain-incompatible operations or recursive request/ref guard failures before dispatcher/service construction. For an admitted call it SHALL lazily construct the generated dispatcher and exact RUN_SESSION service, assign one monotonic invocation id, invoke exactly once and publish one minimal OperationFact. It SHALL never retry an entered call.

#### Scenario: Request guard rejects a stale artifact

- **WHEN** an ArtifactRef has a mismatched digest in RunResources
- **THEN** Registry returns Refused with NONE effect without constructing the target service or entering plugin/native code.

#### Scenario: Worker dies after dispatcher entry

- **WHEN** no valid outcome returns after an invocation entered the dispatcher
- **THEN** Host retains already acknowledged facts, marks the uncertain invocation/session UNKNOWN and does not replay it.

### Requirement: Run stop is cooperative and exact-once

PluginRunSession SHALL expose observable state, one terminal result, idempotent non-blocking stop and close. Stop SHALL prevent new invocations, cancel the active operation coroutine and call each instantiated RunSessionStopHandler at most once. Stop SHALL NOT imply rollback; terminal publication SHALL wait for physical cleanup.

#### Scenario: Stop races service construction

- **WHEN** stop wins before a RUN_SESSION service is published
- **THEN** that service is not constructed; any service already published receives at most one stop request and is later closed exactly once.

### Requirement: Result transport preserves values, facts and uncertainty

Worker SHALL encode a completed success value with the canonical OperationValue codec and its size/digest. Operation facts SHALL use a monotonic event sequence; Host SHALL retain only its acknowledged continuous prefix until a terminal validates the full sequence. Malformed result/type/digest, worker death or a missing terminal after entry SHALL produce UNKNOWN without replay, while cleanup still runs.

#### Scenario: Worker dies after one acknowledged fact

- **WHEN** Host acknowledged fact 1 but the worker dies during invocation 2 before terminal publication
- **THEN** Host retains fact 1, marks the in-flight result uncertain and does not infer or retry invocation 2 from the missing event.

### Requirement: H5 defines one final source-worker transport protocol

RunTransport SHALL atomically accept or reject snapshot/handle ownership, publish ready, require an entered acknowledgement before each dispatcher call, sequence/ack minimal facts, accept idempotent non-blocking stop, publish at most one post-cleanup terminal and distinguish source close from worker/channel death. Accepted runs SHALL never restart automatically. Every H5 domain fixture SHALL implement this port; H6 SHALL only map it to Android IPC/PFD.

#### Scenario: Stop handler blocks

- **WHEN** source sends stop after service publication and the plugin stop handler blocks or throws
- **THEN** the source call returns after enqueue, worker invokes that handler at most once off the caller thread, and terminal waits for handler completion or worker death reports uncertainty without retry.

#### Scenario: Start is rejected before ownership transfer

- **WHEN** transport rejects snapshot metadata before accepting the run
- **THEN** source still owns and closes every snapshot/file handle and no ready, service entry or automatic restart occurs.

### Requirement: H5 remains a fixture before the H6 atomic cutover

H5 SHALL deliver the final wire-neutral snapshot/materializer/runtime components and executable APP, SHIZUKU_SHELL and DESKTOP_CHILD fixtures. It SHALL NOT activate a second Android production route or extend the v1 Diagnose request with transitional v2 fields. H6 SHALL replace the Android transport adapter and delete v1 in one cutover batch.

#### Scenario: H5 gates pass

- **WHEN** all three H5 domain fixtures execute the same frozen Backend operation successfully
- **THEN** that proves the v2 runtime fixture only; production, AVD, Binder/PFD and device claims remain NOT_RUN until H6.
