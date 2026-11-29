## ADDED Requirements

### Requirement: Host owns the responsive run page

Host SHALL provide the KMP Compose run page with backend selection, Load Configuration source picker, existing/import entries, one Run button and the large runtime modal. Consumer SHALL provide options controls and optional modal content. Host SHALL not render a plugin field schema.

#### Scenario: 43499 renders execution controls

- **WHEN** the user selects 43499
- **THEN** Host renders its CPU/attempt options within the shared run page while retaining the Run button and modal.

### Requirement: Host source flow admits Provider UI

Host SHALL list compatible source contributions by exact output type/domain. A selectable external source Provider SHALL normally supply its own Compose UI in the Host `Load Configuration` flow. Only auto-generated, core-hosted and Host builtin sources MAY omit custom UI. Consumer core SHALL not enumerate or embed Provider implementations.

#### Scenario: 43499 Extractor Provider is installed

- **WHEN** its type contract and domain match the selected 43499 backend
- **THEN** Host offers it in Load Configuration and opens its UI only when selected.

### Requirement: Tool exposes no UI

Tool SHALL publish only functional Operations and necessary catalogs. A distribution requiring direct user interaction SHALL contribute a Provider source UI or Consumer options/modal content according to ownership.

#### Scenario: Extractor accepts an external symbol request

- **WHEN** a user chooses an Extractor source
- **THEN** its Provider UI collects input and invokes the UI-free Extractor Tool.

### Requirement: Persistent plugin state follows plugin-owned semantics

Plugins SHALL define state type, defaults, validation and controls while Host owns namespaced atomic persistence, restore and observation. Ordinary settings SHALL not be duplicated as configuration Documents.

#### Scenario: Application restarts

- **WHEN** Consumer settings were saved
- **THEN** the plugin restores them through Host state storage without creating a configuration revision

### Requirement: Configuration repository is distinct from settings and Artifact

Importable/extracted/shared/editable configuration SHALL use its type owner's repository over Host file/catalog primitives. KO, firmware, raw inputs, scripts and WebUI bundles SHALL use Artifact storage. Data-only plugins MAY contribute package-backed configuration resources without executable code.

#### Scenario: Extractor produces a valid profile

- **WHEN** Host receives the Provider result
- **THEN** the owning repository serializes authoritative bytes and publishes one catalog record rather than storing the Document in plugin state

### Requirement: Host runtime modal can answer typed run decisions

Host runtime modal SHALL observe correlated pending decisions and may show plugin-contributed content, progress and filtered log components. Logs SHALL not be parsed as control state.

#### Scenario: Retry threshold is reached

- **WHEN** the worker asks whether to continue or cleanup-stop
- **THEN** the Host modal returns one declared answer or the frozen fallback resolves it
