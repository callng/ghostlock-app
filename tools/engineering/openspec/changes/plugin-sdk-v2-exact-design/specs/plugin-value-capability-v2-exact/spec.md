## ADDED Requirements

### Requirement: Configuration bytes are the content authority

Each configuration type owner SHALL contribute one repository implementation that owns CRUD semantics, persistence strategy, bytes-to-Document and Document-to-bytes conversion, validation, import/export, structured editing/forking and metadata projection. Host SHALL provide controlled file, metadata-catalog transaction, picker, staging and atomic-commit primitives without interpreting the configuration fields.

#### Scenario: Provider produces a complete Document

- **WHEN** Provider returns a statically valid configuration Document
- **THEN** its type owner's repository serializes and atomically commits authoritative file bytes before returning a selectable reference

### Requirement: Document needs only a type marker

Configuration Document SHALL implement `ConfigurationDocument` or a later semantically equivalent marker annotation. Host SHALL NOT require Java serialization, reflective field scanning, a generated serializer or a separate `StorageCodec<T>`; conversion is repository implementation logic.

#### Scenario: Repository uses a custom parser

- **WHEN** it reads an authoritative revision
- **THEN** it may construct a fresh Document with its own parser while Host observes only the ref, bytes transaction and common envelope.

### Requirement: Repository owns all semantic data operations

The type repository SHALL implement create/read/update/delete, import/export, bytes conversion, validation, structured fork/edit and selection. Host storage primitives SHALL only enforce namespaced paths, immutable bytes, staging, digest, revision CAS, metadata transaction, atomic publish and corruption isolation.

#### Scenario: Repository performs an edit

- **WHEN** an editor saves a typed Document
- **THEN** its type repository validates and encodes it while Host handles only physical bytes and common catalog fields.

### Requirement: Configuration stage consumes its own bytes

`ConfigurationStorage.stage(typeId)` SHALL return one writable stage whose commit consumes its staged bytes and atomically publishes the common envelope and opaque repository metadata. The stage SHALL be single-use; close SHALL discard uncommitted bytes. `FrozenConfigurationSnapshot` remains a read/run value, never staged publication input.

#### Scenario: Stage is abandoned

- **WHEN** repository validation rejects bytes before commit
- **THEN** closing its stage discards those bytes without changing the catalog.

### Requirement: Configuration publication carries one complete envelope

Publication SHALL atomically carry create or exact previous ref, display name, exact target, READY/DRAFT state, origin, availability, verification and repository metadata. Host SHALL assign id, next revision, digest and timestamps. Preferred SHALL remain the separate per-type/exact-target selection CAS projection.

#### Scenario: Record is published and later preferred

- **WHEN** repository commits a READY record and then calls `setPreferred` with the expected selection revision
- **THEN** record publication is atomic and the separate selection CAS can point only to that published, matching ref; a stale selection revision changes no preference.

#### Scenario: Provider result has warnings or is partial

- **WHEN** 43499 Provider returns a complete Document with warnings, or an allowed recoverable partial Document
- **THEN** Host asks for confirmation of Provider Complete warnings before repository create; rejection publishes nothing. On confirmation, the repository independently validates and may publish READY for complete or DRAFT for allowed partial with Provider origin and exact target. `VERIFIED` is reserved for the type owner existing validation explicitly proving this immutable content valid for that exact target; warning confirmation, Provider Complete, and attack RunAttempt outcomes are not proof. Otherwise READY stays UNVERIFIED; Partial is always DRAFT/UNVERIFIED. Repository validation rejection is never bypassed by warning confirmation.

#### Scenario: User imports exact bytes

- **WHEN** the Host picker supplies an unchanged input file to the type repository
- **THEN** repository validation and import write those exact bytes into a stage and publish UserImport origin with one common envelope; an error leaves no selectable record.

#### Scenario: Provider attribution is supplied by the Host coordinator

