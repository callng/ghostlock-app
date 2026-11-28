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

- **WHEN** Host parses the backend point bean
- **THEN** it validates at least one resolvable operation surface and a primary run OperationRef belonging to those surfaces; no plugin runtime-entry class is accepted.

### Requirement: Generated operation fragments merge before admission

The plugin build SHALL merge KSP-generated operation descriptors, request guards, dispatchers and extension fragments with the author descriptor before schema and semantic validation. Admission SHALL cross-check plugin/module owner, full identity, service interface, RUN_SESSION scope, execution domains, the complete operation type algebra and generated classes.

#### Scenario: Author service and generated surface disagree

- **WHEN** the descriptor declares a different interface or module owner
- **THEN** packaging or PluginSet admission rejects the plugin before loading implementation code.
