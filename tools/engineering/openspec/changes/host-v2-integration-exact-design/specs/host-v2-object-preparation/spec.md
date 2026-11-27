## ADDED Requirements

### Requirement: State, configuration and artifact have distinct stores

PersistentStateStore SHALL save small plugin state; ConfigurationManager SHALL save typed records/payloads; ArtifactManager SHALL save large file-backed bytes. Indexes SHALL be rebuildable where possible and corruption SHALL be isolated to the affected record/plugin.

Persistent state and typed configuration SHALL use `kotlinx.serialization` generated serializers and JSON; plugins SHALL NOT provide handwritten storage codecs.

#### Scenario: One configuration payload is corrupt

- **WHEN** ConfigurationManager cannot deserialize one record
- **THEN** it reports and isolates that record while unrelated state, configurations and artifacts remain available.

Importer/Exporter extensions SHALL convert external formats for a declared configuration type or backend-owned point; PreparationTool SHALL be able to publish the same typed value without an intermediate file.

Backend-specific configuration value classes SHALL be owned by the Backend contract/API module; providers and tools SHALL depend on that contract rather than making Backend depend on a provider implementation.

#### Scenario: Extractor produces a configuration

- **WHEN** the extractor returns a valid typed value
- **THEN** ConfigurationManager serializes it into the same store and query view used for package and user-imported configurations.

#### Scenario: UI imports through an exact Importer

- **WHEN** Backend or its embedded Provider selects an admitted importer from ConfigurationManager and the importer returns Success
- **THEN** Host validates and commits the typed value with that importer exact origin and returns only the final ConfigurationRef
- **AND WHEN** it returns Unsupported, Failed or Cancelled
- **THEN** no record or selection changes.

### Requirement: Configuration provenance is produced by its Host workflow

Public save SHALL create only a UserCreated origin bound by Host to the caller's exact Backend or Custom UI extension, or to null for Host management UI. PackageSeen, Importer, Preparation and fork origins SHALL be created only by their corresponding Host workflows; plugins SHALL NOT pass arbitrary ConfigurationOrigin to save.

#### Scenario: Backend UI directly saves a typed configuration

- **WHEN** a Backend UI calls save on its caller-bound ConfigurationManager
- **THEN** the committed record has UserCreated origin containing that Backend exact ref without the plugin supplying provenance.

#### Scenario: UI attempts to imitate preparation provenance

- **WHEN** ordinary plugin UI saves a value
- **THEN** the public contract offers no Package, UserImport, Preparation or UserFork origin parameter and Host does not classify it as one of those workflows.

Extractor SHALL publish a content/algorithm catalog whose algorithms carry complete surface/operation identities. Admission SHALL verify that each operation belongs to the Extractor surface and returns exactly the declared ConfigurationType value class. Its normal Preparation entry and Custom dynamic invocation SHALL reach the same typed algorithm implementation; only a valid Preparation terminal commit publishes or selects a ConfigurationRecord.

#### Scenario: Custom inspects and invokes extractor content

- **WHEN** Custom enumerates an Extractor catalog and calls one listed algorithm
- **THEN** OperationRegistry returns that algorithm's declared result without an intermediate file, and no configuration is persisted merely because Custom called it.

Package-origin records SHALL include exact plugin version/target/resource identity. Update/uninstall SHALL not silently replace their selection; user forks SHALL survive payload removal and active runs SHALL consume materialized snapshots.

Package configuration and artifact files SHALL be declared through typed core resource contributions referencing one existing module resource. Generic resources without such a contribution SHALL NOT silently enter the configuration/artifact catalog.

#### Scenario: Data-only package updates

- **WHEN** a new package version supplies a new profile resource
- **THEN** it appears as a new record while the old selection remains explicit until user/backend chooses or reports it missing.

### Requirement: Preparation commits only successful outputs

PreparationRunner SHALL execute the exact bean-declared request/result types on its Host-owned finite worker thread and publish one batch only after legal SUCCESS/current request, validation/digest checks and compare-revision selection all pass. Cancellation, failure, Host death recovery, malformed result, close failure or race SHALL publish nothing.