- **WHEN** the 43499 source coordinator commits a Provider result for the exact source session and target it opened
- **THEN** it supplies that session's exact contribution identity as origin and the selected target/state in the repository request; the type-owner repository determines verification using its existing validation and forwards the values into the same `ConfigurationPublication`. `ConfigurationRepositoryContext.identity` remains the type-owner identity, and a Provider cannot replace or self-assert its origin.

#### Scenario: User-created and imported verification defaults

- **WHEN** a user creates a configuration or imports accepted exact bytes
- **THEN** the Host attributes `UserCreated` or `UserImport`; repository publishes `UNVERIFIED` because successful parsing alone does not claim target verification.

#### Scenario: Update preserves origin and invalidates stale verification

- **WHEN** a user updates an existing record
- **THEN** its exact prior origin, target and state are preserved unless an explicit validated state/target change is requested; a bytes or exact-target change publishes `UNVERIFIED`, while a display-name-only update preserves verification. DRAFT cannot be implicitly promoted by an API default. A stale revision returns conflict and changes no bytes, origin, verification or preference.

#### Scenario: Fork retains source verification only for an exact copy

- **WHEN** a user forks a record without changing its bytes or exact target
- **THEN** the new record is attributed as `UserFork(previous record id)` and inherits that revision's verification; any later bytes or target change resets verification to `UNVERIFIED`.

#### Scenario: Publication fails after bytes are staged

- **WHEN** bytes staging or the catalog transaction fails before completion
- **THEN** neither bytes nor envelope becomes selectable, orphan bytes are reclaimed, and repository reports Failed.

#### Scenario: Update loses a revision race

- **WHEN** the expected revision is stale
- **THEN** repository returns RevisionConflict and Host publishes neither bytes nor metadata.

### Requirement: Provider artifact ingest has one physical owner

Host `ArtifactManager` SHALL offer streaming ingest of Provider `ReadablePayload`, kind, display name and media type. The manager SHALL close its reader and atomically publish immutable bytes plus catalog metadata or publish nothing and reclaim staging. Provider SHALL not receive `ArtifactManager` or publish its own ref.

#### Scenario: Artifact copy fails

- **WHEN** the payload reader or catalog commit fails during ingest
- **THEN** manager closes the reader, reclaims staging and publishes no ArtifactRef.

### Requirement: Source coordinator owns artifact ingest timing

Host SHALL call ingest only after result and warning acceptance, check exact slot kind, and hold source generation, payload and session until ingest returns. Partial Artifact SHALL never yield a selectable ref.

#### Scenario: Artifact warning is rejected

- **WHEN** a Provider artifact has unaccepted warnings or mismatches the generated slot kind
- **THEN** Host skips ingest and retains the previous slot selection.

#### Scenario: Future Artifact Provider or external 43284 KO

- **WHEN** a separately approved source produces a matching Artifact for a generated slot
- **THEN** Host obtains an ArtifactRef only after ingest succeeds, stores it under that slot, and Run freezes that exact ref; a read or commit failure retains any previous slot choice and yields no new ref.

### Requirement: Frozen runs reuse repository decoding

RunResources SHALL freeze authoritative configuration bytes and validate type, revision and digest. The same repository contribution factory SHALL create a narrow RUN_SESSION decoder in the destination PluginSet. Its context SHALL contain only exact identity, run PluginContext, logs/native paths and frozen snapshots, never live catalog, picker, CRUD, storage path or a main-process repository object.

#### Scenario: Operation reads its configuration

- **WHEN** the ref, decoder and Document class match the frozen snapshot
- **THEN** the Operation receives a normal typed Document produced by plugin decoder code; mismatch or decode failure is refused before Operation service/native construction.

### Requirement: Frozen decode precedes Operation service construction

RUN_SESSION admission SHALL eagerly decode every generated-guard ConfigurationRef into a run-owned cache before constructing Operation services. RunResources object access SHALL return that cached Document. Host SHALL neither deserialize plugin fields nor query the live catalog.

#### Scenario: Frozen bytes fail plugin validation

