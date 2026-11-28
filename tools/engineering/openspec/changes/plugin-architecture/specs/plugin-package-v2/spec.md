## ADDED Requirements

### Requirement: Plugin packaging follows installed-directory semantics

The system SHALL distribute ordinary editable `.glplugin.zip` archives and install their logical plugins as expanded version/target directories containing descriptor, code, resources and native files. Runtime SHALL use installed directories, not require a retained source ZIP or whole-ZIP hash.

#### Scenario: Equivalent archive is repacked

- **WHEN** ZIP order, timestamp or compression changes while declared file bytes/hashes do not
- **THEN** plugin identity and installed content remain equivalent; CRC is only a container check.

### Requirement: Installation bundle does not create child-plugin lifecycle

One `.glplugin.zip` MAY atomically carry one or more independent logical Plugins. Each installed Plugin SHALL retain its own id/version, dependencies, enable/disable, update and uninstall lifecycle. Main and Content Modules SHALL remain internal fragments of one logical Plugin and SHALL NOT become independently installed child plugins.

#### Scenario: Tool and Consumer are bundled together

- **WHEN** they require independent reuse or update
- **THEN** the installer commits two logical Plugins from one ZIP transaction and dependency resolution still treats them independently

### Requirement: Descriptor supports IntelliJ-style modules and dependencies

A Plugin SHALL declare id/versionCode/API/target and complete main/content module fragments. Each fragment SHALL own its dependencies, code, points/extensions, services/state and native/resources/i18n. Main/REQUIRED closure failure SHALL make the plugin unavailable; OPTIONAL failure SHALL skip the whole fragment. Dependency ranges SHALL compare inclusive integer versionCode values separately from Host API ranges.

#### Scenario: Optional Tool integration is absent

- **WHEN** a Consumer optional integration module depends on it
- **THEN** the core Consumer remains available and only that integration is not loaded.

### Requirement: Code-bearing artifacts are target-thin

Code-bearing plugins SHALL publish target variants for Android ABI or Desktop OS/architecture and install only the compatible artifact. Universal data-only plugins MAY omit target-specific code. DEX/JAR/native/KO/ZIP files SHALL be build outputs; plugin source modules SHALL own their Kotlin and C/C++ source plus independent build scripts and tests.

#### Scenario: armv7 device installs a plugin

- **WHEN** both armv7 and arm64 variants exist
- **THEN** PluginManager installs only the armv7-compatible logical-plugin payload

### Requirement: Builtin and external plugins share PluginManager

Builtin seed and externally installed plugins SHALL use the same descriptor, dependency, extension, service, state and classloading path. Differences SHALL be limited to seed/default enabled/removable/update-source policy.

#### Scenario: External plugin is installed

- **WHEN** structural/integrity/compatibility checks pass
- **THEN** it is treated as trusted installed code and becomes eligible in the next PluginSet without a separate execution-grant protocol.
