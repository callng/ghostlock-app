## ADDED Requirements

### Requirement: Diagnose waits for the revised H6 contract

The old H6 Diagnose migration target SHALL remain withdrawn. Diagnose SHALL migrate only after Host task entry/Consumer run page, applicable configuration repository, RunTransport, Payload/Finish, RunAttempt and logging adapters receive exact design, critic closure and user approval.

#### Scenario: Existing v1 remains production

- **WHEN** replacement prerequisites are incomplete
- **THEN** `diagnostic-v1` remains the sole production runtime and no partial v2 cutover occurs

### Requirement: Diagnose is an ordinary trusted builtin Consumer

Diagnose SHALL use the same installed-plugin directory, descriptor, dependency resolution, Content Module, ExtensionArea, services, configuration repository, OperationRegistry, native ownership and Host task entry/Consumer run page paths as imported trusted plugins. Builtin status SHALL change seed/update/removal policy only.

#### Scenario: Diagnose needs plugin native code

- **WHEN** its run enters the native operation
- **THEN** Diagnose Kotlin/JNA loads its declared library through PluginPaths and Host performs no special native binding

### Requirement: Diagnose validates the common attack lifecycle

Diagnose SHALL use the same frozen configuration/artifact inputs, Host-managed Payload/Finish, RunTransport control plane, RunAttempt durability, terminal/cleanup ordering and App UID/Shizuku carriers as other attack Consumers. It SHALL receive no special callback, result, log or Host-native path.

#### Scenario: Diagnose requests additional retries

- **WHEN** its worker reaches a declared decision point
- **THEN** the Host runtime modal answers through the common correlated RunTransport decision mechanism

### Requirement: Production cutover is atomic

After all replacement contracts and gates pass, one production cutover SHALL route Diagnose through the common v2 path and remove the v1 production owner. Until then, compatibility shims SHALL not create dual production authorities.

#### Scenario: Any replacement gate remains NOT_RUN

- **WHEN** cutover readiness is evaluated
- **THEN** v1 stays authoritative and the v2 Diagnose path remains non-production

#### Scenario: Cutover build is inspected

- **WHEN** Diagnose v2 becomes selectable in the App production task list
- **THEN** the same build has no reachable diagnostic-v1 production registration, Flow/DTO route or second result authority