- **WHEN** the destination decoder rejects the snapshot
- **THEN** the run fails before constructing the Operation service or entering native code.

### Requirement: Run decoder lifecycle is destination-owned

The destination SHALL construct the decoder in its own module loader, keep it for one RUN_SESSION, close Operation services/dispatchers before the decoder, and aggregate decoder close failure as UNKNOWN while continuing cleanup. Normal repository and run decoder SHALL be projections of one manifest contribution and SHALL pass the same bytes-to-Document round-trip contract.

#### Scenario: Decoder uses plugin native code

- **WHEN** it requests a native library
- **THEN** it receives only the run module's verified PluginPaths and Host owns neither symbols nor pointers.

### Requirement: Package and Host-owned configurations share one catalog

Package-backed resources, user imports, Provider outputs and edited forks SHALL appear in one typed query view. Package bytes SHALL remain in the retained read-only plugin installation; Host-owned bytes SHALL reside in controlled user storage. Editing a package-backed record SHALL fork a Host-owned revision.

#### Scenario: Data-only package is uninstalled

- **WHEN** its selected package-backed record becomes unavailable
- **THEN** the catalog preserves explicit missing selection and all Host-owned imports, extracted results and forks without silent replacement

### Requirement: 43499 AUTO selects an exact candidate before offering source Providers

For the 43499 Consumer's `AUTO` selection, it SHALL first consider compatible verified/preferred records for the exact target fingerprint. With no candidate, Host SHALL offer compatible source Providers. The SDK SHALL NOT impose preparation on every Consumer.

#### Scenario: AUTO extraction has warnings or is incomplete

- **WHEN** preparation returns a complete result with warnings, a recoverable partial or total failure
- **THEN** warnings require confirmation, partial is saved only as an attack-ineligible draft, and total failure creates no normal record

### Requirement: PINNED never silently replaces its reference

`PINNED` SHALL resolve only its exact fixed reference and SHALL block when it is unavailable.

#### Scenario: Pinned record is removed

- **WHEN** a run references a missing PINNED configuration
- **THEN** preparation stops before attack entry and does not select another record

### Requirement: Preferred selection is scoped and revisioned

Repository SHALL store at most one preferred ref per configuration type and exact target fingerprint, update it by expected revision, and allow explicit clearing. PINNED SHALL remain a Consumer choice and SHALL NOT be rewritten as preferred.

#### Scenario: Two pages update preference concurrently

- **WHEN** the second update carries a stale selection revision
- **THEN** it receives the current selection and changes nothing.

### Requirement: AUTO ranking does not hide semantic ties

AUTO SHALL consider only READY, available records of the same type and exact target fingerprint. It SHALL rank preferred, durable same-target last success, verified state and revision update time in that order. If those fields still tie it SHALL return NeedsChoice rather than select by record id. With no candidate it SHALL return NoCandidate; Host MAY then offer admitted sources of the selected type/domain.

#### Scenario: Two equally ranked imports exist

- **WHEN** all semantic ordering fields tie
- **THEN** Consumer asks the user to choose and Host does not silently pick the lexicographically first id.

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

An Extractor Tool SHALL publish one ExtractionCatalog listing stable content ids, input/output configuration types, algorithm ids and the complete surface/operation identity for every algorithm. Admission SHALL verify descriptor ownership and type compatibility; normal Provider and Custom SHALL invoke the same operation implementation under their own run sessions.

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

### Requirement: Optional persistence is explicit

Only a configuration type requiring durable structured records SHALL declare a repository. A plugin MAY explicitly opt into SDK default serialization/persistence helpers; its type owner remains the semantic validator and no separate StorageCodec plugin or parallel Host typed-JSON authority is created. Artifact-only outputs SHALL use ArtifactRef without a configuration repository.

#### Scenario: Future external 43284 KO source

- **WHEN** a separately approved future Load Configuration source produces a user-selected external KO
- **THEN** Host commits it as a managed artifact before Run and passes its ref through the single root request; it does not require a configuration Document. This does not change the current build-time `.incbin` KO path.
