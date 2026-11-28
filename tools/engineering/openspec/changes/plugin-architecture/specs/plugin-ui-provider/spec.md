## ADDED Requirements

### Requirement: Consumer owns responsive Compose UI

Host SHALL provide a KMP Compose SDK and platform shell. Consumer plugins SHALL own their complete fields, validation, task flow and responsive layout for Android, Desktop or both. Host SHALL not render a plugin field schema.

#### Scenario: 43499 renders execution controls

- **WHEN** CPU, attempts, configuration or progress changes
- **THEN** its Consumer Compose page renders the state while Host supplies only platform context/controllers/components

### Requirement: Consumer-owned extension point binds Middleware

A Consumer contract SHALL declare its compatible Middleware point. Provider plugins SHALL depend on that contract and contribute Middleware/data beans only to that exact point. Consumer code SHALL select and embed Middleware UI; Host SHALL not expose it as a top-level page or infer parent-child fields.

#### Scenario: 43499 provider is installed

- **WHEN** it contributes to the 43499 configuration point
- **THEN** 43499 discovers and embeds it while unrelated Consumers cannot obtain it through their own points

### Requirement: Tool exposes no UI

Tool SHALL publish only functional Operations and necessary catalogs. A distribution requiring direct user interaction SHALL contribute separate Middleware and/or Consumer UI.

#### Scenario: Extractor accepts an external symbol request

- **WHEN** a user needs to choose the input and export the result
- **THEN** an accompanying Consumer/Middleware owns that Compose flow and invokes the UI-less Extractor Tool

### Requirement: Persistent plugin state follows plugin-owned semantics

Plugins SHALL define state type, defaults, validation and controls while Host owns namespaced atomic persistence, restore and observation. Ordinary settings SHALL not be duplicated as configuration Documents.

#### Scenario: Application restarts

- **WHEN** Consumer settings were saved
- **THEN** the plugin restores them through Host state storage without creating a configuration revision

### Requirement: Configuration repository is distinct from settings and Artifact

Importable/extracted/shared/editable configuration SHALL use its type owner's repository over Host file/catalog primitives. KO, firmware, raw inputs, scripts and WebUI bundles SHALL use Artifact storage. Data-only plugins MAY contribute package-backed configuration resources without executable code.

#### Scenario: Extractor produces a valid profile

- **WHEN** Middleware accepts the result
- **THEN** the owning repository serializes authoritative bytes and publishes one catalog record rather than storing the Document in plugin state

### Requirement: Consumer UI can answer typed run decisions

Attack Consumer UI SHALL observe correlated pending decisions and may show plugin-owned dialogs, progress and reusable filtered log components. Logs SHALL not be parsed as control state.

#### Scenario: Retry threshold is reached

- **WHEN** the worker asks whether to continue or cleanup-stop
- **THEN** the Consumer returns one declared answer through its controller or the frozen fallback resolves it
