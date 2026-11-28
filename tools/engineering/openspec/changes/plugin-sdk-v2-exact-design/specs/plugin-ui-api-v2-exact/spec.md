## ADDED Requirements

### Requirement: Plugin UI is responsive Compose

The KMP UI API SHALL host plugin-owned responsive Compose with shared theme, i18n, navigation and platform services. Plugins MAY support Android, Desktop or both.

#### Scenario: Consumer supports both Host targets

- **WHEN** a Consumer declares Android and Desktop support
- **THEN** the same Compose contract is admitted on both targets while platform services remain Host adapters

### Requirement: One observable MessageRegistry serves Host and plugins

Host core, bundled plugins and imported plugins SHALL resolve namespaced UTF-8 message bundles through one observable registry. Android XML resources SHALL NOT be the plugin contract.

#### Scenario: Exact locale bundle is absent

- **WHEN** the current exact locale is unavailable
- **THEN** resolution uses the approved locale fallback chain in the same registry for Host and plugin content

### Requirement: Consumer owns the complete task UI

A Consumer SHALL own its complete Compose task page. It SHALL query and embed compatible Middleware UI through the Consumer-owned contract; Host SHALL provide context/controllers/components without interpreting fields or laying out the pipeline. Tool SHALL expose no UI.

#### Scenario: 43499 embeds its profile Middleware

- **WHEN** the 43499 attack Consumer needs device profile inputs
- **THEN** it resolves only its declared Middleware point and chooses where to compose that UI

### Requirement: Attack Consumer UI can answer typed decisions

Attack Consumer UI SHALL observe pending typed decision requests from its Host controller and send correlated choices. Log text SHALL NOT drive control state.

#### Scenario: Retry threshold is reached

- **WHEN** the worker requests a continue-or-cleanup-stop decision
- **THEN** the Consumer renders its dialog and returns one declared choice through the controller

### Requirement: Persistent state is Host-stored and plugin-owned

Plugins SHALL own setting state type, defaults and validation while Host owns namespaced atomic persistence, restore and observation. Ordinary CPU/attempt settings SHALL not become configuration file authority.

#### Scenario: CPU setting is restored

- **WHEN** a Consumer UI session opens after restart
- **THEN** it observes its validated namespaced setting without copying it into the configuration catalog

### Requirement: UI session identity and lifecycle are exact

Host SHALL resolve UI contributions by exact loaded plugin/module/extension identity, create one scoped session owner and close Composition attachment before plugin UI services and the session.

#### Scenario: Selected plugin updates while UI is open

- **WHEN** a later PluginSet selects a new version
- **THEN** the open session keeps its exact old identity until close and is not silently rebound

### Requirement: Revised UI roles gate production integration

The implemented H3 Backend/Custom UI API SHALL remain a migration asset only. Production integration SHALL atomically replace its role-specific public contracts with Consumer/Middleware/Tool contracts.

#### Scenario: H6 opens plugin task UI

- **WHEN** H6 needs a production plugin page
- **THEN** it is blocked until the replacement UI exact design is approved
