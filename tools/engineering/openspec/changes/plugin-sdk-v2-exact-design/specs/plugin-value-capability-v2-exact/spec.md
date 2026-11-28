## ADDED Requirements

### Requirement: Configuration bytes are the content authority

Each configuration type owner SHALL contribute one repository implementation that owns CRUD semantics, persistence strategy, bytes-to-Document and Document-to-bytes conversion, validation, import/export, structured editing/forking and metadata projection. Host SHALL provide controlled file, metadata-catalog transaction, picker, staging and atomic-commit primitives without interpreting the configuration fields.

#### Scenario: Middleware produces a complete Document

- **WHEN** Middleware returns a statically valid configuration Document
- **THEN** its type owner's repository serializes and atomically commits authoritative file bytes before returning a selectable reference

### Requirement: Package and Host-owned configurations share one catalog

Package-backed resources, user imports, Middleware outputs and edited forks SHALL appear in one typed query view. Package bytes SHALL remain in the retained read-only plugin installation; Host-owned bytes SHALL reside in controlled user storage. Editing a package-backed record SHALL fork a Host-owned revision.

#### Scenario: Data-only package is uninstalled

- **WHEN** its selected package-backed record becomes unavailable
- **THEN** the catalog preserves explicit missing selection and all Host-owned imports, extracted results and forks without silent replacement

### Requirement: AUTO prepares only when no exact candidate exists

`AUTO` SHALL first consider compatible verified/preferred records for the exact target fingerprint. Only when none exists SHALL it invoke compatible Middleware/Tool preparation.

#### Scenario: AUTO extraction has warnings or is incomplete

- **WHEN** preparation returns a complete result with warnings, a recoverable partial or total failure
- **THEN** warnings require confirmation, partial is saved only as an attack-ineligible draft, and total failure creates no normal record

### Requirement: PINNED never silently replaces its reference

`PINNED` SHALL resolve only its exact fixed reference and SHALL block when it is unavailable.

#### Scenario: Pinned record is removed

- **WHEN** a run references a missing PINNED configuration
- **THEN** preparation stops before attack entry and does not select another record

### Requirement: Attack attempts do not rewrite configuration truth speculatively

Host SHALL persist a RunAttempt as STARTED before dangerous entry. A surviving legal terminal MAY update last-known-success/preferred only for the same exact target fingerprint. Panic, reboot or missing terminal SHALL become `ABRUPT_END_UNKNOWN` and SHALL NOT mark a configuration invalid or permanently verified.

#### Scenario: Device panics during attack

- **WHEN** startup finds a STARTED attempt without a durable legal terminal
- **THEN** it records unknown abrupt end while keeping the referenced configuration editable, exportable and otherwise unchanged

### Requirement: Plugins publish one formal operation surface

`ghostlock.operationSurface` SHALL contain build-generated descriptors and dispatchers for explicitly annotated typed interfaces. Tool, Middleware, Consumer and Custom callers SHALL reach the same RUN_SESSION implementation; no script-only implementation, reflection-discovered method or duplicate script binding SHALL exist.

#### Scenario: Custom calls a published JNA-backed method

- **WHEN** a plugin explicitly publishes its address-write operation
- **THEN** typed callers and Custom reach the same plugin-owned implementation while Host owns neither JNA objects nor pointers

### Requirement: Operation identity and types retain plugin ownership

Surface identity SHALL include declaring plugin id and local surface id; calls SHALL carry a complete OperationRef. Operation DTO identity SHALL include defining plugin id, module id and class name. Build and admission SHALL reject unsupported signatures, incompatible domains, ambiguous owners or serializers from another loader.

#### Scenario: Two plugins contain the same DTO class name

- **WHEN** both declare `com.example.Profile`
- **THEN** their plugin/module owners keep the operation types distinct

### Requirement: Extractor publishes content and algorithm metadata

An Extractor Tool SHALL publish one ExtractionCatalog listing stable content ids, input/output configuration types, algorithm ids and the complete surface/operation identity for every algorithm. Admission SHALL verify descriptor ownership and type compatibility; normal Middleware and Custom SHALL invoke the same operation implementation under their own run sessions.

#### Scenario: Custom invokes one extraction algorithm

- **WHEN** it selects an admitted catalog entry
- **THEN** OperationRegistry invokes that exact operation without name guessing or a second script implementation

### Requirement: Custom uses the normal Consumer run lifecycle

Custom SHALL be a Consumer that accepts Lua, JavaScript or WebUI input and invokes only formally published operations. `AllCompatible` SHALL freeze all compatible surfaces in the selected domain; `Explicit` SHALL narrow the closure, not create a separate permission system. Dynamic dispatch and typed calls SHALL enforce the same domain and frozen-resource membership.

#### Scenario: Custom selects a shell-only operation under HOST

- **WHEN** dispatch checks the operation domain
- **THEN** it refuses before provider service or native entry

### Requirement: Revised value contracts gate production integration

The implemented H4 Host-owned typed-JSON manager, Preparation direct-value publication and old Backend/Extractor/Custom role contracts SHALL remain migration facts only. Production integration SHALL atomically replace callers with the approved repository, Tool/Middleware/Consumer and Operation contracts.

#### Scenario: H6 needs a persisted configuration

- **WHEN** H6 constructs a production request
- **THEN** it is blocked until this replacement receives exact design, critic closure and user approval
