## ADDED Requirements

### Requirement: Plugin UI is responsive Compose

The KMP UI API SHALL host plugin-owned Compose with shared theme/i18n/navigation and platform services. Plugins MAY support Android, Desktop or both without declaring generic cross-side facets.

#### Scenario: Plugin supports both Host targets

- **WHEN** its responsive Compose extension is eligible on Android and Desktop
- **THEN** each Host supplies its platform shell/services while the same plugin UI owns layout behavior.

### Requirement: One observable MessageRegistry serves Host and plugins

Host core, builtin and external plugins SHALL resolve namespaced UTF-8 `.properties` bundles through one observable MessageRegistry; Android XML resources SHALL NOT be the plugin i18n contract. Resolution SHALL try canonical exact locale, language-only and `und` in that order.

#### Scenario: Exact locale bundle is absent

- **WHEN** locale is `zh-TW`, the namespace has `zh` and `und`, but no `zh-TW`
- **THEN** Host and plugin UI resolve the same key from `zh` and observe the same active locale state.

### Requirement: Backend embeds provider extensions

Backend UI SHALL query its backend-owned provider extension point and decide selection/placement. Host SHALL not create provider routes or interpret fields.

#### Scenario: 43499 embeds a physical profile provider

- **WHEN** 43499 opens its configuration page
- **THEN** its backend extension queries its own provider point and embeds the selected provider UI inside the backend-owned layout.

### Requirement: Backend UI session has one owner

BackendUiFactory SHALL create a UI-session-scoped BackendUiSession; Host SHALL call Compose Content on the UI thread, buildRunDraft from a Host coroutine, and close the session after its scope. Compose/UI objects SHALL NOT cross into RunHost.

#### Scenario: Backend draft completes

- **WHEN** Host calls `buildRunDraft` while the Backend UI session remains open
- **THEN** it receives only typed input and declared configuration/artifact references before closing the UI-session scope.

### Requirement: Backend execution domain has one authority

BackendUiContext SHALL expose one Host-owned observable execution-domain controller for the session. A Backend declaring multiple domains SHALL render their current availability and let the user select an available option in its plugin-owned Compose; a single-domain Backend MAY render only status. BackendRunDraft SHALL NOT duplicate execution-domain state.

#### Scenario: Backend domain selection reaches freeze

- **WHEN** plugin Compose selects an available domain through BackendUiContext and returns its run draft
- **THEN** Host freezes the controller's selected value under the same session lease and rejects an unavailable value without fallback.

### Requirement: Persistent state is Host-stored and plugin-owned

Plugins SHALL own state type/default/validation while Host owns namespaced serialization, atomic persistence, restore and observation. Ordinary state SHALL not be duplicated into ConfigurationManager.

State classes SHALL use `@Serializable`; Host SHALL obtain the compiler-generated `KSerializer` from the declaring plugin ClassLoader and store JSON without a plugin-written codec.

#### Scenario: CPU setting is restored

- **WHEN** Host loads the 43499 state component after restart
- **THEN** it deserializes the namespaced JSON into the declared state class and publishes that typed state to the plugin UI.

### Requirement: UI extension identity uses the loaded format-2 module

UI, Preparation and Custom contracts SHALL identify an extension by the exact format-2 `PluginIdentity`, declaring `moduleId`, extension point id and extension id. Host SHALL derive this reference from an admitted loaded contribution; plugins SHALL NOT self-report it. Legacy publisher/package references and four-role component enums SHALL NOT form a second identity authority.

#### Scenario: Host opens a Backend UI session

- **WHEN** a loaded Backend core contribution declares `uiFactoryClass`
- **THEN** Host constructs the session identity from that contribution's exact plugin, module, point and id without parsing or rewriting the plugin id.

#### Scenario: Two modules reuse a local extension id

- **WHEN** the same local extension id appears under another point, module or plugin
- **THEN** the exact extension references remain distinct because point, module and complete plugin identity participate in equality.

#### Scenario: A selected extension survives a plugin update

- **WHEN** Host retains a stable extension selection while the selected plugin release changes
- **THEN** point/module/id remain unchanged, Host resolves the stable reference only against the current PluginSet, and the old exact reference is not rewritten into the new release.

### Requirement: H3 consumes only Decision06 UI sessions

The public UI API SHALL expose Host top-level Backend and Custom factory/session/draft contracts plus shared plugin context. Backend-owned Provider and Tool UI SHALL remain ordinary typed extensions selected and embedded by Backend code; Host SHALL expose no Provider/Tool route, field schema or fallback form. Superseded freeze snapshots, Document/Object Store handles and legacy capability/WebUI session bridges SHALL NOT remain parallel public contracts.

#### Scenario: Backend embeds its provider

- **WHEN** Backend Compose needs the selected provider settings
- **THEN** Backend queries its own declared extension point and embeds that provider's typed Compose content without Host interpreting the fields.
