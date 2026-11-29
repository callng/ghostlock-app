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

### Requirement: Host owns the run page and source flow

Host SHALL own backend selection, Load Configuration row/source picker, existing/import entries, one Run button and the large runtime modal. A Consumer SHALL contribute only its options UI and optional runtime-modal content. Every package-declared source Provider SHALL contribute its own Compose UI within the Host Load Configuration flow. Tool SHALL expose no UI.

#### Scenario: Ordinary external source omits its UI

- **WHEN** an otherwise selectable package source factory does not implement `InteractiveConfigurationSourceFactory`
- **THEN** PluginSet admission rejects it before it can appear in Host's source picker; schema validation rejects a separate `uiFactoryClass`.

#### Scenario: Package claims a no-UI source kind

- **WHEN** a package source declares `sourceKind` or omits its interactive factory
- **THEN** schema or PluginSet admission rejects it before listing; installing the trusted package does not create a no-UI source route.

#### Scenario: 43499 selects Extractor

- **WHEN** the user opens Load Configuration for 43499
- **THEN** Host lists compatible source contributions and composes the selected Extractor Provider UI in a source session; 43499 core neither enumerates nor opens that Provider.

### Requirement: No-UI source entries have a real Host owner

Host existing/import entries SHALL be direct Host paths. A future no-UI Host/KSP source SHALL require an actual Host/KSP implementation and SHALL NOT be declared by a package.

#### Scenario: User chooses an existing record

- **WHEN** the user selects an existing compatible ref in Load Configuration
- **THEN** Host supplies it without constructing a package source factory or UI session.

### Requirement: Source UI has its own exact session

Host SHALL create one source session from the exact admitted factory in the current PluginSet. For an external Provider, that session SHALL own UI input state, render `Content()` and handle Host-triggered `produce()`. Recomposition SHALL NOT recreate the session or invoke production. Host SHALL close Composition, child work, session and services in ownership order. An accepted run SHALL retain an independent lease.

#### Scenario: Provider retries after editing input

- **WHEN** an Extractor Provider changes its input after a recoverable failure and the user retries in the still-open source session
- **THEN** Host serially invokes `produce()` on that same session with its current input, and only a successful result for the current slot may be committed.

#### Scenario: Source page closes during production

- **WHEN** the user closes the source page while `produce()` is in flight
- **THEN** Host detaches Composition, cancels and terminates child work, closes source and UI_SESSION services, and discards late output; an unresponsive worker retains its generation until actual disposition.

#### Scenario: Provider updates during source selection

- **WHEN** a Provider version changes while its source UI is open
- **THEN** the existing session retains its old exact generation until closure; an accepted run keeps its own lease through disposition and cleanup.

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

### Requirement: Host Run uses one typed root request

Host SHALL collect completed source selections by generated request-slot identity. The Consumer assembler SHALL combine those refs and options into one typed request `Q`, the sole run-ref authority. Provider production and publication SHALL finish before Run; Run SHALL only assemble, validate and freeze completed refs/options, and SHALL NOT invoke a Provider.

#### Scenario: Root request assembled

- **WHEN** the user presses Run after completing Load Configuration with valid selections and options
- **THEN** the Consumer assembler returns one `Q` from slot-keyed completed refs and options, and Host freezes only the refs collected from its generated encoding without invoking a Provider.

#### Scenario: Two independent request slots are assembled

- **WHEN** one root request declares a required `profile: ConfigurationRef<ProfileType>` field and an optional `symbols: ArtifactRef?` field annotated with `artifactKind="symbols"`, each with a distinct generated slot identity
- **THEN** Host matches a ProfileType source/import only to `profile` and a source/import with artifact kind `symbols` only to `symbols`
- **AND** the assembler receives both completed refs under distinct keys, returns one `Q`, and the generated collector is the only run-ref authority.

### Requirement: Generated request slots bind sources to exact request fields

KSP SHALL generate one slot descriptor for each annotated configuration/artifact ref field in the root request, including its exact id, type or artifact kind, requiredness and Operation domain. `ConfigurationRef<T>` supplies the type; non-generic `ArtifactRef` requires an explicit non-empty `artifactKind` annotation value. Host SHALL verify field identity and type owner, then match only sources with the same output kind/type and domain.

#### Scenario: Two slot types admit different sources

- **WHEN** the root request has a ProfileType configuration slot and an artifact slot with `artifactKind="symbols"`
- **THEN** Host offers only matching ProfileType sources for the first and sources of artifact kind `symbols` for the second.

### Requirement: Run handoff owns a separate lease

Host SHALL transfer exact PluginSet generation and cleanup ownership to an independent run owner before acceptance. No `ConsumerLaunch` or `OperationInvocation` ref lists SHALL duplicate the single `Q` collector.

#### Scenario: Handoff succeeds

- **WHEN** Host accepts a Run action
- **THEN** the independent run owner holds the generation and frozen resources through disposition and cleanup.

#### Scenario: Stale or incomplete input

- **WHEN** the selected ref is DRAFT, unavailable, wrong-owner or required `Q` fields are absent
- **THEN** Host rejects before attack entry and retains no accepted run lease.

#### Scenario: Page closes after acceptance

- **WHEN** the Host page closes after a run is accepted
- **THEN** the run modal and physical run lease remain owned by the run coordinator until terminal or UNKNOWN disposition and cleanup.

### Requirement: Current UI API does not predeclare H6

Consumer options and Provider source sessions SHALL own only their Compose presentation state. The SDK batch SHALL not invent pending-decision or Transport controllers before H6 exact design defines their consumers and lifecycle.

#### Scenario: SDK replacement precedes H6

- **WHEN** the options and source UI contexts are compiled
- **THEN** neither contains a placeholder cross-process control API.