#### Scenario: Host dies before preparation commit

- **WHEN** the Host process dies after staging output but before a valid success commit
- **THEN** the next startup clears the uncommitted staging and ConfigurationManager exposes no new record or selection.

### Requirement: Preparation freezes request-declared inputs

The bean request class SHALL implement PreparationRequest. Start SHALL serialize a worker-owned request copy and freeze every ConfigurationRef and ArtifactRef enumerated by that copy before tool or scoped-service construction. PreparationContext SHALL expose only those frozen inputs. Missing, unavailable, type-mismatched or digest-mismatched inputs SHALL reject start, and unlisted nested refs SHALL have no live-manager fallback.

#### Scenario: Request lists an unavailable input

- **WHEN** UI starts a tool with a ConfigurationRef or ArtifactRef that cannot be snapshotted exactly
- **THEN** Host rejects start before constructing the tool or PREPARATION_SESSION services and publishes nothing.

#### Scenario: Nested request ref is enumerated

- **WHEN** a request stores a ref inside a nested DTO or collection and enumerates it through PreparationRequest
- **THEN** Host freezes it before tool construction and PreparationContext reads the immutable snapshot even if the source record changes later.

#### Scenario: Nested request ref is omitted

- **WHEN** a request contains a nested ref but does not enumerate it through PreparationRequest
- **THEN** PreparationContext refuses access to that ref and cannot fall back to current manager state.

### Requirement: Preparation owns all context resource leases

Every reader or writer created by PreparationContext SHALL be session-tracked. After execute returns or throws, Runner SHALL exact-once close context resources left open by the tool, then tool, scoped services and input snapshots. Any cleanup failure SHALL prevent commit, and terminal publication SHALL leave no input or context payload lease active.

#### Scenario: Tool leaks an input reader and then throws

- **WHEN** a tool opens an input artifact reader, omits close and then throws or is stopped
- **THEN** Runner closes that reader and its snapshot exactly once during cleanup, publishes nothing, and DataRuntime can close after the terminal session closes.

#### Scenario: Tool close also fails

- **WHEN** Runner first closes leaked context resources and tool close later fails
- **THEN** all remaining scope and input-snapshot cleanup is still attempted, the first failure retains later suppressed failures, and no success commit is published.

### Requirement: One data runtime publishes physically distinct payloads

Configuration and artifact payloads SHALL be exposed through one PluginDataRuntime query surface while remaining physically separated by type. Package resources SHALL stay in retained read-only plugin roots, configuration JSON SHALL use immutable configuration objects, and large artifacts SHALL use immutable file objects. A Host-owned commit catalog SHALL be the only publication and selection authority; derived indexes SHALL be rebuildable from it.

#### Scenario: Crash leaves finalized object without commit

- **WHEN** Host crashes after moving an immutable payload into its object pool but before publishing the commit manifest
- **THEN** no record or selection exposes that object, startup treats it as reclaimable orphan data, and unrelated committed batches remain visible.

#### Scenario: Package is uninstalled after it was observed

- **WHEN** a previously cataloged typed package resource is absent from the next PluginSet
- **THEN** its metadata and selection intent remain visible with unavailable payload, while user-owned records remain loadable.

#### Scenario: Artifact is deleted while a snapshot is open

- **WHEN** a user-owned artifact is tombstoned while a closeable snapshot or reader still holds its payload lease
- **THEN** new queries cannot open it, the existing owner remains readable, and physical bytes are reclaimed only after every lease closes.

### Requirement: Catalog commit identity has deterministic replay order

Each catalog commit SHALL carry one self-digest, unique id and sequence. Replay SHALL sort by sequence, allow gaps and isolate every candidate sharing a duplicate sequence or id; a gap SHALL NOT truncate all later commits.

Commit bytes SHALL use the H4 canonical UTF-8 JSON form. Self-digest SHALL hash the full canonical commit object with the selfDigest field omitted; verification SHALL also require the stored bytes to equal the canonical full object with that digest present.

