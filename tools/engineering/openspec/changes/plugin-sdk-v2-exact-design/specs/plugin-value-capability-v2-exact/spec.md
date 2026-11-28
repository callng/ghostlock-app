## ADDED Requirements

### Requirement: Configuration and Artifact services have distinct payload roles

ConfigurationManager SHALL manage typed importable/extracted/shared configuration; ArtifactManager SHALL manage file-backed large bytes. Neither service SHALL redefine plugin membership, dependencies or ordinary state.

Importer/Exporter SHALL be ordinary extensions bound to a configuration type or backend-owned point; Extractor/PreparationTool SHALL be able to save the same typed value directly.

#### Scenario: Extractor saves a typed profile

- **WHEN** an Extractor returns a valid configuration value
- **THEN** ConfigurationManager stores it in the same typed view used for imported and package profiles without requiring an intermediate file.

ConfigurationManager SHALL expose typed record/ref/origin, validation, fork/delete, compare-revision selection and immutable run snapshot operations. Package-origin identity SHALL include plugin version/target/resource; package removal SHALL make that record unavailable without deleting user forks or silently reselecting another record.

#### Scenario: Selected data package is uninstalled

- **WHEN** its owning PluginSet is replaced after uninstall
- **THEN** the package record and selection become explicitly unavailable/missing while an existing run snapshot and user fork remain valid.

### Requirement: Plugins publish one formal operation surface

The `ghostlock.operationSurface` point SHALL contain build-generated descriptors and dispatchers for explicitly annotated typed interfaces. Every Backend SHALL reference at least one such surface. The dispatcher and ordinary typed callers SHALL resolve the same RUN_SESSION service implementation; no script-only implementation or `scriptVisible` flag SHALL exist.

#### Scenario: Custom calls memory service

- **WHEN** a Backend explicitly annotates its NativeMemory or JNA-backed address-write method
- **THEN** ordinary plugins can call its typed interface and Custom can call the generated dispatcher, while both reach the same plugin implementation and Host does not own the JNA object or pointer.

#### Scenario: Private helper is not annotated

- **WHEN** the Backend contains an internal native helper absent from its annotated interface
- **THEN** it does not appear in the generated descriptor and Custom cannot discover it by runtime reflection.

### Requirement: Operation generation and admission stay consistent

The build processor SHALL reject operation signatures that cannot be represented by supported dynamic values or generated serializers. Semantic validation SHALL reject a missing operation, mismatched descriptor/interface/service, duplicate identity or non-RUN_SESSION surface before PluginSet construction.

#### Scenario: Generated surface points to a UI service

- **WHEN** an operation contribution references a non-RUN_SESSION service
- **THEN** semantic validation rejects the plugin before PluginSet construction.

### Requirement: Public operations use one typed method form

Each annotated method SHALL be a suspend function with exactly one serializable request and `OperationOutcome<Result>`. KSP SHALL reject overload identity, vararg, arbitrary generic, platform object, JNA object and pointer-wrapper signatures.

#### Scenario: Plugin annotates a JNA Pointer return

- **WHEN** the public method returns the JNA wrapper rather than an operation value DTO
- **THEN** operation generation fails before packaging.

Operation outcome factories and dispatch SHALL reject illegal completion/effect combinations rather than accepting contradictory plugin reports.

#### Scenario: Completed operation reports unknown effect

- **WHEN** a plugin returns Completed with UNKNOWN effect
- **THEN** validation reports plugin failure and the call is not presented as successful.

### Requirement: Surface identities derive from plugin ownership

The full surface identity SHALL be declaring plugin id plus local surface id. Operation ids SHALL be local to one surface, and calls SHALL always carry a complete OperationRef. No separate operation-version axis SHALL be added before a released compatibility need exists.

#### Scenario: Two plugins declare a memory surface

- **WHEN** both use the same local surface and operation ids
- **THEN** their declaring plugin ids keep the OperationRefs distinct.

### Requirement: Operation types include ClassLoader ownership

Operation types SHALL use one explicit algebra for builtin scalar/bytes, nested List/StringMap, plugin DTO, typed ConfigurationRef and ArtifactRef. Plugin DTO identities SHALL include defining plugin id, module id and class name; build and admission SHALL reject ambiguous owners or serializers from another loader.

#### Scenario: Two dependencies contain the same class name

- **WHEN** both define `com.example.Profile`
- **THEN** their PluginTypeIds remain distinct and an Extractor cannot satisfy one ConfigurationType with the other.

#### Scenario: Operation uses nested bytes and unsigned integers

