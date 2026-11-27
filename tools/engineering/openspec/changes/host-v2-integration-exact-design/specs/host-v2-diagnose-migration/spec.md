## ADDED Requirements

### Requirement: Diagnose migrates as an ordinary trusted plugin

Builtin Diagnose SHALL use the same installer, PluginSet, extension/service/state/UI/RunHost path as external plugins without Host key/namespace special cases.

#### Scenario: Fresh application seeds Diagnose

- **WHEN** the bundled plugin is initialized on first launch
- **THEN** PluginManager installs/selects it through the ordinary installed-directory and PluginSet path.

### Requirement: Cutover removes v1

After applicable tests pass, the same batch SHALL remove format-1 parser, `DiagnosticBackend*`, hardcoded UI/loader/Flow adapter; production SHALL not activate both paths.

#### Scenario: Production cutover completes

- **WHEN** the plugin replacement passes the applicable gates
- **THEN** the same batch removes the v1 activation path instead of retaining dual production routing.
