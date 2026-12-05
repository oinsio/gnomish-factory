# sandbox-lifecycle — delta for harden-verification-integrity

## REMOVED Requirements

### Requirement: Liveness oracle over claim heartbeat
**Reason**: Ownership is no longer the liveness of a task's claim read from a listing another loop published; it is derived on every pass from this instance's live tenures (its tenure book), the object's stamp and a listing the pass makes itself (design D15, ADR 0021). Fate of each scenario:
- "The live key set is recomputed on every evaluation" — moved, title kept, to "Ownership is derived on every pass" of this capability.
- "One evaluation costs at most one open-task listing" — moved, title kept, to "Ownership is derived on every pass"; the listing is the pass's own, never the reaper's.
- "Freshly claimed task is protected" — moved, title kept, to "Ownership is derived on every pass".
- "Stale claim means dead owner" — dropped by design D15 (decision review): a present claim of the stamped epoch keeps the object owned, and staleness has one judge, the claim reaper; the promise differed from the new rule only where the reaper's removal had not gone through.
- "Fresh observer grants a grace period" — moved, title kept, to "Ownership is derived on every pass".
**Migration**: none; objects created before the stamp are left to the retention age.

## ADDED Requirements

### Requirement: Ownership is derived on every pass
The sweep SHALL derive the ownership of every tracked object on every pass, after it has listed the objects: an object stamped by this instance with the epoch of a tenure its tenure book holds for the object's task is owned; otherwise its stamp and one tracker listing made by the pass decide. The end of a tenure SHALL be the one release of every object stamped with its epoch, whatever way the run ended. No result of an earlier pass and no listing made by another loop SHALL be read.
**Implements**: FR12, NFR-R3, NFR-C2, UX4 of harden-verification-integrity; FR3 of add-serve-sandbox-lifecycle
**Notes**: The verdict table is `docs/adr/0021-one-box-per-attempt.md`, "What the sweep may judge", read top down with the first matching row deciding; an unowned object then follows the decision matrix.

#### Scenario: The live key set is recomputed on every evaluation
- **WHEN** a sweep evaluation runs after an earlier one, and this instance's live tenures or the open tasks' claim facts changed in between
- **THEN** ownership is computed forward again from the tenure book, the stamps and the listed claim facts, and no stored result of an earlier tick is reused

#### Scenario: One evaluation costs at most one open-task listing
- **WHEN** a sweep evaluation derives ownership
- **THEN** it costs at most one tracker open-task listing, made by the pass itself after the object listing, and none when every listed tracked object carries the epoch of a live tenure of this instance

#### Scenario: Freshly claimed task is protected
- **WHEN** the sweep evaluates a running box of a task this daemon claimed after the previous pass
- **THEN** the box carries the epoch the daemon's tenure book holds for the task, the verdict is checked-alive and the object is untouched

#### Scenario: Fresh observer grants a grace period
- **WHEN** a just-started daemon's first sweep tick evaluates objects stamped by another instance whose claims are still listed
- **THEN** no such object is judged unowned until the claim reaper has removed the claim, which the staleness policy allows only after its TTL from the reaper's first observation

#### Scenario: A box is registered before it exists
- **WHEN** a sweep pass lists the objects while a slot is between its claim and creating a box's objects
- **THEN** every object of that box the pass sees carries an epoch the tenure book the pass reads afterwards still holds, and is untouched

#### Scenario: A run that ends without settling its box
- **WHEN** a claimed run ends with neither a keep nor a dispose of its box — an exception, a revocation, or a park or release of the resume's law binding after its first box — and the sweep evaluates the box after the tenure ended
- **THEN** the box is unowned exactly as after a killed process: a running round box is stopped and kept, every other role is disposed, and a box whose task awaits a human is not aged

#### Scenario: A seed helper of a live tenure is owned
- **WHEN** the sweep evaluates an unnamed seed helper older than the minimum age while the tenure whose epoch it carries is live
- **THEN** the helper is owned and untouched, with no case of its own

#### Scenario: A leftover of this instance is unowned
- **WHEN** the sweep evaluates an object stamped by this instance with an epoch its tenure book no longer holds for the task, and its task neither awaits a human nor is under repair
- **THEN** the object is unowned and follows the decision matrix

#### Scenario: A present claim of the stamped epoch keeps the object owned
- **WHEN** the sweep evaluates an object stamped by another instance and the listing shows a claim of the stamped epoch, however old its heartbeat
- **THEN** the object is owned and untouched