- **WHEN** KSP processes `List<Map<String, ULong>>` and ByteArray fields
- **THEN** descriptor, converter and admission use the same builtin/collection type tree without inventing a plugin owner.

### Requirement: KSP exposes one admitted typed request encoder

For each operation surface KSP SHALL generate a public OperationRequestEncoder and declare its class in the generated surface fragment. It SHALL type-check the selected operation's request DTO, encode it as OperationValue and enumerate all nested ConfigurationRef and ArtifactRef values in one traversal. Host SHALL admit it only when its owner and descriptor equal the surface module and admitted descriptor.

#### Scenario: Backend freezes a typed request

- **WHEN** Backend UI returns the primary operation's DTO with nested configuration and artifact references
- **THEN** Host invokes the generated encoder without reflecting DTO fields and obtains one dynamic value plus the complete reference lists.

#### Scenario: Author supplies a different encoder

- **WHEN** authored manifest content conflicts with the KSP-generated requestEncoderClass or its descriptor
- **THEN** packaging or runtime admission rejects the surface before Backend execution.

### Requirement: Extractor publishes content and algorithm metadata

Each Extractor SHALL publish an ExtractionCatalog listing stable content ids, output configuration types, algorithms and the full surface/operation identity implementing each algorithm.

#### Scenario: Custom calls an extractor

- **WHEN** a script selects a catalog algorithm
- **THEN** CustomRuntimeContext exposes the frozen read-only catalog, and OperationRegistry invokes its exact surface/operation reference and returns the typed algorithm result without requiring an intermediate file or a separate script implementation.

#### Scenario: Two surfaces use the same operation id

- **WHEN** Custom selects an Extractor algorithm whose operation id also exists on another surface
- **THEN** its catalog surface id selects the declared dispatcher without name guessing.

### Requirement: Extractor callers share implementation, not instances

Normal Preparation SHALL open and close a child operation RUN_SESSION inside its worker; Custom SHALL use its RunHost session. Both SHALL call the same typed algorithm implementation class without sharing an instance across lifecycles. Only the normal Preparation success path SHALL atomically publish a ConfigurationRecord.

#### Scenario: Custom and Preparation invoke one algorithm

- **WHEN** each caller selects the same catalog algorithm
- **THEN** each session creates the same declared service implementation class, while only Preparation can publish its result.

### Requirement: Extractor catalog types are admitted exactly

Semantic validation SHALL require every algorithm operation to belong to its Extractor bean's surface and its success value type to equal the declared ConfigurationType value class.

#### Scenario: Extractor result type is wrong

- **WHEN** an algorithm operation result class differs from its content ConfigurationType value class
- **THEN** semantic validation rejects the plugin before PluginSet construction.

### Requirement: Custom uses the normal run lifecycle

Custom UI SHALL select script, execution identity, AllCompatible or Explicit surfaces, and configuration/artifact refs. Host SHALL freeze Custom plus the selected surface-provider dependency modules and immutable inputs, then execute through the same PluginRunSession and OperationRegistry lifecycle as Backend. Custom execution SHALL use finite execute, at-most-once stop and reverse close. Custom implementation is a post-H6 consumer and SHALL NOT be implemented by H5.

#### Scenario: Custom runs in shell domain

- **WHEN** a selected operation surface requires SHIZUKU_SHELL execution
- **THEN** the Android Shizuku RunHost materializes the exact Custom/surface-provider closure before the admitted Custom executor invokes selected public operations through OperationRegistry.

### Requirement: Operation domains constrain both call paths

AllCompatible SHALL include surfaces with at least one operation compatible with the selected domain. Dynamic dispatch SHALL refuse incompatible operations before service entry, and the typed service contract SHALL recheck the same RunResources domain.

#### Scenario: HOST caller selects a shell-only operation

- **WHEN** Custom or a typed caller invokes it under the `HOST` identity
- **THEN** it returns REFUSED/NONE without entering JNA.

### Requirement: Generated request guard validates frozen references first

KSP SHALL generate a guard that recursively traverses supported DTO/List/StringMap request fields and checks every ConfigurationRef and ArtifactRef against side-effect-free RunResources membership before resolving the provider service.

#### Scenario: Nested artifact is absent

- **WHEN** a request DTO contains an unfrozen ArtifactRef inside a list
- **THEN** dispatch returns REFUSED/NONE and does not construct or invoke the provider service or native code.

#### Scenario: Repeated references disagree

- **WHEN** the same record id appears with different type or digest
- **THEN** the guard returns the corresponding mismatch; exact duplicates are checked once.
