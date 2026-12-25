# sandbox-lifecycle

## Purpose

Ownership-based lifecycle policy for factory-created Docker objects: labels
stamped atomically at creation, liveness derived from the claim-heartbeat
lease instead of a name snapshot, a per-object sweep decision matrix, an
aged reaper for kept environments, project scoping, and a uniform verdict
vocabulary — so cleanup is safe under concurrent slots, multiple instances,
and multiple projects on one Docker host.

## Requirements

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
**Implements**: FR4, NFR-S2, NFR-C1 of add-serve-sandbox-lifecycle; FR12 of harden-verification-integrity; FR17, NFR-R4 of fix-egress-denial-channel
**Notes**: The guard of a kept main box holds the only copy of an interrupted round's denials until a resume records them, which is why it follows its box; every other guard, and judge, verification, and seed-helper objects are reconstructible by construction and never hold durable work; the seed helper only writes into a task volume that is itself a separate, independently governed object.
**Notes**: An unrecognized role is a factory-labelled object this build cannot classify, for example one created by a newer build.
**Notes**: Roles are lifecycle-level concepts; how each runtime adapter realizes them (naming, labels) is that adapter's contract — for the container adapter, see `execution-environment`.

#### Scenario: An alive object is untouched in any role and state
- **WHEN** the sweep evaluates an object, of any role and in any state, that the ownership verdict finds owned
- **THEN** the object is untouched

#### Scenario: An unowned stopped main box is left to the aged reaper
- **WHEN** the sweep evaluates an unowned stopped main box
- **THEN** the box is neither restarted nor disposed by the matrix, and its fate is left to the aged reaper

#### Scenario: Unowned guard removed at once
- **WHEN** the sweep finds an unowned guard whose environment key names no listed main box container
- **THEN** the guard is disposed immediately without waiting for any age threshold

#### Scenario: A kept box's guard is aged with its box
- **WHEN** the sweep finds an unowned guard whose environment key names a listed main box container
- **THEN** the guard is stopped if running and is not disposed on sight; the aged reaper removes it with its box's objects, after reading it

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

### Requirement: Minimum object age protection
An object younger than a configured minimum age SHALL never be touched, regardless of any liveness verdict. This bound covers residual races at creation boundaries — an object listable an instant before its claim's first beat is observable — independently of the oracle.
**Implements**: FR4 of add-serve-sandbox-lifecycle

#### Scenario: Concurrent launch survives a sweep tick
- **WHEN** a sweep tick runs while another slot is between object creation and its first observable heartbeat
- **THEN** the just-created objects are under the minimum age and are untouched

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

### Requirement: Manual mode is governed by age alone
Objects labelled `manual` SHALL be exempt from the claim oracle. An unowned running manual box SHALL be stopped only after a configured threshold (default 24 hours) since the runtime's started-at timestamp; stopped manual environments and manual remnants follow the same aged-reaper policy as tracked ones. Manual objects SHALL be policed only by sweeps of their own project.
**Implements**: FR7 of add-serve-sandbox-lifecycle

#### Scenario: Live manual debugging session is invisible to the daemon
- **WHEN** a daemon's sweep tick runs while a container `gnomish run` session started an hour ago on the same host
- **THEN** the manual box is under the running-stop threshold and untouched

#### Scenario: Forgotten manual zombie is eventually stopped
- **WHEN** a crashed manual run's box has been running longer than the manual threshold
- **THEN** the box is stopped and enters the kept population for the aged reaper

### Requirement: Project scoping
Sweep and reaper SHALL act only on objects carrying this factory's own project identity label.
Objects of another project SHALL be excluded at listing and never touched, in any ownership mode or
state. When the identity derives from the `origin` URL and the digest of the raw, un-normalized URL
differs from the normalized one, this factory's own identities SHALL include that **legacy**
identity in addition to the identity it stamps.
**Implements**: FR8 of add-serve-sandbox-lifecycle; FR3, NFR-R2, NFR-O1, NFR-C1 of normalize-project-identity-url
**Notes**: The legacy identity keeps objects created before normalization in scope instead of orphaning them; with an override set or no `origin` configured, no legacy identity exists.

#### Scenario: Objects are stamped with the normalized identity and never relabelled
- **WHEN** a legacy identity exists and the factory creates an object, or a pass acts on a legacy-labelled one
- **THEN** a new object is stamped with the normalized identity only, and no existing object is relabelled

