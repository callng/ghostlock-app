## ADDED Requirements

### Requirement: Custom is a Consumer

Custom SHALL consume Lua, JavaScript or WebUI input through Consumer options or source input in the Host run page and normal run lifecycle. Multiple Custom implementations MAY exist as independently installed trusted plugins; Host SHALL not choose an ambiguous default by installation order.

#### Scenario: More than one Custom Consumer is installed

- **WHEN** the user opens Custom execution
- **THEN** Host presents explicit Consumer choices or a stable user selection rather than silently selecting one

### Requirement: Custom calls the same public operations as plugins

Custom SHALL enumerate admitted `ghostlock.operationSurface` contributions and invoke their generated dispatchers. It SHALL receive no script-only implementation, `scriptVisible` flag, arbitrary JVM reflection or Host-private native object.

#### Scenario: Plugin publishes a JNA-backed address write

- **WHEN** Custom invokes its OperationRef
- **THEN** the provider plugin owns the native call and lifecycle while Host routes typed values and preserves outcome uncertainty

### Requirement: Custom freezes its exact callable closure

`AllCompatible` SHALL freeze every compatible active surface for the selected execution domain. `Explicit` SHALL only reduce that closure and SHALL NOT represent a separate permission grant. Plugin-visible domains SHALL be platform-neutral `HOST` and Android-only `SHIZUKU_SHELL`.

#### Scenario: Plugin is installed during a Custom run

- **WHEN** the current closure has already been frozen
- **THEN** the new surface is available only to a later run

### Requirement: Custom preserves exact dynamic values and effects

Generated Operation types SHALL preserve signed/unsigned 64-bit values, bytes, nested DTOs and typed refs without floating-point coercion. Outcomes SHALL preserve completed/refused/failed/cancelled terminals and NONE/POSSIBLE/CONFIRMED/UNKNOWN effects; entered UNKNOWN effects SHALL not be retried or described as rolled back.

#### Scenario: Script calls an operation with ULong address

- **WHEN** the dynamic request is converted to the typed DTO
- **THEN** the exact unsigned value reaches the provider or conversion refuses before service entry

### Requirement: WebUI uses the Custom-owned operation bridge

WebUI SHALL submit the same OperationCall through its Custom Consumer bridge. It SHALL not receive service instances, JNA objects, filesystem paths or reflection handles.

#### Scenario: WebUI chains two operations

- **WHEN** it passes the first declared result into a compatible second request
- **THEN** both calls use OperationRegistry and normal generated type validation

### Requirement: Custom can inspect Extractor catalogs

Custom SHALL read the frozen ExtractionCatalog and invoke the exact OperationRef declared for a selected content/algorithm entry. Catalog access SHALL not implicitly persist a configuration.

#### Scenario: Custom invokes extraction directly

- **WHEN** the operation returns a Document value
- **THEN** no normal configuration record exists unless Custom explicitly calls the owning repository workflow
