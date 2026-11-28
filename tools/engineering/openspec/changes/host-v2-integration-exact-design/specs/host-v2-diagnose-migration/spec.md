## ADDED Requirements

### Requirement: Diagnose migrates as an ordinary trusted plugin

Builtin Diagnose SHALL use the same installer, PluginSet, extension/service/state/UI/RunHost path as external plugins without Host key/namespace special cases.

#### Scenario: Fresh application seeds Diagnose

- **WHEN** the bundled plugin is initialized on first launch
- **THEN** PluginManager installs/selects it through the ordinary installed-directory and PluginSet path.

### Requirement: Diagnose is a format-2 Backend and Operation consumer

The builtin Diagnose package SHALL declare one Backend UI, one generated operation surface and one primary run operation supporting HOST and SHIZUKU_SHELL. Its RUN_SESSION service SHALL own JNA loading through its module-scoped verified PluginPaths and SHALL return OperationOutcome facts. Host SHALL NOT load the DSO or translate its result through DiagnosticBackendRun, Flow or the legacy six-layer RunReport.

#### Scenario: Diagnose completes through the App UI

- **WHEN** the user runs the exact Diagnose Backend UI session
- **THEN** the session builds its plugin-owned empty-field `DiagnoseRunRequest` DTO, Host freezes it and the session's Host-owned execution-domain selection, dispatches the v2 snapshot through the selected existing IRunHost carrier, receives a Completed Unit terminal only after runtime cleanup, and presents that terminal directly without a diagnostic-v1 adapter.

#### Scenario: User changes Diagnose from Host to Shizuku

- **WHEN** both domains are available and the user selects SHIZUKU_SHELL in the Diagnose-owned Compose UI before pressing run
- **THEN** the UI calls its Host-owned controller, freeze records SHIZUKU_SHELL, and App routes the snapshot only to the existing Shizuku RunHost client.

#### Scenario: Diagnose execution domain becomes unavailable

- **WHEN** the UI session has selected SHIZUKU_SHELL but that carrier becomes unavailable before freeze
- **THEN** Diagnose Compose shows that option as unavailable and Host refuses freeze until the user selects an available domain, without silently changing it to HOST.

### Requirement: Cutover removes v1

After applicable tests pass, the same buildable production-replacement batch SHALL remove the format-1 parser/package, `DiagnosticBackend*`, hardcoded catalog/UI/loader/Flow adapter, v1 RunHost request/result fields and every result translator. Production SHALL not activate both paths and SHALL not retain a fallback flag.

#### Scenario: Production cutover completes

- **WHEN** the plugin replacement passes the applicable gates
- **THEN** the same batch removes the v1 activation path instead of retaining dual production routing.
