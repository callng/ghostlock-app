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

### Requirement: Middleware UI has a child-session lifecycle

Host SHALL return ordered exact entries for only the Consumer's listed typed points. Opening an entry SHALL construct a fresh `MiddlewareUiExtension` in the parent UI_SESSION and return a typed handle whose Content wrapper tracks Composition attachment. Parent close SHALL detach Composition, terminate OperationExecutor children, close all Middleware handles, close Consumer, close UI_SESSION services, then release the PluginSet generation.

#### Scenario: Provider update occurs while embedded

- **WHEN** a new Provider version is installed while the old UI session remains open
- **THEN** the embedded instance keeps its old exact PluginSet identity until the parent closes and is never rebound in place.

### Requirement: Persistent state is Host-stored and plugin-owned

Plugins SHALL own setting state type, defaults and validation while Host owns namespaced atomic persistence, restore and observation. Ordinary CPU/attempt settings SHALL not become configuration file authority.

#### Scenario: CPU setting is restored

- **WHEN** a Consumer UI session opens after restart
- **THEN** it observes its validated namespaced setting without copying it into the configuration catalog

### Requirement: Structured configuration editing stays with the type owner

A configuration repository MAY declare an editor factory owned by the same module. Host SHALL provide the exact ref, repository and Composition/session owner; the editor SHALL own fields, validation messages and layout and SHALL save only through repository update or fork.

#### Scenario: User edits package-backed configuration

- **WHEN** the editor saves a read-only package record
- **THEN** repository forks a Host-owned revision instead of modifying installed plugin bytes.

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

### Requirement: Consumer launch is a draft boundary only

`ConsumerUiSession.buildLaunch()` SHALL return Ready, Blocked or Cancelled. Ready SHALL contain the exact root Operation call, configuration/artifact refs, domain and optional target fingerprint; it SHALL NOT execute Payload, open RunTransport or claim product success.

#### Scenario: Configuration is incomplete

- **WHEN** the Consumer cannot produce a READY reference
- **THEN** buildLaunch returns Blocked and Host starts no attack run.

### Requirement: Current UI API does not predeclare H6

Consumer and Middleware sessions SHALL own their Compose/StateFlow presentation state. The replacement SDK source batch SHALL expose existing navigation/messages/logging and reusable log UI without a ConsumerUiController. Pending decisions, Transport events, terminal correlation and timeout/fallback SHALL NOT appear until H6 exact design defines their consumers and lifecycle.

#### Scenario: SDK replacement is implemented before H6

- **WHEN** ConsumerUiContext is compiled
- **THEN** it contains no placeholder decision or Transport API.
