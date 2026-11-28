## ADDED Requirements

### Requirement: Installed plugins are trusted code

Successful user installation SHALL make a structurally valid compatible plugin executable in the next PluginSet. Host SHALL warn that plugin/native code runs with application/runtime authority but SHALL not require exact-content execution grants in the core design.

#### Scenario: User installs compatible plugin

- **WHEN** package validation and installation succeed
- **THEN** the plugin is eligible for the next PluginSet without a second execution-grant transaction.

### Requirement: PluginSet is fixed for one runtime cycle

Install/update/enable/disable changes SHALL become active on explicit reload/restart. Existing UI session or Consumer run SHALL retain its loaded plugin instances until owner close.

#### Scenario: Plugin updates during a run

- **WHEN** a new version is installed while the old version has an active Consumer run
- **THEN** the run keeps the old loaded instance and the new version is considered only by a later PluginSet.

### Requirement: Safe mode loads minimal Host first

Host SHALL be able to start plugin management without loading external/failed plugin code and disable offending plugin ids for the next PluginSet.

#### Scenario: External plugin crashes startup

- **WHEN** Host enters safe mode after the failed startup
- **THEN** it opens plugin management without loading that external code and records the chosen disabled id for the next PluginSet.
