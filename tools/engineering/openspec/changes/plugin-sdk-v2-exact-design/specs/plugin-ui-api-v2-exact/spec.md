## ADDED Requirements

### Requirement: Plugin UI is responsive Compose

The KMP UI API SHALL host plugin-owned Compose with shared theme/i18n/navigation and platform services. Plugins MAY support Android, Desktop or both without declaring generic cross-side facets.

Host core, builtin and external plugins SHALL resolve namespaced UTF-8 `.properties` bundles through one observable MessageRegistry; Android XML resources SHALL NOT be the plugin i18n contract.

#### Scenario: Plugin supports both Host targets

- **WHEN** its responsive Compose extension is eligible on Android and Desktop
- **THEN** each Host supplies its platform shell/services while the same plugin UI owns layout behavior.

### Requirement: Backend embeds provider extensions

Backend UI SHALL query its backend-owned provider extension point and decide selection/placement. Host SHALL not create provider routes or interpret fields.

#### Scenario: 43499 embeds a physical profile provider

- **WHEN** 43499 opens its configuration page
- **THEN** its backend extension queries its own provider point and embeds the selected provider UI inside the backend-owned layout.

BackendUiFactory SHALL create a UI-session-scoped BackendUiSession; Host SHALL call Compose Content on the UI thread, buildRunDraft from a Host coroutine, and close the session after its scope. Compose/UI objects SHALL NOT cross into RunHost.

### Requirement: Persistent state is Host-stored and plugin-owned

Plugins SHALL own state type/default/validation while Host owns namespaced serialization, atomic persistence, restore and observation. Ordinary state SHALL not be duplicated into ConfigurationManager.

State classes SHALL use `@Serializable`; Host SHALL obtain the compiler-generated `KSerializer` from the declaring plugin ClassLoader and store JSON without a plugin-written codec.

#### Scenario: CPU setting is restored

- **WHEN** Host loads the 43499 state component after restart
- **THEN** it deserializes the namespaced JSON into the declared state class and publishes that typed state to the plugin UI.
