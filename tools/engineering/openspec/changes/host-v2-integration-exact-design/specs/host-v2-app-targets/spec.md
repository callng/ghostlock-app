## ADDED Requirements

### Requirement: KMP extraction is limited to plugin shell contracts

Shared App code SHALL contain Compose plugin shell/i18n/common state only; Android/Desktop adapters remain platform-owned. Plugins use responsive UI and target declarations rather than Host-specific module knowledge.

#### Scenario: Desktop lacks an Android adapter

- **WHEN** plugin UI runs in Desktop Host
- **THEN** the shared shell is available but Android-only picker/process services are not advertised.
