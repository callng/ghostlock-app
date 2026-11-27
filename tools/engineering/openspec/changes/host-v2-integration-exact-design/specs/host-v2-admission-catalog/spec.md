## ADDED Requirements

### Requirement: Expanded directories are installed-plugin authority

Host SHALL stage/verify and atomically install each plugin version/target directory. Inventory SHALL be rebuildable by scanning descriptors; source ZIP SHALL not be runtime authority.

Android code roots SHALL be sealed read-only before installation commit and loaded with `DexClassLoader`; installed files SHALL never be overwritten in place.

#### Scenario: Inventory index is lost

- **WHEN** Host starts with intact installed directories but no derived inventory index
- **THEN** it rebuilds inventory from descriptors and verified files without requiring source ZIP copies.

#### Scenario: First launch initializes a bundled plugin

- **WHEN** PluginManager sees a bundled plugin version not yet installed
- **THEN** it copies the ordinary package to staging and uses the same validation, expansion, atomic install and selection path as an external package.

Selected identity SHALL be stored in one atomically replaced file per plugin id; disabled ids SHALL be stored in an atomically replaced line file. A corrupt selection SHALL isolate only that plugin; an unreadable disabled file SHALL start minimal Host without external plugins.

#### Scenario: Builtin install crashes before selection

- **WHEN** the directory commit succeeded but no selection file exists
- **THEN** minimal-Host seed reconciliation selects the highest compatible bundled identity while preserving an explicit disabled id.

### Requirement: PluginSet is built on startup or reload

Host SHALL combine installed inventory, per-plugin selected identity, disabled ids, compatibility and complete module fragments into one fixed PluginSet. REQUIRED closure SHALL be all-or-nothing; OPTIONAL fragment SHALL contribute all declarations or none. Changes SHALL not hot-mutate the set.

PluginSet and RunHost SHALL retain their exact installed directories until close; uninstall SHALL defer physical deletion while either owner still retains the directory.

#### Scenario: Plugin is disabled while UI is open

- **WHEN** the user disables the plugin
- **THEN** the current PluginSet remains unchanged and the disabled id affects the next explicit reload or restart.

### Requirement: Safe mode starts minimal Host

Host SHALL open plugin management without loading external/failed plugin code and permit disabling offending ids for the next PluginSet.

#### Scenario: Safe mode disables one plugin

- **WHEN** the user selects an offending plugin in minimal Host
- **THEN** Host persists its disabled id and rebuilds only the subsequent PluginSet.