#### Scenario: A legacy identity costs one extra listing per object kind
- **WHEN** a pass runs while a legacy identity exists
- **THEN** it issues at most one extra listing per object kind for that identity

#### Scenario: Two projects share one Docker host
- **WHEN** project A's sweep runs while project B has live and kept objects on the same daemon
- **THEN** project B's objects appear in no verdict of project A's sweep

#### Scenario: Objects labelled before normalization stay in scope
- **WHEN** a sweep runs against objects stamped with the digest of the raw `origin` URL, while the
  normalized identity differs from it
- **THEN** those objects are classified and acted on exactly as if they carried the current
  identity, and one INFO records how many were found

#### Scenario: A legacy listing failure yields no verdicts
- **WHEN** the extra legacy listing cannot be obtained
- **THEN** the pass emits no verdicts and no completed tick, exactly as for any other failed listing

#### Scenario: No extra cost when no legacy identity exists
- **WHEN** no legacy identity exists (an override is set, there is no `origin`, or the URL is
  already normal)
- **THEN** the pass performs no additional listing

### Requirement: Project identity derivation
The project identity SHALL be resolved, in precedence order, from: the operator's explicit
override (`factory.sandbox.project-id`); otherwise a stable truncated digest of the clone's
**normalized** `origin` remote URL; otherwise a stable truncated digest of the clone's own
canonical absolute path. A clone with no `origin` SHALL NOT fall back to a shared constant.
**Implements**: FR8 of add-serve-sandbox-lifecycle; FR1, FR2, FR4, NFR-R1, NFR-S1 of normalize-project-identity-url
**Notes**: Normalization keeps one identity for one project across a credential rotation and across the cosmetic variants that name the same remote; an unusual remote costs identity stability, never a run or a sweep pass.
**Notes**: A shared constant would place every origin-less project on a host into one sweep scope, the exact cross-project reach the label exists to prevent.
**Notes**: The override's character set exists because the label set is rendered and read back as `k1=v1,k2=v2`, so a value carrying a comma or an equals sign could forge a second label pair and strip an object of its ownership mode.

#### Scenario: Normalization rewrites only the cosmetic parts of the URL
- **WHEN** the clone's `origin` URL is normalized
- **THEN** its userinfo is removed, its scheme and host are lower-cased, an explicitly written default port of the scheme (`http` 80, `https` 443, `ssh` 22, `git` 9418) is removed, one trailing `/` and a trailing `.git` are removed, and the scp-style `[user@]host:path` form is rendered in the same shape as the equivalent `ssh://host/path` URL

#### Scenario: No credential reaches the identity, a label, a log line or an error
- **WHEN** the clone's `origin` URL embeds a credential
- **THEN** the raw URL is never used as the identity, and the removed userinfo appears in no label, log line, or error message

#### Scenario: An override outside the label-safe set is refused without its value
- **WHEN** `factory.sandbox.project-id` is set to a value that does not match `[A-Za-z0-9._-]+`
- **THEN** resolution fails naming the property, and the offending value is not echoed

#### Scenario: A rotated credential keeps the project identity
- **WHEN** the clone's `origin` URL embeds a credential and that credential is replaced with a new one
- **THEN** the resolved identity is unchanged, and objects created before the rotation stay in the
  sweep's scope

#### Scenario: Cosmetic URL variants of one remote resolve alike
- **WHEN** the same remote is written with and without a `.git` suffix, with and without a trailing
  slash, with a differently-cased host, with an explicitly written default port, or in the
  scp-style form
- **THEN** every variant resolves to the same identity

#### Scenario: Distinct remotes keep distinct identities
- **WHEN** two clones name remotes differing in host, path, non-default port, or scheme (beyond
  case)
- **THEN** they resolve to different identities and neither appears in the other's verdicts

#### Scenario: An unparseable remote URL does not fail the run
- **WHEN** the `origin` URL is in a shape the normalization does not recognize
- **THEN** the identity is derived from the raw string and the run and the sweep proceed normally

#### Scenario: Two checkouts of one origin-less repository ignore each other
- **WHEN** a sweep runs in a clone that has no `origin` and no configured override, while a second
  checkout of the same repository has objects on the same daemon
- **THEN** the two resolve different identities and neither appears in the other's verdicts

#### Scenario: An override that could forge a label is refused
- **WHEN** `factory.sandbox.project-id` is set to a value containing a comma or an equals sign
- **THEN** resolution fails naming the property, and no object is created or swept under it

