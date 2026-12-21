# Delta: sandbox/sandbox-lifecycle

## ADDED Requirements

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
