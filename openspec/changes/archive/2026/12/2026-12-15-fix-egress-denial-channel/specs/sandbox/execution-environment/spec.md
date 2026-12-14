# Spec Delta

## MODIFIED Requirements

### Requirement: Denial findings readable through the port
The `TaskExecutionEnvironment` port SHALL expose the environment's egress denial findings as structured findings, so consumers reach denials through the contract without knowing the adapter. Each finding SHALL be paired with its source-assigned identity — the id of the guard start that recorded it and the sequence number that start assigned — so consumers can merge re-reads idempotently. The port SHALL expose no read position and SHALL accept none.
**Implements**: FR1, NFR-R1 of fix-denial-report-attachment; FR7 of fix-denial-attribution-durability; FR3, FR10, NFR-R1 of fix-egress-denial-channel

#### Scenario: Sandboxed environment surfaces its guard denials
- **WHEN** a consumer holding the port type asks a sandboxed environment for denial findings after a round with a denied request
- **THEN** it receives the structured denial findings recorded by the guard, each paired with its source-assigned identity, without downcasting to any adapter type

#### Scenario: Guard-less environment reports no denials
- **WHEN** a consumer asks a host (non-sandboxed) environment for denial findings
- **THEN** it receives an empty list

#### Scenario: Unreadable denial log degrades to empty
- **WHEN** the guard's denial log is missing or unreadable at read-back time
- **THEN** the port returns an empty list and the round completes normally

#### Scenario: An unreadable denial source fails no attempt and no report
- **WHEN** the denial source is missing or unreadable when an attempt is recorded and its report is built
- **THEN** the attempt and the report carry an empty denial list, and neither fails because of the denial source

#### Scenario: A delegating view forwards the denial surface
- **WHEN** the factory reads denial findings through a delegating view of the port over a guard-backed environment
- **THEN** the delegate's real answer comes back — never the interface default

#### Scenario: The port carries no read position
- **WHEN** a consumer holds the port type
- **THEN** the port offers no operation that returns a denial read position and none that accepts one

## REMOVED Requirements

### Requirement: Denial read position survives the process
**Reason**: A box serves one attempt (ADR 0021), so a committed position never names the guard a later environment reads; design D10 and D11 of fix-egress-denial-channel remove the position from the port. Fate of each scenario:
- "A resumed lease reports only its own rounds' denials" — dropped (D10): no environment is attached to an earlier lease's guard. What holds is `sandbox/sandbox-egress`, "A new box's source is read from its beginning".
- "A cursor from another denial source is ignored" — dropped (D10): no cursor is offered.
- "Guard-less environment has no cursor" — dropped (D11): no environment has one; "Guard-less environment reports no denials" stays.
- "A delegating view forwards the denial surface" — moved, title kept, to "Denial findings readable through the port" in this capability.
- "A reattached box carries the recorded position" — dropped (D10): the resume reads a kept guard from its beginning and merges by identity, `sandbox/sandbox-egress`, "A kept guard is read without a position".
- "The offer is read when the box is built, not when the run was assembled" — dropped (D11): no offer exists.
- "Every box build carries the offer" — dropped (D11).
- "No separate offering step exists" — dropped (D11).
- "The cursor round-trip runs through the production delegating view" — dropped (D10); the delegating view's forwarding is kept by "A delegating view forwards the denial surface".
**Migration**: An adapter implementing the port deletes its cursor accessor and its restore method; a consumer reads denial findings only.