### Requirement: Fail-closed verdicts
"No verdict" SHALL be distinct from "no claims": a tracker or runtime error during evaluation SHALL skip the affected decisions — removing nothing, emitting skipped-no-verdict — and SHALL never degrade to an empty live set.
**Implements**: NFR-R1, NFR-R3 of add-serve-sandbox-lifecycle; FR5, FR12 of harden-logging-observability
**Notes**: A pass whose object listing failed publishes no completed tick because a tick that reached no object is not a tick that found no work.
**Notes**: Verdict sinks grade the line's level by category so that a degraded sweep is distinguishable from a healthy one on the operator plane.

#### Scenario: A skipped sweep blocks nothing and is retried on the next pass
- **WHEN** a sweep pass, at startup or on a daemon tick, ends with skipped-no-verdict or no verdicts at all
- **THEN** neither startup nor any slot is blocked, and the next scheduled pass evaluates the objects again

#### Scenario: Sweep actions log at INFO
- **WHEN** a logging verdict sink receives a stopped-orphan, disposed-aged or disposed-reconstructible verdict
- **THEN** the line is logged at INFO

#### Scenario: Tracker outage removes nothing
- **WHEN** the claims listing fails during a sweep tick
- **THEN** no tracked object is stopped or disposed, the tick reports skipped-no-verdict, and the daemon's slots continue unaffected

#### Scenario: A refused removal is not reported as a removal
- **WHEN** the runtime rejects the stop or removal of an object the matrix decided to clean up
- **THEN** the object's verdict is skipped-no-verdict naming the failed action, and no ledger line or count claims it was stopped or disposed

#### Scenario: An unreachable runtime completes no tick
- **WHEN** the object listing cannot be obtained at all
- **THEN** the pass is abandoned with no verdicts and publishes no tick, so the stall is visible to the tick-overdue alert instead of reading as a healthy zero-work tick

#### Scenario: Empty claim list is a real verdict
- **WHEN** the tracker answers successfully with zero fresh claims
- **THEN** tracked objects are evaluated as unowned per the decision matrix

#### Scenario: Unreadable object still gets a verdict
- **WHEN** an enumerated object's inspection fails or returns an
  uninterpretable shape during a pass, and the object still exists
- **THEN** the object emits skipped-no-verdict naming the read failure instead
  of silently dropping out of the pass
- **AND** an object gone since the listing gets no verdict, since its absence
  is not a degradation

#### Scenario: Quiet tick, loud degradation
- **WHEN** a sweep tick evaluates objects that are all alive and under
  threshold
- **THEN** the logging sink emits nothing at INFO or above for them, while any
  skipped-no-verdict in the same tick logs at WARN

### Requirement: Uniform verdict events
Every sweep evaluation SHALL emit one verdict event per object — category (checked-alive, kept-under-threshold, stopped-orphan, disposed-aged, disposed-reconstructible, skipped-no-verdict), object name, role, ownership mode, task key, reason, and age when one was measured — through a listener seam. All entry points (`run`, `take`, `serve`) SHALL evaluate the same policy component and differ only in where events sink.
**Implements**: FR9, NFR-O4 of add-serve-sandbox-lifecycle; FR6 of fix-denial-attribution-durability

#### Scenario: A manual age stop is a stopped-orphan with mode manual
- **WHEN** the sweep stops a manual box because it ran past the manual threshold
- **THEN** the verdict is stopped-orphan with mode `manual`, so sinks can distinguish a routine age-policy stop from a dead-instance symptom

#### Scenario: Same vocabulary in daemon and one-shot logs
- **WHEN** the same unowned stopped box is evaluated by a daemon tick and by a `take` startup pass
- **THEN** both log the identical line, category and reason; the daemon also writes the verdict to its ledger when it is an acting one (stopped-orphan, disposed-aged, disposed-reconstructible), with the same reason and the category in the ledger's wire spelling (`stoppedOrphan`)

#### Scenario: An extra sink survives the observing decorator
- **WHEN** an entry point runs the sweep pass through the observing decorator and passes an extra verdict sink
- **THEN** the extra sink receives every verdict event the decorator's own sinks receive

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

### Requirement: A guard is read before the sweep removes it
Before the sweep or the aged reaper removes a guard, whatever the role of its box, it SHALL read the guard's denial records, and when the guard holds any it SHALL report their number and destinations in the factory log as one coded warning naming the task key. A guard that cannot be read SHALL be removed all the same.
**Implements**: FR18, NFR-O3, NFR-R5 of fix-egress-denial-channel
**Notes**: The sweep reads no task branch, so the line reports what the guard held; some of it may already be in the task's record.

