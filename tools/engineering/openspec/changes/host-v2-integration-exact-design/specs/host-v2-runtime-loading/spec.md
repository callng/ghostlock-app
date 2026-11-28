## ADDED Requirements

### Requirement: RunHost loads the frozen Backend primary operation

Host SHALL freeze Backend primary OperationRef/types, opaque typed input, materialized configuration/artifact snapshots and the exact resolved plugin/module dependency closure with identities, digests, roots and loader order. RunHost SHALL revalidate that closure and invoke the primary operation through the same registry used by Custom.

#### Scenario: Selected plugin updates before execute

- **WHEN** a newer installed version becomes selected after this run snapshot was created
- **THEN** RunHost still validates and loads the exact old dependency closure frozen for this run.

### Requirement: Execution domains receive readable immutable inputs

`HOST` SHALL mean the current platform's default Host identity. Android SHALL map it to the existing App UID RunHost; Desktop SHALL choose local or child-JVM topology internally. `SHIZUKU_SHELL` SHALL be Android-only and SHALL receive closure/input files as read-only PFDs to materialize a private digest-checked workspace. Platform compatibility SHALL remain a module target concern, not an execution domain.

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

### Requirement: H5 freezes one exact in-process run snapshot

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
- **THEN** only the primary surface provider and its dependency closure become runtime roots; unrelated surface and caller-only UI/tool modules are not materialized unless required by that closure.

#### Scenario: UI session closes during freeze

- **WHEN** App requests a Backend run
- **THEN** PluginRunCoordinator holds one UI session operation lease across buildRunDraft, generated encoding and input snapshot acquisition, so the typed DTO's defining loader cannot close before encoding finishes.

### Requirement: H5 materializes one verified HOST workspace

The H5 HOST fixture SHALL use LocalRunMaterializer to revalidate every file before runtime construction and publish one immutable module/file table. Production Android App UID and SHIZUKU_SHELL materialization belong to H6's existing `IRunHost` AIDL/PFD adapters. Desktop product topology belongs to its platform Host and SHALL NOT create another execution domain.

#### Scenario: HOST fixture materializes a closure

- **WHEN** the HOST fixture receives a frozen closure
- **THEN** it verifies every module/file identity and constructs PluginRunRuntime without assuming Android Binder or Desktop child-process topology.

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

#### Scenario: Runtime fails after dispatcher entry

- **WHEN** no valid outcome returns after an invocation entered the dispatcher
- **THEN** Host retains facts already recorded by the session, marks the uncertain invocation/session UNKNOWN and does not replay it.

### Requirement: Run stop is cooperative and exact-once

PluginRunSession SHALL expose observable state, one terminal result, idempotent non-blocking stop and close. Stop SHALL prevent new invocations, cancel the active operation coroutine and call each instantiated RunSessionStopHandler at most once. Stop SHALL NOT imply rollback; terminal publication SHALL wait for physical cleanup.

#### Scenario: Stop races service construction

- **WHEN** stop wins before a RUN_SESSION service is published
- **THEN** that service is not constructed; any service already published receives at most one stop request and is later closed exactly once.

### Requirement: Terminal publication follows physical cleanup

PluginRunSession state SHALL progress from STARTING to RUNNING, optionally STOP_REQUESTED, then CLOSING and CLOSED. Terminal SHALL be a value, not an intermediate state. After every cleanup owner has been attempted, one linearization action SHALL publish the terminal with all cleanup facts and set CLOSED; `await()` and `close()` SHALL return only after that action.

#### Scenario: Cleanup fails after a completed primary operation

- **WHEN** the primary operation completes but a service or workspace close fails
- **THEN** the session remains CLOSING until remaining cleanup is attempted, then publishes one terminal containing the primary outcome and ordered cleanup failure facts as it becomes CLOSED.

### Requirement: H6 cross-process result reporting preserves values, facts and uncertainty

H6 SHALL map a completed success value and the typed PluginRunTerminal to the existing RunHost snapshot/callback boundary. The main Host SHALL retain only facts it actually received. Malformed result/type, shell process death or a missing terminal after entry SHALL produce UNKNOWN without replay; H5 SHALL NOT add acknowledgement sequencing to local execution.

#### Scenario: Shell dies after one delivered fact

- **WHEN** Host received fact 1 but the shell process dies during invocation 2 before terminal publication
- **THEN** Host retains fact 1, marks the in-flight result uncertain and does not infer or retry invocation 2 from the missing event.

