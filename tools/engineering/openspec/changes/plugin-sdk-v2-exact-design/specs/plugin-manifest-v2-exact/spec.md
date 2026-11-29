## ADDED Requirements

### Requirement: Descriptor models plugins, modules and dependencies

Format 2 SHALL declare plugin identity/version/target/API plus complete main/content module fragments. Each fragment SHALL own its dependencies, code roots, points/extensions, services/state, native/resources/i18n. Main and REQUIRED fragments SHALL resolve completely; OPTIONAL fragments SHALL register all declarations or none. On-demand SHALL NOT be in the first-version contract.

#### Scenario: Optional integration dependency is absent

- **WHEN** an optional extractor module cannot resolve its plugin/version/target dependency
- **THEN** its entire fragment is skipped without parsing or registering any of its classes, points, state, native files or resources, while main remains available.

### Requirement: Descriptor identifies every localized bundle exactly

Each i18n declaration SHALL contain namespace, canonical BCP-47 locale and one UTF-8 `.properties` path. Namespace+locale SHALL be unique and every namespace SHALL provide `und`. Because format 2 is unpublished, the former namespace+path shape SHALL be rejected rather than retained as an alias.

#### Scenario: One namespace declares multiple locales

- **WHEN** its declarations contain `und`, `en` and `zh-CN`
- **THEN** each locale resolves to one declared file and a duplicate namespace+locale or missing `und` is rejected during admission.

### Requirement: Plugin dependency versions are directly comparable

Plugin dependencies SHALL use inclusive integer `minVersionCode`/optional `maxVersionCode`; Host API compatibility SHALL use a separate major/minor range. `versionName` SHALL NOT participate in dependency resolution.

#### Scenario: Dependency sits on upper boundary

- **WHEN** the installed dependency versionCode equals maxVersionCode
- **THEN** it satisfies the range; maxVersionCode plus one does not.

### Requirement: Descriptor models extensions, services and state

Extension points/extensions, scoped services and persistent state components SHALL be first-class declarations inside their owning module fragment. Host core Tool/Middleware/Consumer/configuration-repository/OperationSurface point beans SHALL use the exact public fields defined by SDK design; plugin-owned points SHALL publish their own bean/interface schema without creating a universal facet system.

#### Scenario: Consumer extension is declared

- **WHEN** Host parses `ghostlock.consumer`
- **THEN** it validates the Consumer options/modal factory, root Operation, listed surfaces and generated request binder; no backend runtime-entry class is accepted.

### Requirement: Business roles reuse extension topology

Tool SHALL be expressed by formal Operation surfaces and optional extraction catalogs. Middleware SHALL contribute to a typed extension point declared and listed by its Consumer. Host SHALL NOT require global Tool or Middleware role beans. `ghostlock.consumer` and `ghostlock.configurationRepository` SHALL be the Host-discovered business beans.

#### Scenario: Provider is installed without its shared type contract

- **WHEN** its required shared output type contract module cannot resolve
- **THEN** the Provider fragment is not admitted and cannot appear for an unrelated type/domain.

`ghostlock.configurationSource` SHALL be an SDK/Host-owned extension point. Provider modules SHALL contribute sources to that point and depend on the shared output type contract; a Consumer SHALL NOT own the source point or depend on a Provider implementation. Each source SHALL declare exact output type or artifact kind, execution domains and source kind. Host SHALL admit and list only sources matching a generated request slot's output kind/type and domain in the fixed PluginSet, after verifying the source's dependency closure can resolve the type owner. Consumer beans SHALL contain no Provider enumeration or implementation identity. The former singular Consumer `configurationTypeId` field SHALL be rejected; source slots SHALL come from generated request metadata.

#### Scenario: Provider is matched through the Host source point

- **WHEN** a Provider declares a source for `ProfileType` in `HOST` domain and depends on the shared `ProfileType` contract
- **THEN** Host may admit it for a generated `ProfileType`/`HOST` slot without a Consumer-owned Provider point or Provider dependency
- **AND** Host rejects it for an unrelated type, artifact kind or execution domain.

#### Scenario: Consumer has multiple generated source slots

- **WHEN** the root request declares required `profile: ConfigurationRef<ProfileType>` and optional `symbols: ArtifactRef?` with `artifactKind="symbols"` source slots
- **THEN** KSP generates distinct slot descriptors keyed by their request field identities, exact output types/kinds and requiredness
- **AND** Host offers each only compatible sources and supplies each completed ref under its own slot key to the single Consumer assembler and root request `Q`.

Each source SHALL declare `sourceKind` as `EXTERNAL_PROVIDER`, `AUTO_GENERATED`, `CORE_HOSTED` or `HOST_BUILTIN`. A selectable external Provider SHALL use its single `implementationClass` as an `InteractiveConfigurationSourceFactory` whose session implements `InteractiveConfigurationSource` with Compose `Content()` and `produce()` over the same input state. The schema SHALL reject `uiFactoryClass`; admission SHALL check factory interface and exact output class before listing, and session interface when opened. `AUTO_GENERATED` is accepted only for a KSP-recognized generated source, `CORE_HOSTED` only for a trusted Host/core owner, and `HOST_BUILTIN` only for a Host builtin plugin identity established by trusted installation provenance. Ordinary plugins SHALL NOT gain a UI exception by self-declaring a trusted source kind.

#### Scenario: Plugin calls ordinary lookup for source UI

- **WHEN** a source UI is selected
- **THEN** Host opens one exact source session from `implementationClass`, renders that same session, and does not construct a global cached UI singleton or a second UI factory.

### Requirement: Old business points are rejected atomically

Replacement format 2 admission SHALL reject `ghostlock.backend`, `ghostlock.preparationTool`, old `ghostlock.extractor`, `ghostlock.customExecutor`, `ghostlock.configurationType`, `ghostlock.configurationImporter` and `ghostlock.configurationExporter`.

#### Scenario: A package mixes old and replacement points

- **WHEN** one module still declares an old business point
- **THEN** admission fails rather than exposing a dual API PluginSet.

### Requirement: Generated operation fragments merge before admission

The plugin build SHALL merge KSP-generated operation descriptors, request guards, dispatchers and extension fragments with the author descriptor before schema and semantic validation. Admission SHALL cross-check plugin/module owner, full identity, service interface, RUN_SESSION scope, execution domains, the complete operation type algebra and generated classes.

#### Scenario: Author service and generated surface disagree

- **WHEN** the descriptor declares a different interface or module owner
- **THEN** packaging or PluginSet admission rejects the plugin before loading implementation code.

### Requirement: Request-slot descriptors are generated from the root request

KSP SHALL generate source-slot descriptors only from annotated configuration/artifact ref fields in the single root request DTO. `ConfigurationRef<T>` supplies its exact type from `T`; non-generic `ArtifactRef` SHALL supply its exact kind through a non-empty `artifactKind` annotation value. The descriptor SHALL contain slot id, exact type or kind, requiredness and root Operation domain; it SHALL NOT be separately authored.

#### Scenario: Generated slot matches source selection

- **WHEN** a root request declares a required ProfileType `ConfigurationRef` field and an optional non-generic `ArtifactRef?` field marked `artifactKind="symbols"`
- **THEN** KSP emits separate typed slot descriptors, and Host admission verifies their field identity and type owner before matching sources.