#### Scenario: An aged kept box's denials are reported before it is removed
- **WHEN** the aged reaper disposes a kept round box whose guard holds two denial records
- **THEN** one warning names the task key, the number two and the destinations, and the guard is removed after it

#### Scenario: A guard with no denial is removed quietly
- **WHEN** the sweep removes a guard that holds no denial record
- **THEN** no warning about denials is written

#### Scenario: An unreadable guard does not block the removal
- **WHEN** the guard's log cannot be read
- **THEN** the removal proceeds and one line says the guard was removed unread

#### Scenario: An orphaned check box's guard is read too
- **WHEN** the sweep removes the guard of a verification or judge box its owner left
- **THEN** the guard is read and reported like a round box's

### Requirement: The operator can list every box the factory left on a host
`gnomish boxes` SHALL list every Docker object that carries the factory's ownership label, of
every project on the host, grouped into boxes by their stamp. Each box SHALL be shown with its
project identity, task key, ownership mode, role, condition, the objects that exist and its age.
The command SHALL need no project directory and SHALL change nothing in the runtime.
**Implements**: FR18, UX5, G10 of model-task-run-aggregate
**Notes**: The sweep and the aged reaper act only inside their own project, so a project in which the factory never runs again has nobody to remove its boxes; the inventory is how an operator finds them.
**Notes**: The condition is running, stopped or remnant; whether a box's task awaits a human is known to that project's tracker alone and is not shown.

#### Scenario: The operator lists the boxes of every project
- **WHEN** two projects have boxes on one host and the operator runs `gnomish boxes`
- **THEN** every box of both projects is listed once, each with its project identity and task key, and no object is stopped or removed

#### Scenario: The inventory needs no project directory
- **WHEN** `gnomish boxes` is run in a directory that is no clone of any project
- **THEN** the boxes are listed, and no project configuration is read

#### Scenario: A remnant is listed as what is left of its box
- **WHEN** a box has a volume and no container
- **THEN** it is listed with the condition remnant and names the volume as the one object present

#### Scenario: The listing takes the scope a removal takes
- **WHEN** the operator lists with a project, a task or an age given
- **THEN** only the boxes that scope and age name are listed

### Requirement: The operator can remove whole boxes
`gnomish boxes rm` SHALL remove the boxes of exactly one scope: a task, a project, or the whole
host written out as `--all`. It SHALL act on whole boxes and SHALL offer no removal of a single
object. `--older-than` SHALL narrow a scope to boxes older than the given duration. `--dry-run`
SHALL print what the same call would remove, and SHALL remove nothing.
**Implements**: FR19, UX5, G10 of model-task-run-aggregate
**Notes**: The scope is the operator's consent, so there is no consent flag: the factory's commands never prompt. The command reads no task branch and no tracker, so a later resume of a removed box's task starts from the branch.

#### Scenario: A removal takes whole boxes of one scope
- **WHEN** the operator removes one project while another project has boxes on the host
- **THEN** every object of every stopped box and remnant of that project is removed, and every object of the other project is still present

#### Scenario: A scope is exactly one
- **WHEN** a removal is given no scope, or two of a task, a project and `--all` that do not narrow each other
- **THEN** the command is refused as a usage error and nothing is removed

#### Scenario: A task key of two projects needs its project
- **WHEN** a removal names a task key that boxes of two projects carry, and no project
- **THEN** the command is refused, names both project identities, and removes nothing

#### Scenario: A dry run removes nothing
- **WHEN** the operator adds `--dry-run` to a removal
- **THEN** each box the call would remove is printed with its project and task, no object is stopped or removed, and the exit code is 0

#### Scenario: A scope that names nothing succeeds
- **WHEN** a removal's scope matches no box
- **THEN** nothing is removed, the command says so, and the exit code is 0

#### Scenario: An age narrows the scope
- **WHEN** a removal of the whole host is given `--older-than=7d` while one box is two days old
- **THEN** that box is left and is not reported as removed

#### Scenario: An unrecognized object goes only with the whole host
- **WHEN** an object carries the ownership label and no project identity in its labels
- **THEN** it is listed as unrecognized, a removal of a task or a project leaves it, and a removal of the whole host removes it by its own name

#### Scenario: A stamped object outside a box goes with its project
- **WHEN** an object carries a project identity in its labels and is no object of a box
- **THEN** it is listed as unrecognized, and a removal of its project or of its task removes it by its own name

