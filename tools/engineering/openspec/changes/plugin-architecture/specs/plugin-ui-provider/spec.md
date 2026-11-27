## ADDED Requirements

### Requirement: Plugins own responsive Compose UI

Host SHALL provide a KMP Compose UI SDK and platform shell. Plugins SHALL own fields, validation and responsive layout and MAY declare Android, Desktop or both; Host SHALL not require every plugin to model platform facets or render a schema form.

#### Scenario: 43499 renders settings

- **WHEN** CPU/attempt options or provider choices change
- **THEN** plugin Compose updates from its state/services and Host only hosts the page/run action.

### Requirement: Backend-owned extension point binds providers

A backend plugin SHALL declare its provider extension point; provider plugins SHALL depend on that backend and contribute implementation or data beans to that exact point. Backend code SHALL select and embed provider UI.

#### Scenario: 43499 provider is installed

- **WHEN** it contributes to the 43499 physical-configuration point
- **THEN** 43499 can discover it and unrelated backends cannot obtain it through their points.

### Requirement: Persistent plugin state follows component-owned state semantics

Plugins SHALL define state/default/validation while Host owns namespaced serialization, atomic persistence, restore and observation. Ordinary settings SHALL not be duplicated as Configuration Documents.

#### Scenario: Application restarts

- **WHEN** backend settings were saved
- **THEN** the plugin state component restores them through the Host state store.

### Requirement: Configuration and Artifact remain distinct from settings

Importable/extracted/shared/exportable configuration SHALL use ConfigurationManager; KO/firmware/raw/script/WebUI bytes SHALL use ArtifactManager. Data-only plugins MAY contribute resources without executable code.

#### Scenario: Extractor produces a profile

- **WHEN** preparation completes
- **THEN** it publishes one configuration record visible to the backend without creating a second plugin framework.
