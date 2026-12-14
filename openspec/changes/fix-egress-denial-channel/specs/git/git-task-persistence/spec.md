# Spec Delta

## ADDED Requirements

### Requirement: A recorded read position is ignored
No document the factory writes SHALL carry a denial read position. A `state.json` or a `task.json` that carries one, written before this requirement, SHALL parse under contract v1 with the position ignored.
**Implements**: FR10, NFR-R2 of fix-egress-denial-channel
**Notes**: The field was `egressCursor`; a reader that meets it treats it as any unknown field.

#### Scenario: A state file carrying a read position stays readable
- **WHEN** a `state.json` with an `egressCursor` field is read
- **THEN** it parses under contract v1 and the position, attempts and usage a reader reconstructs equal those of the same file without the field

#### Scenario: A task file carrying a read position stays readable
- **WHEN** a `task.json` with an `egressCursor` field is read on resume
- **THEN** it parses under contract v1 and no behavior depends on the field

#### Scenario: No written document carries a read position
- **WHEN** a round commit, a lifecycle commit, a decision append or a pending commit rewrites `state.json` or `task.json`, in host mode or in container mode
- **THEN** the written document has no `egressCursor` field, whatever the tip's document carried

#### Scenario: An identity of the earlier shape stays readable
- **WHEN** a document records a denial whose identity pairs a container id with a daemon timestamp
- **THEN** it parses under contract v1 and the denial keeps that identity

### Requirement: Check denials in the state file
Each check result in `state.json` SHALL carry a denials list of the shape attempt denials have, additive under contract v1, and a pending poll entry SHALL carry the denials of the requests of its check that answered `pending`. The lists SHALL influence no derived field.
**Implements**: FR15 of fix-egress-denial-channel

#### Scenario: A check's denials persist with its result
- **WHEN** an attempt whose check was refused a destination is committed to the task branch
- **THEN** that check's entry in `state.json` carries the denial, and the attempt's own denials list does not

#### Scenario: A state file without check denials stays readable
- **WHEN** a state file whose check results and pending polls carry no denials field is read
- **THEN** it parses under contract v1 with those lists read as empty

#### Scenario: A pending poll keeps its requests' denials
- **WHEN** a check's request answers `pending` after a denial and the pending record is committed
- **THEN** the pending poll entry carries the denial, and the check's result carries it once the check is answered

### Requirement: Consult denials in the state file
A recorded consult in `state.json` SHALL carry a denials list of the shape attempt denials have, additive under contract v1. The list SHALL influence no derived field.
**Implements**: FR20 of fix-egress-denial-channel

#### Scenario: A consult's denials persist with its record
- **WHEN** an asking round whose consult was refused a destination is committed to the task branch
- **THEN** the consult's entry on that round's stop carries the denial, and the attempt's own denials list does not

#### Scenario: A state file without consult denials stays readable
- **WHEN** a state file whose recorded consult carries no denials field is read
- **THEN** it parses under contract v1 with that list read as empty

### Requirement: Interrupted-round denials in task.json
`task.json` SHALL carry the denials of rounds no record reports as a list of its own, each entry once by its identity. Every later rewrite of the document, in host and in container mode, SHALL keep the list. The list SHALL influence no derived field.
**Implements**: FR16, NFR-R4 of fix-egress-denial-channel

#### Scenario: An entry is held once
- **WHEN** a denial whose identity the list already holds is offered to it
- **THEN** the list is unchanged

#### Scenario: A later rewrite keeps the list
- **WHEN** a lifecycle commit of either mode rewrites a `task.json` that holds the list
- **THEN** the rewritten document holds the same list

#### Scenario: A task file without the list stays readable
- **WHEN** a `task.json` with no such field is read
- **THEN** it parses under contract v1 with the list read as empty

#### Scenario: The list changes no reconstructed field
- **WHEN** two `task.json` documents differ only in the list
- **THEN** the task state a reader reconstructs from them is equal

### Requirement: The denials commit
The interrupted-round denials SHALL be appended by a denials commit: a lifecycle commit of the factory's own that rewrites `task.json` and no other path, stands on the branch tip and lands with its register in one ref transaction, the register moving over a range above it only when that range passed its judgement. It SHALL record no outcome and move no position, and SHALL never be written on a registered commit that is an interrupted verification or holds no envelope.
**Implements**: FR16, FR17, NFR-R4 of fix-egress-denial-channel

#### Scenario: The denials commit appends the list
- **WHEN** a settlement read a kept guard holding a denial the registered commit does not report
- **THEN** the denials commit writes that denial into the list, with its identity, and changes no other path

#### Scenario: An entry is appended once
- **WHEN** a settlement reads a denial whose identity the list already holds
- **THEN** no commit is written

#### Scenario: The denials commit changes no shape
- **WHEN** a denials commit lands on a registered commit
- **THEN** the branch classifier answers for it the shape it answered for the commit below, and the next pickup acts as it would have on that commit

#### Scenario: A denials commit on a tip above its register
- **WHEN** the branch tip is above the register by a mid-round harvest and a kept guard holds a denial no record reports
- **THEN** the denials commit stands on the tip, keeps the harvested content, and the register names it

#### Scenario: No denials commit lands on a snapshot
- **WHEN** the registered commit is an interrupted verification and a kept guard holds a denial no record reports
- **THEN** the registered commit is unchanged and the verification is still recognised

## MODIFIED Requirements

