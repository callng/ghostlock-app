## ADDED Requirements

### Requirement: Cross-component values are immutable and closed

The system SHALL exchange only immutable `PluginValue` null/bool/signed/unsigned/decimal/string/bytes/list/object values plus Document/Artifact handles for larger or streamed content. Object keys SHALL be unique and deterministically ordered; implementation objects SHALL NOT cross component classloaders.

#### Scenario: A capability returns a plugin-private object

- **WHEN** an implementation attempts to return an arbitrary JVM, JNA or native wrapper instead of an SDK value/handle
- **THEN** the boundary rejects it as contract violation and closes any partially created lease.

### Requirement: One public codec owns the canonical value wire

`:plugin:api` SHALL own the only canonical binary codec/bytes and lifecycle-scoped handle resolver used by Host transport, UI bridge, testkit and plugins. No layer SHALL copy a second canonical binary codec. The separately specified WebUI tagged JSON projection SHALL remain an explicit projection and SHALL NOT replace binary authority.

#### Scenario: A canonical value contains an Artifact descriptor

- **WHEN** another lifecycle decodes that value
- **THEN** the shared codec asks the current scoped resolver for a fresh authorized handle, fails closed on missing or mismatched identity, and never treats the descriptor as storage authority.

### Requirement: Document and Artifact handles carry exact identity and caller-owned reads

The system SHALL expose schema/kind, content SHA-256, provenance, target facts and immutable object id. Each open SHALL return a new caller-close stream/channel; materialized files SHALL be read-only, lifecycle-bound leases and SHALL NOT transfer ownership of Host storage.

#### Scenario: A handle content digest changes or its lease is closed

- **WHEN** reopen verification disagrees or a caller reads after close
- **THEN** access fails closed and the stale/corrupt object cannot enter preparation or runtime.

### Requirement: Preparation publication is atomic

The system SHALL create Document/Artifact outputs through a begin-write/publish/abort owner. Publish SHALL validate declared output id, schema/kind, target and content digest before returning an immutable handle; close without publish SHALL abort and remove only that owned transient.

#### Scenario: A job fails after writing half an output

- **WHEN** no successful publish occurs
- **THEN** no catalog-visible handle is created and reverse cleanup removes the partial owned transient.

### Requirement: Host Object Store shares the object data plane, not management authority

The system SHALL implement package resources, user imports, preparation outputs and runtime temporaries through one Host-owned Object Store. Plugins SHALL use the same handle, writer, batch and publisher contracts for every origin. Enumeration, lookup-by-id, deletion, pinning, retention, path management and GC SHALL remain Host-internal.

#### Scenario: A plugin asks to open an arbitrary object id

- **WHEN** that object was not granted through its lifecycle context
- **THEN** no public API performs the lookup or reveals whether the object exists.

### Requirement: Preparation records are persistent and content-bound

Host SHALL persist records binding exact producer/job, ordered input and parameter digests, outputs, provider revision and provenance. It SHALL separately bind the selected record to stable context and a plugin-declared selection slot. A later scoped UI restore SHALL issue fresh handles only after revalidation. A UI session revision SHALL prevent stale completion but SHALL NOT replace persistent cache facts.

#### Scenario: A prepared profile is reused after application restart

- **WHEN** exact package roots, target, trust, ordered input/parameter digests and referenced output objects still match
- **THEN** Host may restore the preparation record and issue fresh lifecycle handles without rerunning extraction; any mismatch makes the record stale rather than silently substituting another object.

#### Scenario: A persistent preparation record becomes stale

- **WHEN** any package root, trust, target, input, parameter or output validation no longer matches
- **THEN** Host atomically removes it from the reusable index and releases its output GC roots; retained audit metadata holds no object lease.

#### Scenario: An object loses every authoritative reference

- **WHEN** no package resource, preparation record, UI snapshot or active cutoff lease references it
- **THEN** Host may collect it without exposing a plugin-visible delete or GC operation.

### Requirement: Ordinary and Custom capability discovery remain distinct

The system SHALL make `DependencyView` non-enumerable by manifest dependency id and distinguish callable capability bindings from immutable static Document/Artifact bindings. Custom `CapabilityDirectory` SHALL enumerate only trusted, target-compatible `CUSTOM_CALLABLE` capability exports frozen for that session.

#### Scenario: Ordinary backend attempts global capability discovery

- **WHEN** it lacks a declared dependency id
- **THEN** no API reveals installed packages or Custom exports; only Custom Executor may enumerate its frozen directory.

### Requirement: Static dependency binding is code-free

Opening a capability SHALL return a lifecycle-bound handle with an exact descriptor and contract version. Opening a static dependency SHALL return only exact immutable Document/Artifact handles and SHALL NOT construct provider code.

#### Scenario: A provider consumes a static profile pack

- **WHEN** its declared dependency mode is `STATIC`
- **THEN** it receives the frozen exact resource handles and cannot invoke that slot as a capability.

### Requirement: Raw memory is an explicit typed standard capability

The system SHALL define a standard raw-memory contract for address spaces, bounded absolute reads/writes, owned regions and partial-transfer/native-error facts. A checked SDK adapter SHALL own the generic exact export handle before exposing typed operations. Close SHALL release owned resources but SHALL NOT claim rollback of arbitrary completed writes.

#### Scenario: Custom writes a specified kernel address

- **WHEN** a trusted loaded export advertises writable kernel address space and the script requests an aligned bounded write
- **THEN** the export performs or rejects the exact write and returns transferred length/native status; Host does not perform the native write or retain its pointer.

### Requirement: Unknown raw-memory cleanup remains auditable

A child `FREE_UNKNOWN` SHALL never be retried. The first parent close SHALL surface aggregate cleanup failure preserving the uncertainty. The Host-owned generic capability handle SHALL retain the authoritative operation, token, completion, effect and close ledger; v2 SHALL expose no global cleanup-query SPI to plugins.

#### Scenario: Region free returns an unknown effect before parent close

- **WHEN** the adapter records `FREE_UNKNOWN` and the caller later closes the parent
- **THEN** the token is not retried, parent close cannot report silent success, and the aggregate cleanup failure plus Host capability ledger preserve the uncertain ownership fact.

### Requirement: Value resource limits are explicit and queryable

The system SHALL expose the current value depth/node/string/byte/encoded-size budget to callers, guarantee the SDK minimum budget, and use Document/Artifact handles above it. Resource exhaustion SHALL be a closed error without a partial capability or Host operation side effect.

#### Scenario: WebUI sends a value beyond the active budget

- **WHEN** depth or encoded size exceeds the session limits
- **THEN** decoding fails before handler invocation and the Custom session remains governed by its declared error policy.
