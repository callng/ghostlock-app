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

Extractor SHALL publish a content/algorithm catalog whose algorithms carry complete surface/operation identities. Admission SHALL verify that each operation belongs to the Extractor surface and returns exactly the declared ConfigurationType value class. Its normal Preparation entry and Custom dynamic invocation SHALL reach the same typed algorithm implementation; only a valid Preparation terminal commit publishes or selects a ConfigurationRecord.

#### Scenario: Custom inspects and invokes extractor content

- **WHEN** Custom enumerates an Extractor catalog and calls one listed algorithm
- **THEN** OperationRegistry returns that algorithm's declared result without an intermediate file, and no configuration is persisted merely because Custom called it.

Package-origin records SHALL include exact plugin version/target/resource identity. Update/uninstall SHALL not silently replace their selection; user forks SHALL survive payload removal and active runs SHALL consume materialized snapshots.

#### Scenario: Data-only package updates

- **WHEN** a new package version supplies a new profile resource
- **THEN** it appears as a new record while the old selection remains explicit until user/backend chooses or reports it missing.

### Requirement: Preparation commits only successful outputs

PreparationRunner SHALL execute the exact bean-declared request/result types in a disposable worker and publish one batch only after legal SUCCESS/current request, validation/digest checks and compare-revision selection all pass. Cancellation/failure/death/malformed result/close failure/race SHALL publish nothing.

#### Scenario: Extractor worker dies

- **WHEN** the worker dies after staging output but before a valid success commit
- **THEN** ConfigurationManager does not publish or select the staged configuration.

### Requirement: Preparation artifacts remain staged until batch commit

Preparation artifact writers SHALL seal only Host-owned staging tokens, never published ArtifactRefs. The result token set SHALL exactly match the sealed set before Host publishes configuration, artifact and selection together.

#### Scenario: Tool seals artifact then loses selection race

- **WHEN** the tool returns SUCCESS after its expected selection revision became stale
- **THEN** no ArtifactRef or configuration record becomes queryable, selection stays unchanged and Host clears staging.
