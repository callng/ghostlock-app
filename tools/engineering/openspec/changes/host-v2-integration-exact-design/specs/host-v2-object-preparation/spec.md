## ADDED Requirements

### Requirement: Host owns physical storage and catalog primitives

Host SHALL own controlled directories, package-root retention, metadata database/catalog transactions, picker integration, staging, digest verification, atomic commit/rename and corruption isolation. It SHALL expose these primitives to admitted configuration repositories without interpreting configuration fields or becoming the CRUD/serialization authority.

#### Scenario: Repository commits edited configuration

- **WHEN** it supplies staged bytes and projected metadata in one valid transaction
- **THEN** Host atomically publishes the file record and catalog change or publishes neither

### Requirement: Configuration type owner supplies repository semantics

The configuration type owner's repository SHALL implement create/read/update/delete, bytes-to-Document and Document-to-bytes conversion, validation, import/export, structured edit/fork and metadata projection. Host SHALL invoke that repository through its declared type and SHALL NOT add a parallel generic typed-JSON authority.

#### Scenario: UI imports a configuration file

- **WHEN** the owning repository accepts the selected bytes
- **THEN** the same repository validates and commits them into the unified typed view

### Requirement: One catalog covers package and Host-owned records

Package-backed resources, imports, Middleware results and user-edited forks SHALL be queryable together while preserving physical origin. Package records remain read-only in retained installation roots; editing creates a Host-owned fork. Uninstall SHALL make package records unavailable without deleting Host-owned records.

#### Scenario: Package provider is removed during an active run

- **WHEN** a run already owns an immutable snapshot
- **THEN** that snapshot remains readable while later catalog queries show the package record unavailable

### Requirement: Preparation follows AUTO and PINNED semantics

For 43499 `AUTO`, the Host source flow SHALL first select a compatible verified/preferred record for the exact target fingerprint. If no match exists, Host SHALL offer compatible source Providers; Host SHALL not impose a universal preparation call. `PINNED` SHALL resolve only the exact fixed ref and block when missing.

#### Scenario: Extraction returns a recoverable partial

- **WHEN** required attack fields remain incomplete
- **THEN** the repository may preserve a labeled draft for editing/export but the Consumer cannot execute it

### Requirement: Host passes Provider output to its type owner

A 43499 Provider SHALL return a typed Document to the Host source flow; Host SHALL pass it to its type owner repository without interpreting fields. Host SHALL obtain warning confirmation before repository commit. A complete valid result is committed and selected; a recoverable partial is committed only as an attack-ineligible draft; total failure commits no normal record.

#### Scenario: Provider returns warnings

- **WHEN** the 43499 Provider returns a complete Document with warnings
- **THEN** Host requests confirmation before repository commit, and rejection publishes nothing.

### Requirement: Preparation and repository commits own finite resources

Middleware/Tool execution SHALL use frozen declared input snapshots and finite session ownership. Staging writers, readers, services and snapshots SHALL be closed in reverse order; cancellation, malformed result, stale selection race or cleanup failure SHALL not publish a normal configuration or artifact.

#### Scenario: Tool seals output then cleanup fails

- **WHEN** any owned cleanup step fails before atomic publication
- **THEN** Host clears staging, keeps catalog/selection unchanged and reports the terminal uncertainty

### Requirement: Run history is separate from configuration validity

Host SHALL durably store RunAttempt metadata separately from
  configuration bytes and repository validation. Only a surviving
  legal terminal for the same exact target MAY update
  last-known-success/preferred metadata. Startup SHALL first reconcile
  an identity-matching complete reboot handoff from its retained
  destination workspace through the existing product projector and the
  same RunAttempt CAS; when no legal terminal or complete handoff
  survives, the attempt becomes `ABRUPT_END_UNKNOWN`.

#### Scenario: Attack panics before returning and no legal handoff survives

- **WHEN** no legal terminal or identity-matching complete reboot handoff
  survives reboot
- **THEN** the attempt is unknown and the configuration record is
  neither rejected nor permanently verified
#### Scenario: Legal reboot handoff survives before terminal callback
- **WHEN** the retained script result matches the attempt identity and
  passes the existing complete-result validator with `handoff=1`
- **THEN** the existing projector and attempt CAS persist
  `REBOOT_REQUESTED` before releasing the result/workspace lease; no
  second terminal authority is created

### Requirement: H4 direct-value contracts are migration facts only

Existing H4 storage/catalog implementation MAY be reused behind the new primitives, but Host-owned typed JSON, PreparationTool direct Document publication and old Importer/Exporter ownership SHALL NOT be extended into production H6.

#### Scenario: H6 requests configuration access

- **WHEN** production wiring begins
- **THEN** it waits for the repository exact contract and atomically migrates every caller without a second authority