#### Scenario: A replaced or absent claim leaves the object unowned
- **WHEN** the sweep evaluates an object stamped by another instance, and its task is listed settled with no claim or with a claim of another epoch
- **THEN** the object is unowned and follows the decision matrix

#### Scenario: A task awaiting a human is not judged
- **WHEN** the sweep evaluates an object whose task awaits a human, whichever instance stamped it
- **THEN** the object is neither aged nor disposed while the task waits, and only a container still running under no live tenure is stopped

#### Scenario: This instance's kept box of a waiting task is not unowned
- **WHEN** an instance parked a task for a human, which ended the tenure its kept round box is stamped with, and its sweep evaluates that box
- **THEN** the listing the pass makes shows the task awaiting a human, and the box is not judged unowned

#### Scenario: A sweep action names the stamp it judged
- **WHEN** the sweep stops or disposes an object
- **THEN** its verdict line names the object, its role, the instance and the claim epoch it was stamped with, and the reason

#### Scenario: A task under repair is not judged
- **WHEN** the sweep evaluates an object whose task is listed in a shape the claim reaper repairs, such as a pending claim or a lagging index
- **THEN** the object is not judged on this pass and is untouched

#### Scenario: An unstamped object is left to its age
- **WHEN** the sweep evaluates a factory-labelled object that carries no instance or epoch label
- **THEN** it is never stopped or disposed by ownership, and only the aged reaper may remove it

## MODIFIED Requirements

### Requirement: Ownership labels at creation
Every factory-created Docker object (container, volume, network — box, egress guard, judge box, verification box alike) SHALL be stamped atomically at creation with labels carrying factory ownership, the task environment key, the ownership mode, the project identity, its role and the creating instance, and for a `tracked` object the claim epoch and the commit it serves. No factory object SHALL exist without them. Labels SHALL carry no credentials or secrets.
**Implements**: FR2, NFR-S1 of add-serve-sandbox-lifecycle; FR11 of harden-verification-integrity
**Notes**: The mode is `tracked` for claim-backed tasks and `manual` for `gnomish run`. Labels are fixed at creation and there is no post-creation labelling step; the stamp is what lets a later pass tell the present tenure's objects from a past one's.
**Notes**: The instance is one identity per process, the one its claims are issued under. Role, instance and claim epoch decide ownership. The round or commit an object serves is descriptive: an operator reads it, no verdict does, and only an object created for that round or commit carries it.

#### Scenario: Object is born owned
- **WHEN** a slot creates a task container concurrently with a sweep evaluation
- **THEN** the container already carries its whole stamp at the instant it becomes listable, and the sweep classifies it by those labels — never as unknown

#### Scenario: No secret material in labels
- **WHEN** any factory object's labels are inspected on the host
- **THEN** they contain only the ownership marker, the sanitized environment key, the mode, the project identity, the role, the instance identifier, the claim epoch and a commit id

#### Scenario: Every object of a box carries the same stamp
- **WHEN** a box is created
- **THEN** its container, volume, network and guard carry the same role-independent stamp — instance, claim epoch, served round or commit — so a remnant of a failed disposal is judged like the box it belonged to

#### Scenario: The stamped instance is the one the claim was issued under
- **WHEN** a process claims a task and creates a box for it
- **THEN** the instance label of every object of the box equals the instance the claim marker names, and every other object the process creates carries the same instance

#### Scenario: A tracked object is not created without its tenure's epoch
- **WHEN** a `tracked` creation is asked for a task whose tenure holds no claim epoch
- **THEN** the creation is refused before any object exists

### Requirement: Sweep decision matrix
The sweep SHALL decide per object by ownership × role × state — the decision matrix, whose rows are this requirement's scenarios — and escalation SHALL be one-way, running → stopped → disposed, each step reversible-cheaper than the next. The main box and its volume are the only possible holders of un-harvested work and SHALL never be disposed directly from the running state.
**Implements**: FR4, NFR-S2, NFR-C1 of add-serve-sandbox-lifecycle; FR12 of harden-verification-integrity
**Notes**: Guard, judge, verification, and seed-helper objects are reconstructible by construction and never hold durable work; the seed helper only writes into a task volume that is itself a separate, independently governed object.
**Notes**: An unrecognized role is a factory-labelled object this build cannot classify, for example one created by a newer build.
**Notes**: Roles are lifecycle-level concepts; how each runtime adapter realizes them (naming, labels) is that adapter's contract — for the container adapter, see `execution-environment`.