### Requirement: H6 reuses the existing Android RunHost lifecycle

H6 SHALL map `HOST` and `SHIZUKU_SHELL` to the existing App UID and Shizuku `IRunHost` lifecycle (`setCallback`, `prepare`, `start`, callback/snapshot, `cancel`, `requestClose`, `destroy`). It SHALL replace the `prepare` payload with typed v2 metadata plus required read-only PFDs and preserve no-retry and UNKNOWN-after-entry semantics.

#### Scenario: Shizuku receives a v2 run

- **WHEN** H6 prepares a shell run
- **THEN** the existing Binder endpoint receives exact metadata and PFDs, copies and verifies them into a private workspace, then invokes the same PluginRunRuntime used by H5 local fixtures.

### Requirement: Carrier topology remains platform-private

H5 SHALL NOT define a universal RunTransport. Desktop SHALL request only `HOST`; its platform Host MAY execute locally or use a child JVM without changing plugin API values. Android carrier details SHALL remain inside the H6 `IRunHost` adapters.

#### Scenario: Desktop changes its carrier

- **WHEN** Desktop Host changes from local execution to a child JVM
- **THEN** plugin annotations, manifests, operation descriptors and requests remain `HOST` and require no compatibility branch.

#### Scenario: Local H5 HOST fixture starts

- **WHEN** the H5 HOST fixture executes in the test process
- **THEN** Host transfers the FrozenRunSnapshot directly to PluginRunSession without claiming that Android App UID/Shizuku IPC or Desktop product wiring has passed.

### Requirement: H5 local execution accepts only HOST

H5 local start and Preparation child execution SHALL accept only `HOST`. A `SHIZUKU_SHELL` request SHALL report route unavailable before materialization, service construction or operation entry and SHALL NOT fall back to Host-process execution.

#### Scenario: H5 receives a shell-only child request

- **WHEN** a Preparation tool requests a `SHIZUKU_SHELL` child operation before H6 is installed
- **THEN** the H5 local route returns a pre-entry route-unavailable result, constructs no child service or native binding and does not execute the operation under `HOST`.

### Requirement: H5 remains a fixture before the H6 atomic cutover

H5 SHALL deliver the final in-process snapshot/local-materializer/runtime components and one executable HOST fixture. It SHALL NOT activate a second Android production route or extend the v1 Diagnose request with transitional v2 fields. H6 SHALL adapt the existing `IRunHost` AIDL/PFD path and delete v1 in one cutover batch.

#### Scenario: H5 gates pass

- **WHEN** the H5 HOST fixture executes a frozen Backend operation successfully
- **THEN** that proves the v2 in-process runtime only; Android production, App UID/Shizuku IPC, AVD, Binder/PFD and device claims remain NOT_RUN until H6, and Desktop product wiring remains NOT_RUN.

### Requirement: H5 separates platform target from execution identity

H5 SHALL first replace the unpublished `APP` and `DESKTOP_CHILD` API/manifest/KSP/admission/test values with `HOST`, retain `SHIZUKU_SHELL`, and SHALL NOT retain aliases or compatibility branches. Gradle source targets SHALL remain Android and Desktop JVM. Manifest platforms SHALL remain ANDROID, DESKTOP_LINUX, DESKTOP_MACOS, DESKTOP_WINDOWS and UNIVERSAL: `HOST` is compatible with all five, while `SHIZUKU_SHELL` is compatible only with ANDROID.

#### Scenario: One operation supports the default Host identity

- **WHEN** a plugin operation declares `HOST`
- **THEN** its source annotation, generated manifest, admitted descriptor and runtime value remain identical on compatible Android and Desktop targets, while each platform Host chooses its own carrier topology.

#### Scenario: Desktop module requests the Android-only shell identity

- **WHEN** a Desktop-targeted module declares `SHIZUKU_SHELL`
- **THEN** module admission rejects the incompatible target/domain pair before any service, materializer or operation is constructed.

#### Scenario: Universal module uses the default Host identity

- **WHEN** a UNIVERSAL-targeted module declares `HOST`
- **THEN** module admission accepts that target/domain pair and each compatible platform Host keeps its carrier topology private.

#### Scenario: Universal module requests the Android-only shell identity

- **WHEN** a UNIVERSAL-targeted module declares `SHIZUKU_SHELL`
- **THEN** module admission rejects the pair before any service, materializer or operation is constructed.