#### Scenario: Catalog has duplicate sequence and a later gap

- **WHEN** two manifests claim one sequence and a later otherwise valid independent commit has a higher non-contiguous sequence
- **THEN** both duplicate candidates are isolated, the gap is not treated as global truncation, and the later commit applies only if its explicit preconditions match.

#### Scenario: Commit digest excludes only its own field

- **WHEN** any sequence, id, event or payload digest changes without recomputing selfDigest, or the stored JSON is not the canonical full encoding
- **THEN** replay isolates that commit before evaluating its events.

### Requirement: Catalog events apply as one preconditioned batch

Record create, PackageSeen, tombstone and selection events SHALL carry their H4-defined exact prior-state and payload conditions. Replay SHALL validate every event before applying the commit all-or-none. A rejected commit SHALL NOT mutate state; each later commit SHALL be evaluated against the resulting state and apply only when all its own conditions match.

#### Scenario: Bad create is followed by dependent and independent commits

- **WHEN** a create commit references a missing payload, a later tombstone or selection depends on that record, and another later commit creates an unrelated record
- **THEN** the bad create and dependent commits are isolated as whole batches while the unrelated record is recovered.

#### Scenario: Bad tombstone does not partially apply its batch

- **WHEN** one tombstone targets a missing or metadata-mismatched record in a commit that also contains otherwise valid events
- **THEN** none of that commit's events apply, and later independent commits are still evaluated normally.

### Requirement: H4 preparation owns its finite worker thread

PreparationRunner SHALL execute tool Kotlin orchestration and PREPARATION_SESSION services on a Host-owned finite worker thread. H5 SHALL provide transport only for child Operations invoked by the tool; it SHALL NOT introduce a second Preparation owner or alter commit authority.

#### Scenario: Extractor transport is not installed

- **WHEN** a preparation tool requires an H5 child Operation whose platform transport is unavailable
- **THEN** that Operation fails without a successful PreparationResult, the H4 session publishes nothing, and Host does not pretend that the extractor ran locally.

#### Scenario: Extractor child Operation dies

- **WHEN** the H5 RunHost child dies after the preparation tool invoked an extractor Operation
- **THEN** the tool cannot produce a valid successful commit, H4 exposes a non-published UNKNOWN terminal when the external effect is uncertain, and no local fallback or automatic retry occurs.

### Requirement: Preparation child Operation is synchronous and subordinate

H5 SHALL add synchronous `PreparationContext.invokeOperation(executionDomain, call)`. It SHALL run the same OperationRegistry and RUN_SESSION service used by other callers, use only the parent's frozen inputs, wait through child cleanup and return one result. It SHALL expose no registry/job, live-manager fallback or catalog publication authority.

#### Scenario: Parent stop races a child extractor call

- **WHEN** Preparation stop is requested while `invokeOperation` is waiting for its child
- **THEN** the tool and child receive idempotent stop at most once, the child closes before H4 context/tool/scope/input cleanup continues, and no result is published merely because the child later reports success.

### Requirement: Preparation artifacts remain staged until batch commit

Preparation artifact writers SHALL seal only Host-owned staging tokens, never published ArtifactRefs. The result token set SHALL exactly match the sealed set before Host publishes configuration, artifact and selection together.

#### Scenario: Tool seals artifact then loses selection race

- **WHEN** the tool returns SUCCESS after its expected selection revision became stale
- **THEN** no ArtifactRef or configuration record becomes queryable, selection stays unchanged and Host clears staging.

### Requirement: Preparation state is observable without polling

PreparationManager SHALL enumerate admitted exact tools and return a Host-owned session for one typed request. The session SHALL expose read-only state, suspend completion, at-most-once stop and explicit close; it SHALL NOT require caller polling or expose catalog/staging writers.

#### Scenario: User stops a preparation

- **WHEN** UI requests stop while execute is active
- **THEN** Host forwards requestStop at most once, marks any late success non-current, waits for tool/service cleanup, publishes no output, and exposes one terminal completion to awaiters.