### Requirement: A running box is removed only when the operator includes it
A removal SHALL skip a box whose container is running, and SHALL name it as skipped. When the
operator includes running boxes, the container SHALL be stopped by the runtime's ordinary stop
before the box is removed. The condition SHALL be read for each box at the moment it is removed.
**Implements**: FR19, G10 of model-task-run-aggregate
**Notes**: The inclusion is `--include-running`. The command cannot tell a live run of another project from an abandoned one, which is why running boxes are opt-in.

#### Scenario: A running box is left unless the operator includes it
- **WHEN** a scope covers a box whose container is running
- **THEN** without the inclusion the box is left and named as skipped, and with it the container is stopped first and the box then removed

#### Scenario: A box that started after the listing is skipped
- **WHEN** a box in scope was stopped when the removal began and is running when its turn comes
- **THEN** it is skipped like any running box

#### Scenario: A container whose state cannot be read counts as running
- **WHEN** the runtime does not answer the read of a container's state, and does not answer that the container is gone
- **THEN** a removal without the inclusion skips its box, and no removal takes the container without stopping it first

### Requirement: The operator's removal reads the guard first
Before the operator's removal removes a guard it SHALL read the guard's denial records, and when
the guard holds any it SHALL report their number and destinations as one coded warning naming
the task key. A guard that cannot be read SHALL be removed all the same.
**Implements**: FR20 of model-task-run-aggregate
**Notes**: This is the rule of "A guard is read before the sweep removes it", with the operator as the one who decided the removal.

#### Scenario: A removal reads the guard before it removes it
- **WHEN** a removed box's guard holds denial records
- **THEN** one coded warning names the task key, their number and the destinations before the guard is removed

### Requirement: The box inventory and the removal report have a machine-readable form
With `--json`, `gnomish boxes` SHALL print the inventory and `gnomish boxes rm` SHALL print its
report as one JSON document on standard output, and nothing else there. Each document SHALL carry
an integer `version` at its top level. The removal report SHALL hold one entry per box in scope
with the box's identity, its result and the objects left.
**Implements**: FR22 of model-task-run-aggregate
**Notes**: The two documents are JSON contracts under `docs/adr/0016-json-contract-versioning.md`, each pinned by a reference file; the results are `removed`, `wouldRemove`, `skippedRunning` and `left`.

#### Scenario: The inventory is one versioned document
- **WHEN** the operator runs `gnomish boxes --json`
- **THEN** standard output holds one JSON document with `version` 1 and one entry per box, each with the fields the listing shows

#### Scenario: A removal reports each box with its result
- **WHEN** a removal with `--json` removes one box, skips a running one and leaves the volume of a third
- **THEN** the document holds three entries with the results `removed`, `skippedRunning` and `left`, and the third names the volume

#### Scenario: A dry run reports what it would remove
- **WHEN** a removal runs with `--dry-run` and `--json`
- **THEN** every entry it would remove has the result `wouldRemove`, and no object is removed

### Requirement: A disposal answers what it left
The removal of a box SHALL answer whether every object of the box is gone. A box SHALL be
reported disposed only when it is. The objects a removal left SHALL be named once, on the plane
of whoever asked for the removal, and a box of which only some objects are gone SHALL be a
remnant.
**Implements**: FR21, G10 of model-task-run-aggregate
**Notes**: The answer is judged by what the runtime still lists for the box, so a removal that found some objects already gone is not a failure.

#### Scenario: A disposal that left an object is not reported as disposed
- **WHEN** the runtime refuses to remove the volume of a box a run disposes
- **THEN** no line says the box is disposed, and one coded warning names the task key and the volume left

#### Scenario: A repeated disposal of a box that is gone answers gone
- **WHEN** a box is disposed twice, or by two processes at once
- **THEN** each disposal answers that the box is gone, and no warning is written

#### Scenario: A box the runtime could not list is not reported as gone
- **WHEN** the runtime does not answer the listing that follows the removal steps of a box
- **THEN** the disposal answers that the objects of that kind are left, and no line says the box is disposed

#### Scenario: A sweep that finds no box of a key reports no disposal
- **WHEN** the sweep disposes an object by its key and no box of that key is found
- **THEN** the object's verdict is that of a refused removal, and no verdict says it was disposed

#### Scenario: A removal by the operator that left an object says so and fails
- **WHEN** the runtime refuses to remove an object of a box the operator removes
- **THEN** the command names the box and the object left, and exits with 4
