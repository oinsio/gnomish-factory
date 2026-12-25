# Spec Delta: tracker/tracker-take

<!-- Layered on "Routing decides only on origin-confirmed state" as modified by fix-torn-pair-read (sequenced before this change). What must survive from that delta: the fourth arm of the diagram ("fetch fails, origin carries the ref"), its sentence in the text, and FR15 of fix-torn-pair-read in the Implements line. -->

## MODIFIED Requirements

### Requirement: Routing decides only on origin-confirmed state
Fresh-vs-resume routing SHALL rely only on origin-confirmed state: the take
routes to a fresh claim only after origin confirms the task ref is missing and no ref
of an earlier branch is left. A
locate fetch that fails while origin does not answer, or that is cut off, SHALL
classify as an infrastructure failure, retried under the infrastructure-retry
policy; on exhaustion the take releases the claim outside the abort accounting,
and it SHALL NOT route to a fresh claim or create a new branch.

```mermaid
flowchart TD
    L["locate fetch of gnomish/&lt;task&gt;"]
    L -->|ref found| S["classify tip, route by shape"]
    L -->|origin confirms ref missing,<br/>nothing of an earlier branch is left| F["fresh claim: create branch"]
    L -->|origin confirms ref missing,<br/>an earlier branch left a ref| G["park once for a person — no attempt counted, no branch"]
    L -->|origin does not answer, or cut off<br/>timeout, network, auth| I["infrastructure: retry fetch"]
    I -->|retries exhausted| A["release claim — no abort, no branch"]
    L -->|fetch fails, origin carries the ref| U["undelivered: retry fetch"]
    U -->|retries exhausted| C["crashed run — attempt counted, no branch"]
```
**Implements**: FR6 of harden-task-branch-contract; FR15 of fix-torn-pair-read; FR1, FR2 of refuse-task-with-gone-branch
**Notes**: What counts as left of an earlier branch, and what the take does then, is the requirement "A take of a task whose branch is gone parks the task once".

#### Scenario: Fetch failure never forks a duplicate branch
- **WHEN** the locate fetch of `gnomish/<task>` fails with a network timeout
  while the branch exists on origin, and origin does not answer whether it
  carries the ref
- **THEN** the take retries the fetch and, on exhaustion, releases the claim
  outside the abort accounting without creating a branch or starting a round —
  the existing branch is untouched

#### Scenario: Confirmed-missing ref routes fresh
- **WHEN** origin answers the locate fetch confirming no `gnomish/<task>` ref
  exists, the clone holds no tracking ref and no factory register of the task, and origin
  lists no factory register of it
- **THEN** the take routes to a fresh claim and creates the branch

#### Scenario: Every non-confirming locate failure is infrastructure
- **WHEN** the locate fetch fails on a network error, an authentication refusal, or an
  interrupted or timed-out subprocess, and origin does not answer whether it carries the ref
- **THEN** the take classifies it as an infrastructure failure and never routes to a fresh
  claim

#### Scenario: The locate retry spends its own budget
- **WHEN** the locate fetch is interrupted or times out
- **THEN** it is retried under the infrastructure-retry policy's own budget, never through the
  bounded re-attempt that bound-subprocess-commands forbids spending on an interrupted or
  timed-out invocation

## ADDED Requirements

### Requirement: A take of a task whose branch is gone parks the task once
A claimed take SHALL treat the branch of its task as gone when the clone holds no local branch of the task, origin answers that it carries no such branch, and an earlier branch left a ref: a tracking ref in the clone, a factory register in the clone, or a factory register at origin. The take SHALL park the task once for a person with the report of a gone branch. It SHALL count no attempt, SHALL NOT release the claim outside the abort accounting, and SHALL NOT signal an outage of origin.
**Implements**: FR1, FR4 of refuse-task-with-gone-branch
**Notes**: Before this change the same state ended as a loop of released claims with the outage condition of origin open, as a branch with nothing recorded and advice about files, or as a rejected first push (design, "Context").
**Notes**: The park is the quarantine park of a claimed take, with its reason and its exit code (design D4).

#### Scenario: A tracking ref and a register in the clone park the task
- **WHEN** origin answers that it carries no `gnomish/<task>`, and the clone holds a tracking ref and a factory register of the task and no local branch
- **THEN** the task is parked once with the report of a gone branch, no abort is recorded, the claim is not released, and the outage condition of origin stays closed

#### Scenario: A tracking ref alone parks the task
- **WHEN** origin answers that it carries no `gnomish/<task>`, and the clone holds only a tracking ref of the task
- **THEN** the task is parked once with the report of a gone branch, and no branch is created

#### Scenario: A register in the clone alone parks the task
- **WHEN** origin answers that it carries no `gnomish/<task>`, and the clone holds only a factory register of the task
- **THEN** the task is parked once with the report of a gone branch, and the clone holds no `gnomish/<task>` afterwards