#### Scenario: An alive object is untouched in any role and state
- **WHEN** the sweep evaluates an object, of any role and in any state, that the ownership verdict finds owned
- **THEN** the object is untouched

#### Scenario: An unowned stopped main box is left to the aged reaper
- **WHEN** the sweep evaluates an unowned stopped main box
- **THEN** the box is neither restarted nor disposed by the matrix, and its fate is left to the aged reaper

#### Scenario: Unowned guard removed at once
- **WHEN** the sweep finds an unowned guard
- **THEN** the guard is disposed immediately without waiting for any age threshold

#### Scenario: An unrecognized object is removed by its own name
- **WHEN** the aged reaper disposes an unowned object of an unrecognized role
- **THEN** the object is removed by its own name, never through its environment key, since its name matches no known pattern and the key's own objects belong to something else

#### Scenario: Abandoned running box is stopped, not destroyed
- **WHEN** an instance dies mid-task and a sibling's sweep tick finds the running box after the reaper removed the dead instance's claim
- **THEN** the box is stopped and box, volume, and network remain; a later resume salvages un-harvested work from the volume

#### Scenario: Unowned judge box removed at once
- **WHEN** the sweep finds an unowned judge box or verification box
- **THEN** the object is disposed immediately without waiting for any age threshold

#### Scenario: Orphaned seed helper removed at once
- **WHEN** a runtime restart mid-seed left the one-shot seed-helper container behind unowned
- **THEN** the helper container is disposed immediately, while the task volume it was seeding remains governed by its own matrix row

#### Scenario: An unowned salvage helper or probe is removed at once
- **WHEN** the sweep finds an unowned salvage helper, or a probe older than the minimum age
- **THEN** the container is disposed immediately, with any volume a probe mounted for itself, while the volume a salvage helper was reading remains governed by its own matrix row

#### Scenario: Unrecognized object falls back safely
- **WHEN** the sweep finds an unowned factory-labelled object whose role it cannot classify
- **THEN** the object is stopped if running and left to the aged reaper — never disposed immediately

#### Scenario: Crash residue converges through the same policy
- **WHEN** a crash mid-materialize or mid-dispose left a volume and network with no container
- **THEN** the remnants are classified unowned, left to the aged reaper, and disposed once past the age threshold — no special casing

#### Scenario: A round box waiting for its verdict is untouched
- **WHEN** the sweep evaluates a stopped round box whose stamped tenure is still live while the attempt is verified
- **THEN** the box is owned and untouched, whatever its age

### Requirement: Aged reaper for kept environments
Unowned stopped environments and container-less remnants SHALL be disposed once their age exceeds a configured threshold (default 7 days): stopped boxes measured by the runtime's finished-at metadata, container-less remnants by the runtime's creation timestamp — never by file mtimes inside volumes. The objects of a task that awaits a human SHALL not be aged while it waits.
**Implements**: FR5, NFR-R2 of add-serve-sandbox-lifecycle; FR11, NFR-R2 of add-sandbox-core; NFR-R5 of harden-verification-integrity
**Notes**: Aged container disposal migrated here from factory-serve's worktree cleaner (add-sandbox-core).
**Notes**: The cost of a reaped kept environment is bounded: a later resume falls back to a fresh materialize from the task branch, and only the un-salvaged tail of the last round is lost.
**Notes**: "Kept environment survives the human turnaround" used to report the environment kept-under-threshold; a waiting task's environment is now not judged at all, so it survives at any age (design D15).

#### Scenario: Disposal of an already-gone environment is a no-op
- **WHEN** the aged reaper disposes a kept environment some of whose objects an earlier pass or another instance already removed
- **THEN** the disposal completes for what is left, and a second pass over the result issues no further action

#### Scenario: Kept environment survives the human turnaround
- **WHEN** a task escalates and its stopped environment is 3 days old at the next sweep tick
- **THEN** the environment is untouched: it is not judged while its task awaits a human, whatever its age

#### Scenario: Forgotten kept environment is reaped
- **WHEN** a kept environment's finished-at age exceeds the threshold
- **THEN** box, volume, and network are disposed, and a later resume materializes fresh from the branch

#### Scenario: A kept box of a task awaiting a human is not aged
- **WHEN** a task has awaited a human for longer than the threshold and its kept box is evaluated
- **THEN** the box is not judged and stays, and it is aged from its stop only once the task has left that state
