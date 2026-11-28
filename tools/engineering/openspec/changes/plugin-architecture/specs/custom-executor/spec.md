## ADDED Requirements

### Requirement: Custom is one executor extension

The `ghostlock.customExecutor` point SHALL resolve at most one active extension in a PluginSet. Lua/JavaScript/WebUI bundles SHALL be Artifact inputs, not plugins or component kinds.

#### Scenario: Selection is absent or ambiguous

- **WHEN** zero or multiple executors remain active
- **THEN** Custom is not ready and Host does not choose by install order.

Custom UI SHALL build one run draft containing script, execution identity, surface selection and configuration/artifact refs. `AllCompatible` SHALL freeze every compatible active surface; `Explicit` SHALL only reduce the frozen closure and SHALL NOT represent a permission grant. Host SHALL execute the draft through the same `PluginRunSession` and terminal lifecycle as Backend. The plugin-visible identities SHALL be platform-neutral `HOST` and Android-only `SHIZUKU_SHELL`; Android/Desktop target compatibility and Desktop local/child-JVM topology SHALL NOT create additional execution identities.

#### Scenario: Custom runs under Shizuku

- **WHEN** the selected script requests a shell-domain NativeMemory operation
- **THEN** the Android Shizuku RunHost materializes the Custom and selected surface-provider closure before the admitted Custom executor invokes selected public operations through `OperationRegistry`.

### Requirement: Custom calls the same public operations as plugins

The `ghostlock.operationSurface` point SHALL enumerate public operations generated from explicitly annotated typed interfaces. Every Backend SHALL contribute at least one surface. Custom SHALL call those same implementations through generated dynamic dispatchers; no `scriptVisible` flag or script-only implementation surface SHALL exist.

#### Scenario: Script writes an address

- **WHEN** a Backend surface explicitly exports a NativeMemory or JNA-backed address-write operation
- **THEN** Custom invokes it through OperationRegistry, the exporting plugin Kotlin/native performs the call and returns exact facts, and Host does not own the pointer or promise rollback.

### Requirement: Dynamic values preserve native identities exactly

Operation values SHALL represent signed, unsigned and decimal values canonically without JavaScript Number precision loss. Large files and streams SHALL use frozen Artifact references rather than raw dynamic values.

#### Scenario: JavaScript writes a 64-bit address

- **WHEN** a script passes an address above JavaScript's exact Number range
- **THEN** the tagged unsigned-decimal value reaches the typed ULong request exactly before the Backend calls JNA.

### Requirement: Operation outcomes preserve external effects

Typed and dynamic callers SHALL receive the same completed/refused/failed/cancelled/unknown outcome and external-effect state. Host SHALL NOT automatically retry an operation.

#### Scenario: Process dies after entering native code

- **WHEN** no valid plugin outcome returns after native entry
- **THEN** the call and enclosing Custom run report UNKNOWN effect without claiming rollback or retrying the write.

OperationRegistry SHALL record run-local invocation id, operation ref, terminal, effect and stable reason code without recording arguments or results. Host SHALL compose these facts with the Custom terminal and cleanup report.

#### Scenario: Concurrent calls finish out of order

- **WHEN** the second invocation completes first
- **THEN** both facts retain their original invocation ids and exact outcomes without exposing address or byte arguments.

### Requirement: WebUI uses the Custom-owned operation bridge

WebUI SHALL submit the same OperationCall through the Custom Executor message bridge. It SHALL NOT receive JVM reflection, service instances, JNA objects or Host-private paths.

#### Scenario: WebUI invokes an operation

- **WHEN** a valid tagged request references a frozen surface
- **THEN** Custom forwards it through OperationRegistry and returns the dynamic OperationOutcome.

### Requirement: Extractor catalogs bind exact public operations

Extractors SHALL publish content/algorithm catalogs whose entries carry complete surface/operation identities. Admission SHALL require each operation result type to match the declared configuration type.

#### Scenario: Script invokes an extractor algorithm

- **WHEN** Custom selects an algorithm from an Extractor's published content table
- **THEN** the catalog's exact surface/operation reference invokes the same typed algorithm implementation used by normal preparation and returns the declared typed result without an intermediate configuration file.