#### Scenario: A register at origin alone parks the task
- **WHEN** origin lists `refs/gnomish-factory/<task>` and no `gnomish/<task>`, and the clone holds nothing of the task
- **THEN** the task is parked once with the report of a gone branch, no branch is created and no push runs

#### Scenario: Nothing anywhere is a new task
- **WHEN** origin answers that it carries no `gnomish/<task>` and lists no factory register of the task, and the clone holds no ref of the task
- **THEN** the take routes to a fresh claim, creates the branch with its register and delivers both

#### Scenario: A later pickup skips the parked task
- **WHEN** another pickup comes for the task that was parked for a gone branch
- **THEN** the task is skipped as any parked task is, and no second park comment is written

#### Scenario: A gone branch moves no ref
- **WHEN** a take parked a task for a gone branch
- **THEN** every ref of the clone and of origin names the commit it named before the take

#### Scenario: An origin that does not answer is still an outage
- **WHEN** the locate fetch fails, the clone holds a tracking ref of the task, and origin does not answer the listing
- **THEN** the location is the earlier copy, not refreshed, and the take releases its claim outside the abort accounting as before

#### Scenario: A restored branch is resumed
- **WHEN** the branch is put back at origin at a commit that contains the registered commit, the task is returned to work, and a pickup claims it
- **THEN** the take resumes the restored branch as it resumes any branch that lives at origin

### Requirement: The report of a gone branch says what was seen, why, and what to do
The report of a gone branch SHALL have three parts in this order. The first SHALL name the task, the branch origin does not carry, and each ref that is left with its place and its commit. The second SHALL name the likely causes. The third SHALL name two actions: restore the branch at origin at a commit that contains the commit named, and return the task; or close the task and create a new task.
**Implements**: FR8, UX1 of refuse-task-with-gone-branch
**Notes**: The likely causes are a branch deleted by hand, a branch deleted by the hosting service after a merge, and a task returned to work after it was delivered.
**Notes**: One owner composes the text for the take, the manual run and the inspection commands (design D5).

#### Scenario: The park comment carries the three parts
- **WHEN** a take parks a task for a gone branch whose tracking ref and register the clone holds
- **THEN** the comment names `gnomish/<task>`, both refs with their commits, the three causes, and the two actions, in that order

#### Scenario: The commit to restore at is the registered one
- **WHEN** origin lists a factory register of the task, or the clone holds one
- **THEN** the first action names the commit of origin's register when origin lists one, and the commit of the clone's register otherwise

#### Scenario: A tracking ref alone names its own commit
- **WHEN** the only ref left is the clone's tracking ref
- **THEN** the first action names the commit that tracking ref holds

#### Scenario: The report names no command that deletes a ref
- **WHEN** the report of a gone branch is composed for any reader
- **THEN** it holds no command that deletes a ref, in the clone or at origin, and no advice about files under `.gnomish-task/`

### Requirement: The next step of a quarantine report fits what its diagnosis names
The report of a quarantined branch SHALL advise the inspection of files under `.gnomish-task/` only when the diagnosis names a file. For a branch whose tip does not contain the commit its register names, the report SHALL say that the history was changed after the factory's last record, and SHALL name two actions: put the branch back on a descendant of the registered commit and return the task, or close the task and create a new task.
**Implements**: FR10 of refuse-task-with-gone-branch
**Notes**: The state is reached when a branch is reset, rebased or amended by hand, in the clone or on origin (design D8).

#### Scenario: A register that is not an ancestor of the tip gets advice about the history
- **WHEN** a take quarantines a branch whose register is not an ancestor of its tip
- **THEN** the report names the registered commit and the tip, says that the history was changed, names both actions, and does not mention files under `.gnomish-task/`

#### Scenario: A diagnosis that names a file keeps the advice about files
- **WHEN** a take quarantines a branch whose `state.json` is present without `task.json`
- **THEN** the report advises to inspect the files under `.gnomish-task/`

### Requirement: No text of the factory tells an operator to start the same task again
A message, a report, a guide or a release note of the factory SHALL NOT tell an operator to remove the branch of a task and return that task to work. Where a task cannot go on, the text SHALL say to close the task and to create a new task, and one owner SHALL hold that sentence for every message of the factory.
**Implements**: FR11 of refuse-task-with-gone-branch
**Notes**: The owner's decision of 2026-12-24: a task is not sent to work a second time, and a team that gives up the work of a task opens a new one.

#### Scenario: The refusal of a pinned base advises a new task
- **WHEN** a resumed task is refused because nothing repairs the base its pin names
- **THEN** the report says to close the task and to create a new task, and names neither a removal of the branch nor the release notes

#### Scenario: One sentence serves every message
- **WHEN** the production sources are scanned for the advice to create a new task
- **THEN** one constant holds it, and the refusal of a pinned base, the report of a gone branch and the quarantine report of a changed history use that constant

#### Scenario: The documents advise no restart
- **WHEN** the operator guides and the release notes are scanned
- **THEN** no text tells an operator to delete a task's branch or register and to return the same task to work
