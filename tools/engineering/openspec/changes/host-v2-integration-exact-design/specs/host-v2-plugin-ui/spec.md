## ADDED Requirements

### Requirement: Host composes plugin-owned responsive UI

Host SHALL provide KMP shell/context and load eligible Compose extensions. Plugins own field semantics/layout; backend code queries/embeds provider extensions; Host creates no schema fallback.

#### Scenario: Provider offers its own settings UI

- **WHEN** a backend selects that provider extension
- **THEN** backend-owned Compose embeds the provider-owned Compose content using the shared Host context.

### Requirement: Platform support is declared and real

Android/Desktop Host SHALL expose only implemented platform services; unsupported plugin target/runtime SHALL be unavailable before entry creation.

#### Scenario: Android-only backend is viewed on Desktop

- **WHEN** Desktop resolves the installed plugins
- **THEN** the incompatible backend extension is unavailable before its UI or runtime class is instantiated.
