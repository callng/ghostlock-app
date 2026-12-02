## ADDED Requirements

### Requirement: H5 runtime mechanisms remain migration assets

The exact dependency closure, verified materializer, PluginPaths, independent loaders, scoped services, OperationRegistry, finite run session and reverse cleanup implemented by H5 SHALL remain reusable. Backend-primary-result, typed-JSON snapshot and no-transport assumptions SHALL NOT define production H6.

#### Scenario: H6 starts implementation

- **WHEN** a production run contract is requested
- **THEN** it waits for the approved Consumer, configuration repository, Payload/Finish, RunAttempt and RunTransport exact design

### Requirement: Frozen runs contain every execution authority

Host SHALL freeze the Consumer request, authoritative configuration/artifact file snapshots, Host-managed Payload/Finish, canonical locale and the exact plugin/module dependency closure with identities, digests and loader order. Destination SHALL revalidate and materialize only this closure before any RUN_SESSION service or native entry.

#### Scenario: Plugin selection changes after freeze

- **WHEN** a later PluginSet selects a new version
- **THEN** the active run continues with its retained exact closure and immutable files

#### Scenario: Repository revision changes after Run

- **WHEN** Host has frozen Q and its generated ref collector against one catalog snapshot
- **THEN** worker consumes only the leased exact file revisions and Host-frozen Payload/Finish; no second ref list or mutable Document becomes an authority

### Requirement: Existing Android carriers remain transport inputs

Android SHALL map `HOST` and `SHIZUKU_SHELL` to the existing App UID and Shizuku `IRunHost` lifecycles. Both SHALL receive exact metadata and read-only PFD-backed files, build a private digest-checked workspace and run the same plugin runtime. Desktop topology SHALL remain platform-private and SHALL NOT become another execution domain.

#### Scenario: Shizuku cannot read app-private paths

- **WHEN** Host prepares a shell-domain run
- **THEN** the worker copies verified PFD contents into its private workspace instead of resolving source paths

### Requirement: Plugin owns all native binding

Only plugin Kotlin/JNA code SHALL load or call declared native libraries resolved beneath its verified module workspace. Host SHALL provide PluginPaths and lifecycle ownership but SHALL NOT bind plugin SOs or expose Host-owned JNA objects.

#### Scenario: Plugin requests undeclared native library

- **WHEN** its module asks for an unowned logical library name
- **THEN** resolution fails before a path or native handle is returned

### Requirement: OperationRegistry routes only published operations

OperationRegistry SHALL admit only generated descriptors/dispatchers tied to the same RUN_SESSION implementation, enforce execution domain and frozen-resource membership before provider entry, invoke an entered call at most once and retain minimal operation facts without request/result secrets.

#### Scenario: Process dies after native entry

- **WHEN** no valid operation outcome survives
- **THEN** Host records UNKNOWN effect, preserves independent cleanup facts and never retries automatically

### Requirement: Attack root execution includes Payload and Finish

An attack Consumer's public root Operation SHALL remain callable by Custom but SHALL NOT alone equal product success. At the root execution point the attack coordinator SHALL execute the Host-frozen Payload and then apply the common Finish contract; surviving product facts plus cleanup determine terminal outcome.

#### Scenario: Core operation completes but Finish fails

- **WHEN** cleanup or Finish cannot establish a legal terminal
- **THEN** Host does not report product success merely from the operation result

#### Scenario: Custom calls the same public Operation

- **WHEN** Custom invokes the published root Operation outside a Host attack run
- **THEN** its Operation outcome does not by itself publish a product-success terminal

### Requirement: RunTransport is a control plane

RunTransport SHALL carry cancellation/termination, correlated typed decision request/response, necessary phase/progress and one terminal. Configuration/artifact payload bytes SHALL use the workspace/PFD path, and logs SHALL use the logging path; neither SHALL be duplicated into RunTransport.

#### Scenario: Retry threshold requires user input

- **WHEN** the worker emits a continue-or-cleanup-stop decision
- **THEN** the Consumer controller answers one correlated choice or the frozen conservative fallback terminates the wait

#### Scenario: UI disappears during a pending decision

- **WHEN** no matching typed response arrives before the frozen absolute deadline, or the UI/Host is lost
- **THEN** worker stops additional dangerous retries and enters safe cleanup; duplicate, late or foreign-run responses have no effect

#### Scenario: Progress or callback delivery is lost

- **WHEN** phase/progress or terminal notification cannot be delivered
- **THEN** progress never becomes product evidence and Host reads the sole identity-bound durable terminal snapshot or records UNKNOWN

### Requirement: STARTED acknowledgment precedes dangerous entry

The worker SHALL obtain an identity-bound synchronous STARTED durability acknowledgment through the control channel before dangerous entry. That acknowledgment SHALL NOT act as a terminal, product fact or log record.

#### Scenario: App cannot commit STARTED

- **WHEN** the Host durable transaction fails or no ACK returns
- **THEN** the worker does not enter the attack and no log or callback substitutes for the missing marker

### Requirement: RunAttempt survives abrupt process loss

Host SHALL durably record STARTED before dangerous attack entry and a legal terminal only after all required facts and cleanup survive. Startup SHALL reconcile a STARTED attempt without terminal as `ABRUPT_END_UNKNOWN` without inferring configuration validity.

#### Scenario: Device reboots mid-run

- **WHEN** the next launch finds no legal terminal
- **THEN** it exposes unknown abrupt end and does not invent success, failure attribution or retry

#### Scenario: STARTED confirmation fails

- **WHEN** worker cannot obtain durable Host confirmation before dangerous entry
- **THEN** it does not enter the attack, and a callback or log cannot substitute for STARTED

#### Scenario: App restarts while Shizuku worker is still active

- **WHEN** a matching worker and terminal authority remain reachable
- **THEN** Host retains STARTED and resumes observation before deciding whether the attempt is abrupt

### Requirement: Runtime cleanup is finite and ordered

Run stop SHALL be cooperative, idempotent and non-polling. Destination SHALL attempt reverse cleanup of invocation, dispatchers, RUN_SESSION services, extension/service roots, loaders and workspace; one terminal is published only after every cleanup owner was attempted.

#### Scenario: Service close fails

- **WHEN** a later owner still needs cleanup
- **THEN** cleanup continues, preserves ordered failure facts and publishes no early terminal
