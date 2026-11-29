## ADDED Requirements

### Requirement: Host composes plugin-owned responsive UI

Host SHALL provide the shared Compose theme, navigation, platform services, MessageRegistry and session controller. Host SHALL own the responsive run page, backend selection, Load Configuration source picker, existing/import entries, one Run button and large runtime modal. Consumers SHALL contribute options and optional modal content; Providers MAY contribute source UI. Host SHALL not interpret plugin fields.

#### Scenario: Consumer supports Android and Desktop

- **WHEN** both platform targets admit its UI module
- **THEN** they compose the same plugin-owned UI contract with platform-specific Host adapters

### Requirement: Host displays compatible source UI

Host SHALL filter admitted source Providers by selected backend output type and domain. A selectable external source Provider SHALL normally contribute its own Compose UI to the Host Load Configuration flow; only auto-generated, core-hosted and Host builtin sources MAY omit custom UI. Consumer core SHALL not enumerate or embed Providers. Tool SHALL expose no UI.

#### Scenario: 43499 chooses Extractor

- **WHEN** the user opens Load Configuration with no matching existing profile
- **THEN** Host offers the compatible Extractor Provider source and renders its UI when selected.

### Requirement: Host modal observes run state and decisions

Host SHALL expose typed observable run phase/progress, one terminal, filtered log access and pending correlated decision requests to the Host runtime modal. The modal MAY render progress, log components and retry dialogs; log text SHALL not drive control flow.

#### Scenario: User does not answer a retry prompt

- **WHEN** the UI disappears or the frozen response deadline ends
- **THEN** the run uses its conservative declared fallback and does not wait forever

### Requirement: One Host owner controls exact UI sessions

Host SHALL resolve UI by exact loaded plugin/module/extension identity, open a UI_SESSION service scope and hold the matching PluginSet generation until Composition detaches and all session work is closed. A later reload SHALL not silently rebind an open session.

#### Scenario: Plugin updates while its page is open

- **WHEN** a later PluginSet selects the new version
- **THEN** the old page retains its exact generation until close and new navigation opens the new contribution

### Requirement: Plugin settings are state, not configuration authority

Plugins SHALL own setting type, defaults, validation and Compose controls while Host supplies namespaced atomic persistence and observation. CPU, retry count and similar execution preferences SHALL not be duplicated as authoritative configuration files unless the owning configuration repository explicitly defines them as content.

#### Scenario: Retry count changes

- **WHEN** the user edits the Consumer setting
- **THEN** the validated namespaced state updates without creating a configuration revision

### Requirement: H3 UI contracts are migration facts only

The implemented H3 KMP shell, session owner, PluginContext and i18n mechanisms SHALL remain reusable. Backend/Custom top-level enumeration, Tool pages and fixed Host attack-result layout SHALL be atomically replaced by Host-owned run page, Consumer options and Provider source UI before production H6.

#### Scenario: H6 opens the Host run page

- **WHEN** production integration is requested
- **THEN** it is blocked until the replacement UI exact design is approved
