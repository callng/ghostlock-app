## ADDED Requirements

### Requirement: Plugin packaging follows installed-directory semantics

The system SHALL distribute ordinary editable `.glplugin.zip` archives and install them as expanded version/target directories containing descriptor, code, resources and native files. Runtime SHALL use the installed directory, not require a retained source ZIP or whole-ZIP hash.

#### Scenario: Equivalent archive is repacked

- **WHEN** ZIP order, timestamp or compression changes while declared file bytes/hashes do not
- **THEN** plugin identity and installed content remain equivalent; CRC is only a container check.

### Requirement: Descriptor supports IntelliJ-style modules and dependencies

A Plugin SHALL declare id/versionCode/API/target and complete main/content module fragments. Each fragment SHALL own its dependencies, code, points/extensions, services/state and native/resources/i18n. Main/REQUIRED closure failure SHALL make the plugin unavailable; OPTIONAL failure SHALL skip the whole fragment. Dependency ranges SHALL compare inclusive integer versionCode values separately from Host API ranges.

#### Scenario: Extractor is absent

- **WHEN** a backend optional extractor-integration module depends on it
- **THEN** core backend remains available and only that integration is not loaded.

### Requirement: Builtin and external plugins share PluginManager

Builtin seed and externally installed plugins SHALL use the same descriptor, dependency, extension, service, state and classloading path. Differences SHALL be limited to seed/default enabled/removable/update-source policy.

#### Scenario: External plugin is installed

- **WHEN** structural/integrity/compatibility checks pass
- **THEN** it is treated as trusted installed code and becomes eligible in the next PluginSet without a separate execution-grant protocol.