### Requirement: Attempt denials in the state file
Each attempt record in `state.json` SHALL carry a denials list — structured findings recorded by the environment's egress guard during that attempt's round — separate from check results. The list SHALL NOT participate in the attempt's result, the stage's overall verdict, or the prior-failure feedback of a retry.
**Implements**: FR2, FR4 of fix-denial-report-attachment; FR7 of fix-denial-attribution-durability; FR3 of fix-egress-denial-channel

#### Scenario: Denials persist with the attempt
- **WHEN** a round with a guard denial is committed to the task branch
- **THEN** the attempt's entry in `state.json` carries the denial finding and its identity, and the attempt's result is unchanged by its presence

#### Scenario: Pre-existing state files stay readable
- **WHEN** a state file written before this contract addition is read
- **THEN** it parses under contract v1 with every attempt's denials read as empty

#### Scenario: Denials never feed retries
- **WHEN** an attempt with denials fails on a check and the stage retries
- **THEN** the feedback context of the retry contains only the check findings, not the denials

#### Scenario: A denial's identity is kept when known and when unknown
- **WHEN** a denial entry is recorded in an attempt's denials list
- **THEN** it carries the id of the guard start that recorded it paired with the record's sequence number when the source assigned one, and an entry without an identity is kept, its identity read as unknown

### Requirement: Host envelope reads resolve at the branch tip
In host mode, every read of a factory-owned `.gnomish-task/` file that a decision rests on — the resume bootstrap's `task.json`, the recorded `state.json` a resume or a completion reads back, and the current content a lifecycle rewrite carries forward (the pending-write marker clear, the decision append) — SHALL resolve at the branch tip the task worktree has checked out, never at the working-tree file.
**Implements**: FR1, FR2, FR5, FR9, NFR-R2 of fix-envelope-medium; FR10 of fix-egress-denial-channel
**Notes**: The working tree is where the next envelope version is staged for its commit; it is not a medium any reader consults for the current one.
**Notes**: The one spelling of the envelope's path names (the state directory, its two files, the decisions subdirectory) is `EnvelopePaths` in `:domain`, the lowest module every reader depends on.

#### Scenario: A stale worktree does not change what resume reads
- **WHEN** a previous process left the worktree without `.gnomish-task/` (a staged removal it
  never committed) while the branch tip still carries a `Completed` envelope
- **THEN** resume reads the `Completed` envelope from the tip, classifies the branch as a
  finished task awaiting cleanup, and routes to the completion finish — not to the delivered
  path

#### Scenario: A half-written worktree file is never carried forward
- **WHEN** a lifecycle rewrite runs over a worktree whose `state.json` differs from the tip's
- **THEN** the rewrite takes no field from the working-tree file, and the commit that lands is
  what the tip plus the rewrite imply

#### Scenario: Absence and unavailability are distinct answers
- **WHEN** the tip carries no `task.json`
- **THEN** the reader reports absence and the caller routes to the delivered recovery
- **WHEN** the read is cut off before git exits
- **THEN** the reader reports unavailability and no route is taken on that answer

#### Scenario: Every medium addresses the envelope by one spelling
- **WHEN** the host tip reader, the container tip reader and the shape classifier name the
  envelope's files
- **THEN** all three resolve the same path constants, so a renamed envelope file changes one
  declaration and every reader follows

#### Scenario: A hand-typed envelope path fails the build
- **WHEN** a production source outside the owner spells `.gnomish-task`, `task.json` or
  `state.json` as a literal
- **THEN** the build fails naming the file and the owner to use instead

## REMOVED Requirements

### Requirement: Denial cursor in the state file
**Reason**: The denial read position is no longer durable state (design D10 of fix-egress-denial-channel): a box serves one attempt, so a committed position never names a guard a later round reads. Fate of each scenario:
- "The cursor is committed with the attempt it delimits" — dropped (D10).
- "Resume continues the delta instead of replaying it" — dropped (D10): no round reads a guard an earlier round read.
- "A state file written before the cursor existed stays readable" — dropped (D10): no reader looks for the field; a file with it is covered by "A state file carrying a read position stays readable" under "A recorded read position is ignored".
- "A lifecycle rewrite preserves the cursor" — dropped (D10); the opposite now holds, "No written document carries a read position".
- "The cursor changes no reconstructed field" — dropped (D10); restated for old files by "A state file carrying a read position stays readable".
- "A writer with no denial source records no cursor" — dropped (D10): no writer records one.
- "A decision append preserves the cursor" — dropped (D10).
- "A new box's source is read from its beginning" — moved, title kept, to "One reader of guard records" in `sandbox/sandbox-egress`.
**Migration**: None for operators. Old branches stay readable; the field is ignored and disappears at the document's next rewrite.

### Requirement: Denial cursor rides the escalation write
**Reason**: The denial read position is no longer durable state (design D10 of fix-egress-denial-channel). The denials of a round that could not execute still ride the escalation ("Escalation denials in task.json", unchanged). Fate of each scenario:
- "The drained position is committed with the escalation" — dropped (D10).
- "A carried-over escalation does not move the cursor" — dropped (D10).
- "Resume prefers the newest committed position" — dropped (D10): it describes a resume over a surviving guard, a state ADR 0021 removed.
- "An unanswerable cursor never fails the park" — dropped (D10): the park asks the environment for no position, so that failure cannot occur.
- "The escalation cursor stays out of the reconstructed state" — dropped (D10); for old files, "A task file carrying a read position stays readable" under "A recorded read position is ignored".
- "A task.json without a cursor offers none" — dropped (D10).
**Migration**: None for operators.
