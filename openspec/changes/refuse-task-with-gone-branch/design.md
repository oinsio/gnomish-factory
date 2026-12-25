# Design: refuse-task-with-gone-branch

## Context

See `proposal.md`, "Why". A task that had a branch at origin and has none is today looped,
crashed or parked with wrong advice, depending on which refs of the earlier branch are left.
The owner decided on 2026-12-24 that the factory repairs nothing in that state. It stops and
reports. This design answers how the factory tells a gone branch from a new task (FR1, FR2,
FR3), which existing ending a claimed take uses (FR4), where the creation refuses (FR5), what
the manual run and the inspection commands do (FR6, FR7), who composes the report (FR8), and
which texts of today advise a restart (FR10, FR11).

Paths below use `G` for `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`GT` for `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`A` for `application/src/main/java/com/github/oinsio/gnomish/app`,
`AT` for `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`D` for `domain/src/main/java/com/github/oinsio/gnomish/domain` and
`BT` for `bootstrap/src/test/groovy/com/github/oinsio/gnomish`.

The code as it stands, read on 2026-12-24 in the working copy of `fix-torn-pair-read`:

- `G/TaskBranchLocator.java:109-124` looks for the local head, runs the touchpoint fetch, and
  puts a fetch that did not deliver to `G/UndeliveredFetchClassifier.java`.
- The classifier asks origin by `RemoteBranchTip.confirmBranch`, one `git ls-remote` of the
  branch (`G/RemoteBranchTip.java:121-127`). In a clone with a tracking ref (`heldCopy`,
  `:101-110`) only "carries" changes the answer. "Absent" falls back to the unobserved copy
  (`:120-128`). In a clone with no tracking ref (`noCopy`, `:131-154`) "absent" is
  `BranchLocation.NotFound`. Neither arm reads the clone's register, and the listing does not
  name origin's.
- `G/GitTaskBranches.java:115-141` turns a location into a shape or an exception. The
  unobserved copy becomes `BranchLocationUnavailableException` (`:123-124`). `NotFound` becomes
  the shape `Bare` (`:130`), which `A/TakeWorkRouter.java:53-55` routes to a fresh claim.
- `A/ClaimedRunFailureDispatch.java:132-142` ends a claimed take by the type of its failure.
  `BranchLocationUnavailableException` releases the claim outside the abort accounting
  (`:138-139`), and `A/serve/RemoteOutageSignalingTaskBranchGit.java` opens the outage
  condition for it. `UsageException` releases the claim with no count (`:134`).
  `BranchQuarantineException` and `BoundaryViolationException` go to
  `A/take/TakeQuarantinePark.java` (`:136-137`), which parks the task once with the reason
  `INFRA`, counts no attempt, and writes the report `A/branch/BranchQuarantineReport.java`
  composes. The second of the two has no branch shape: `TakeQuarantinePark.onViolation`
  (`:89-95`) parks with the violation's own sentence.
- The host creation, `G/GitTaskRepository.java:121-146`, runs `git branch` first and then the
  first closing commit. That commit finds the register that was left and is refused, and the
  head made by `git branch` stays. The creation over bare objects,
  `G/GitObjectsTaskRepository.java:142-171`, checks only the head, and its ref transaction
  demands that the register does not exist. Both are reached through
  `A/GitFreshTaskSupport.java:68-88`, which turns a `GitTaskRepositoryException` into a
  `UsageException`.
- The manual run, `A/GitModeRunner.java:120` and `A/ContainerGitModeRunner.java:77`, calls the
  creation and never locates. It asks origin nothing before its first push.
- `G/BranchStateReader.java:86-107` and `G/UsageHistoryWalker.java:97-116` show the unobserved
  copy with one WARN (`G/UnrefreshedTrackingRead.java`), and answer `NotFound` for
  `BranchLocation.NotFound`. `A/StatusCommand.java:115-130` prints `task not found: <task>` and
  exits with code 6 through `A/RunExitCodeMapper.java:105`.
- `A/RunExceptionReporting.java:55-64` lists the exception families whose own message is the
  operator's line, and `A/RunExitCodeMapper.java:102` gives a `UsageException` exit code 2.
- No class of the factory deletes a local head. Two places delete a register:
  `G/OriginRegisterArms.java:93` (the discard of a diverged line under a tenure) and
  `G/FactoryRegister.java:167` (the fetched copy of origin's register, which is not the
  register). A touchpoint fetch in a clone with no local head lands origin's register straight
  into the clone's register (`G/FactoryRegisterRefs.java:49`, `fetchedInPlace`).
- `A/port/git/BaseRefusal.java`, `BaseRemedy.java` and `BaseRefusalReader.java` are the pattern
  of `fix-torn-pair-read` (its design D11): the place that refuses says the facts and the
  remedy as a value, and an enum of readers is the only way to print it.
  `BaseRefusalReader.java:23-24` tells the operator of a pinned task to "start the task again
  from its first stage: remove its branch and its factory register by the steps of ... in
  docs/releases/v0.2.0.md".
- `docs/releases/v0.2.0.md:100-116` holds those steps. `BT/app/VersionOneBranchFixture.groovy:
  126-143` reads the fenced block and runs each line, and
  `BT/app/VersionOneBranchMigrationSpec.groovy:65-94` then returns the same task and takes it.

Measured on 2026-12-23 and 2026-12-24 with git 2.56.1 on macOS, in clones and bare origins on
the reftable backend. `R` is `refs/gnomish-factory/T` and `H` is `refs/heads/gnomish/T`.

| # | Step | Result |
|---|---|---|
| 1 | Origin holds `R` at a commit the new one does not descend from, and no `H`. `git push --atomic origin W:H W:R` | Exit 1. `[rejected] (non-fast-forward)` for `R`, `[rejected] (atomic push failed)` for `H`. Origin is unchanged |
| 2 | The same origin. `git ls-remote origin H R` | Exit 0, one line, the register's |
| 3 | Origin holds neither ref. The same listing | Exit 0, no line |
| 4 | Origin holds only `refs/tags/refs/heads/gone`. `git ls-remote origin refs/heads/gone` | Exit 0, one line, whose name is the tag's: the pattern matches the end of a name |
| 5 | Origin holds no `H`. `git fetch origin +gnomish/T:refs/remotes/origin/gnomish/T +R:R` in a clone that holds both refs | Exit 128, `fatal: couldn't find remote ref gnomish/T`. Both refs of the clone stay, and nothing is pruned |
| 6 | A claimed take in a clone that holds the tracking ref | The claim is released, the outage condition opens, and the task is taken again |
| 7 | A claimed take in a clone that holds the register alone, on the host | "the pair takes no closing commit ... (Diverged)". The head stays. The second pickup quarantines the task with advice about files |
| 8 | The same over bare objects | "cannot lock ref 'refs/gnomish-factory/T': reference already exists" on every pickup |

Rows 1 to 5 are facts of git's ref handling and of its wire protocol, not of the operating
system. The specs of task group 1 hold them, and CI runs those specs on Linux.

## Decisions

**D1. Origin is asked about a task in one listing of the branch and the register.**

*Context:* driven by FR3, NFR-P1 and NFR-S1.

A new `G/OriginPairListing.java` runs `git ls-remote origin refs/heads/gnomish/<task>
refs/gnomish-factory/<task>` through `LsRemote.refs` and answers a sealed value of its own:

- `Carries(String tip, Optional<String> register)`: origin listed the branch.
- `NoBranch(Optional<String> register)`: origin answered and listed no branch. The register is
  the id of the line of `refs/gnomish-factory/<task>`, when origin listed one.
- `Unanswered`: the command did not exit zero, or was cut off.

A line counts only when its second field equals one of the two names that were asked for,
because git matches the pattern against the end of a ref name (row 4). Every id is checked by
`VerifiedTip.shaped`, as `RemoteBranchTip.tipOf` does today (`G/RemoteBranchTip.java:133-144`).

`RemoteBranchTip.confirmBranch` has two callers, both in the classifier
(`G/UndeliveredFetchClassifier.java:105`, `:132`). It is deleted. `Carriage` stays for
`RemoteBranchTip.confirm`.

*Rationale:* a register that origin kept after the branch was deleted is one of the three refs
of FR1, and only origin can show it. One request answers both names and costs the one process
the classifier runs today.

*Alternatives rejected:* (0) No mechanism, keep the listing of the branch alone: a clone that
holds nothing of the task then takes origin's register for nothing, creates a new branch, and
its first push is rejected (row 1). That is the fourth row of the proposal's table. (1) Two
listings, one per ref: two processes for one question.

**D2. A branch is gone when origin has none and an earlier branch left a ref.**

*Context:* driven by FR1, FR2 and NFR-R2. The table of cases is the measured one.

| Clone: tracking ref | Clone: register | Origin: register | Origin: branch | Answer |
|---|---|---|---|---|
| held | held | any | none | gone |
| held | none | any | none | gone |
| none | held | any | none | gone |
| none | none | listed | none | gone |
| none | none | none | none | not found, a new task |

The clone holds no local branch in every row. A clone that holds one is answered `Local`
before any fetch, as today (NG1 of the proposal).

Why each ref is evidence. The tracking ref `refs/remotes/origin/gnomish/<task>` is written only
by a fetch that found the branch at origin. A register is written only by the factory, together
with a branch: in one atomic push at origin, and in a clone either by the creation of the branch
or by a touchpoint fetch of origin's register. No class of the factory deletes a local head, so
a register without a head is in a clone only because a fetch landed it there or because a person
removed the head.

A new `G/GoneBranchCheck.java` owns the rule. It has two entries, for the two places that meet
the state:

- `after(Path clone, String taskId, OriginPairListing.NoBranch origin)`, for the classifier of
  the locate. It reads the clone's tracking ref and the clone's register by `RefLookup`, and
  answers the gone branch when one of them is present or origin listed a register. A read that
  git refused is thrown by `RefLookup`, as design D11 of `fix-torn-pair-read` decided.
- `beforeCreation(Path clone, String taskId)`, for the creation (D3).

`UndeliveredFetchClassifier` asks `OriginPairListing` in both arms. For `Carries` and
`Unanswered` it answers what it answers today. For `NoBranch` it asks `GoneBranchCheck.after`
and answers the new location `BranchLocation.Gone`, or `NotFound` when nothing is left. The
guard for a fetch that was cut off stays, and such a fetch makes nothing gone.

A clone without origin. Today the classifier answers `NotFound` there when the clone holds no
tracking ref, and the unobserved copy when it holds one, without asking anybody. The comment at
`G/UndeliveredFetchClassifier.java:75-76` gives the rule: "No origin means no one to ask:
whatever this clone holds is the whole truth". By that rule a tracking ref or a register without
a local branch in such a clone is a gone branch, and the answer says that the clone has no
origin.

The value. `A/port/git/GoneBranch.java` is a record of the port: the task's branch name, the
commit of the clone's tracking ref, the commit of the clone's register, the commit of origin's
register (each optional, at least one present, which the constructor checks), and whether the
clone has an origin. It answers `restoreAt()`: origin's register when it is listed, else the
clone's register, else the tracking ref's commit. A branch restored at that commit or above it
is read with a register that is an ancestor of its tip, because a touchpoint fetch lands
origin's register in the clone, and keeps the clone's own when origin has none.
`BranchLocation` gains the variant `Gone(GoneBranch gone)`.

On the owner's rule that concepts of git get their types inside the git modules. The value
travels through the port `TaskBranchGit`, whose answer type `BranchLocation` lies in
`application` today and already carries refs and commit ids. This change builds on that type as
it is. `model-branch-register-pair` moves the answer of the locate into the library
(`BranchSighting`, its design D18), and it takes the new variant with it (D10).

*Alternatives rejected:* (0) No mechanism, map "no branch" to `NotFound` in both arms: this was
tried on 2026-12-23. The route is then right for a new task and wrong for the three rows above
it, where the creation or the first push fails. (1) Take the tracking ref alone as evidence: a
hosting service that deletes a merged branch leaves no tracking ref in a clone that never
fetched the branch, and leaves the register at origin. (2) Ask the tracker whether the factory
worked on the task: the owner decided on 2026-12-24 that a task of which no ref is left is a new
task, so no second source of evidence is wanted.

**D3. The creation refuses before it writes, through the same owner.**

*Context:* driven by FR5, FR6, NFR-P1 and NFR-R1.

`GoneBranchCheck.beforeCreation` is the first step of both creations, before any ref, worktree
or commit is written:

1. Read the local head. Present: return, and the creation answers "the branch already exists"
   as it does today.
2. Read the clone's tracking ref and register. Both absent: return. No network call is made.
3. The clone has no origin: throw `BranchGoneException` with the refs found.
4. Ask `OriginPairListing`.
   - `NoBranch`: throw `BranchGoneException` with the refs found and origin's register.
   - `Carries`: throw `GitTaskRepositoryException` with the step "creating branch" and the
     words "origin carries the branch gnomish/<task>, which this clone has not adopted". The
     manual run turns that type into the usage error it prints today, which already says to
     resume the task or to pick another `--task-id` (`A/GitFreshTaskSupport.java:82-87`).
   - `Unanswered`: throw `BranchLocationUnavailableException`, the existing word for "origin
     could not be asked".

Who meets it. A claimed take locates first, so the classifier of D2 answers before the creation
is reached, and the creation's check then finds what the locate found only when a ref appeared
in between. The manual run does not locate, so the creation is where it learns the state. Both
then end by the type of the exception (D4, D7).

The manual run asks origin, and only then. It was read in `A/GitModeRunner.java:101-127`: the
run makes no call to origin before its first push. Two ways to refuse were weighed. Refusing
without asking is the cheaper one, and it is never wrong to refuse: with a ref of the task and
no local branch, the task either lives at origin or is gone, and a fresh run is wrong in both.
But the run could then not say which of the two it is, and the two need different actions:
`--resume` for a branch that lives, a restore or another task id for a branch that is gone. The
operator would have to run a second command to learn it. One `ls-remote`, in the one state in
which the run used to leave a branch with nothing recorded, gives him the right report at once.
A run in a clone that holds no ref of the task asks nothing, as today (NG2 of the proposal).

A tracking ref counts in the creation as it counts in the locate. A fresh manual run in a clone
that holds only the tracking ref of a gone branch works today: it creates a branch and its push
lands. It refuses after this change, so that one table of refs serves the take and the run
(Q4 of the proposal).

*Rationale:* the two creations are a declared pair, and a rule written into each would be a
second and a third copy of the table of D2.

*Alternatives rejected:* (0) No check in the creation, rely on the locate: the manual run has no
locate, and the branch with nothing recorded would stay. (1) Refuse without asking origin. It
is the strongest alternative, for the reason given above, and it is rejected for the report it
cannot give. (2) Give the manual run a locate: it changes what every fresh manual run costs and
does, and `single-entry-task-run` redesigns that entrance. (3) Check in
`G/PushBestEffortTaskRepository.java:75-78`, which wraps both creations: one call site in place
of two, in a class whose subject is the push after a write. A precondition of the creation
belongs to the creation.

**D4. A claimed take parks the task through the park of a quarantine, in an arm of its own.**

*Context:* driven by FR4, NFR-R1 and NFR-O1.

The existing owner of "this task needs a person, now, and no attempt is spent" is
`A/take/TakeQuarantinePark.java`. It parks with `ParkReason.INFRA`, logs the event
`TASK_QUARANTINED`, reads the recorded state for the result, and returns
`TakeResult.AwaitingHuman`. It has two arms today: a branch shape that cannot be converged, and
a boundary violation, which has no shape and brings its own sentence.

A gone branch takes a third arm of the same kind as the second:

- `A/port/git/BranchGoneException.java` carries the task id and the `GoneBranch`. It is thrown
  by `G/GitTaskBranches.java` (`classifyShape`), `G/TaskBranchAdoption.java`,
  `G/DeliveredBranchReader.java` for the location `Gone`, and by the creation (D3).
- `A/ClaimedRunFailureDispatch.java` gets the arm `case BranchGoneException gone ->
  quarantinePark.onGone(order, gone)`.
- `TakeQuarantinePark.onGone` parks with `BranchQuarantineReport.ofGone(taskId, gone, facts)`.
  The report opens with "Branch gone:", then the three parts of D5, with the sentence on the
  recovery attempts consumed before the third part, as the other reports of that class have it.

The decorator `A/serve/RemoteOutageSignalingTaskBranchGit.java` signals only for "origin could
not be asked", so a gone branch opens no condition, and the exception passes through it
unchanged.

What "once" rests on. The park is the tracker's parked state, which a later pickup skips, as it
skips a quarantined task today. When a person returns the task without restoring the branch,
the next pickup reads the same refs and parks it again, once for that return. When the park
write itself fails, the result still ends the run for a human, as for a quarantine, and the
reaper returns the task, which is then parked at its next pickup.

Crash consistency (`.claude/rules/crash-consistency.md`). The refusal has no durable step in
git. A kill before the park leaves the refs as they were, and the next pickup refuses the same
way. No intent record and no new kill window exists, so no kill point is added to the harness.

The overlap with `unify-run-ending`. That change moves `ParkReason` into `domain`, replaces the
arms of `ClaimedRunFailureDispatch` by one classification, and gives the park one guarded
entrance. This change is written on the code as it is and adds one arm and one park method.
Whichever lands second reads the other's arm again (D10).

*Alternatives rejected:* (0) No new ending, let the take crash with a counted attempt: the fuse
calls a person after the usual number of crashes, each of which reads the same refs, and the
diagnosis lies under that many identical aborts. That is the loop the quarantine park exists to
prevent. (1) A new branch shape `Gone` with the disposition `QUARANTINE`. It is the strongest
alternative: the sealed set would force every reader to name the case, and `gnomish status`
would print the shape by its existing rule. It is rejected for three reasons. The shape set is
the classification of a branch tip, and there is no tip. The stable requirement "Total
branch-shape classification" and its table in ADR 0003 would gain a member that no classifier
of a tip produces. And the sealed type `BranchLocation` gives the same enforcement one layer
lower, where the fact is found. (2) Map the location to the shape `Unknown` or `Corrupt`, as a
refused fetch maps to `Corrupt`: the report would then say "classifies as an unrecognized
combination" and advise the inspection of files. (3) Release the claim as a usage error: the
task is taken again at once, which is the loop of today.

**D5. One owner composes the report, and an enum of readers is the only way to print it.**

*Context:* driven by FR8, FR11, NFR-O2, UX1 and UX2.

The pattern is the one of `BaseRefusal`, `BaseRemedy` and `BaseRefusalReader`: the place that
finds the fact says it as a value, and the text is written by an enum that names who reads it.
The types of that pattern are about a base and are not reused. The pattern is.

`A/port/git/GoneBranchReader.java` is an enum with three members, and it is the only code that
turns a `GoneBranch` into text:

- `CLAIMED_TASK`, for the park comment of a take.
- `MANUAL_TASK`, for `gnomish run` and `gnomish admit`.
- `INSPECTION`, for `gnomish status` and `gnomish usage`.

Each member answers the three parts in order.

1. What the factory saw, the same for every reader: "Origin carries no branch gnomish/<task>,
   and an earlier branch of this task left: the tracking ref refs/remotes/origin/gnomish/<task>
   in this clone at <commit>; the factory register refs/gnomish-factory/<task> in this clone at
   <commit>; the factory register at origin at <commit>." Only the refs that were found are
   named. In a clone without origin the sentence opens "This clone has no origin and holds no
   branch gnomish/<task>".
2. The likely causes, the same for every reader: "The branch was deleted by hand, or by the
   hosting service after a merge, or the task was returned to work after it was delivered."
3. What a person can do, by reader. For `CLAIMED_TASK`: "To continue the work, restore the
   branch gnomish/<task> at origin at <restoreAt> or at a descendant of it, and return the task
   to the ready state. Otherwise close this task and create a new task: the factory starts no
   task a second time." For `MANUAL_TASK` the first action ends "and continue with `gnomish run
   --resume <task>`", and the second reads "Otherwise start the work under another
   `--task-id`". For `INSPECTION` the third part names both readings.

The second action has one owner of its own, `A/port/git/NewTaskAdvice.java`, a constant with
the sentence "close this task and create a new task". Three texts use it: the report of a gone
branch, `BaseRefusalReader.PINNED_TASK` (D7) and the quarantine report of a changed history
(D8). The sentence names no branch, because a new task has another id and its branch does not
meet the old one. How a person keeps or discards the old branch is written once, in the
operator guide (D7).

What a remedy may name. Only an action a person can carry out: restoring a branch at a commit
the report names, returning a task, closing a task, creating a task. A branch can be restored
in a hosting service, or by a push of the named commit from a clone that holds it. That push
creates a ref. No report names a command that deletes a ref, in the clone or at origin.

The exception carries the value, and its message is the text for `MANUAL_TASK`, because the
only place that prints the message of an uncaught `BranchGoneException` is a manual command
(D6). A claimed take never prints the message: it reads the value and asks `CLAIMED_TASK`.

*Alternatives rejected:* (0) No owner, each consumer writes its sentence: four consumers, and
the texts of today drifted in exactly that way (the advice about files, the restart steps). (1)
Reuse `BaseRemedy.RepairOrReplace` with the action as text: its meaning is "repair this base or
do without it", its reader enum names readers of a base, and the report of a gone branch has a
part, the causes, that a base refusal has no place for. (2) Compose the text in the git adapter
and carry it as one string, as `BranchLocation.Refused` does: the adapter would then write
sentences about tasks and the tracker, which are the core's words, and the manual run could
not get its own third part.

**D6. A manual command refuses with exit code 2, and an inspection shows what it has.**

*Context:* driven by FR6, FR7, UX2, UX3 and NFR-O1.

Manual commands. `BranchGoneException` joins the families whose own message is the operator's
line (`A/RunExceptionReporting.java:55-64`), and `A/RunExitCodeMapper.java` gives it exit code
2, the code of a refusal the operator can act on. No runner catches it. This serves the fresh
run on the host and in a container, `gnomish run --resume`, whose adoption throws it
(`G/TaskBranchAdoption.java:86-116`), and `gnomish admit`
(`A/AdmitCommand.java:81`). The sandboxed fresh run creates the task before its first box
(`A/ContainerGitModeRunner.java:77-86`), so no box is started.

The overlap with `unify-run-ending`, which gives the exit codes one table: its table takes this
entry (D10).

Inspection. `G/BranchStateReader.java` and `G/UsageHistoryWalker.java` answer the location
`Gone` with a new result that carries the `GoneBranch` and what the reader would have answered
for the clone's refs without it: the state of the tracking copy when the clone holds one, read
as the unobserved copy is read today, or nothing. `A/StatusCommand.java` and
`A/UsageCommand.java` print that first part as they print it today, or `task not found:
<task>`, then the report for `INSPECTION` on the human path, and exit as for the first part:
the code of the copy, or 6. The `--json` output is the document of the copy, or nothing.

The WARN of a copy that was not refreshed stays one line, and its reason reads "origin answered
that it carries no branch of this task" in place of git's "couldn't find remote ref".

What the existing rules of `cli/task-inspection` fix, and what follows. "External status
reader" gives the lookup order "a remote-tracking ref already present, only when origin cannot
deliver", so a clone with a tracking ref shows the copy. "Missing task reported plainly" gives
"task not found" for a branch that exists neither locally nor on origin. This change keeps both
answers and both exit codes. What it adds is the report after them. That is a printed line the
existing scenario "Deleted branch after merge" does not have, and two clones still exit
differently for one origin. Both are Q1 and Q2 of the proposal.

The list mode enumerates refs with no fetch (`G/TaskBranchLister.java`), so it cannot know
that origin lost a branch. It shows the row of the clone's last contact with origin, and the
guide says so (NG3 of the proposal).

*Alternatives rejected:* (0) No change of the inspection: the take would park a task with a
report that `status` contradicts with a calm "not found" or with a copy that "may be older than
origin's". (1) "Task not found" in every clone, with the tracking ref deleted so that the list
agrees: the factory deletes no ref (FR9). (2) Exit code 7 for a gone branch, as for a branch a
take would quarantine: it changes the exit code of the common case, a merged task whose branch
the hosting service deleted, from 6 to 7.

**D7. Every text that advised a restart advises a new task.**

*Context:* driven by FR11, UX5 and M5.

What was found, by `grep -rniE "restart a task|start the task again|whose branch is refused"`
over the main sources, the test sources and the documents:

| Text | Where | What it becomes |
|---|---|---|
| The advice of a pinned task without a repairable base | `A/port/git/BaseRefusalReader.java:23-24` | `NewTaskAdvice`, with no steps and no file name |
| The paragraph "To restart a task whose branch is refused", its fenced block of seven commands, and the sentence after it | `docs/releases/v0.2.0.md:100-116` | A paragraph "A task whose branch is refused is not started again": close the task, create a new task, and see the guide for the old branch. The block is removed |
| "Before you upgrade, let every task in flight finish, or leave it parked and plan to restart it" | `docs/releases/v0.2.0.md:79-80` | "... or leave it parked and plan a new task for its work" |
| The specs that hold the old sentence | `AT/port/git/BaseRefusalSpec.groovy:35-36`, `AT/take/ParkedBaseTrailerSpec.groovy:27-28`, `BT/app/GonePinnedBranchSpec.groovy:49-50`, `GT/UndeliveredBaseRefreshSpec.groovy:98` | The new sentence |
| The reader of the fenced block and the feature that runs it | `BT/app/VersionOneBranchFixture.groovy:121-143`, `BT/app/VersionOneBranchMigrationSpec.groovy:65-94` | See below |

The operator guide gets one home for the rule, a section "A task is not started a second time"
in `docs/guides/operator-guide.md`. It says: what the factory does when a branch is gone; the
two actions; how to restore a branch at a commit; that the old branch may stay, because a new
task has another id; how a person discards it when he wants to (in the hosting service, or with
git in his own clone); that a register which stays at origin harms nothing; and that
`git fetch --prune origin` in a factory clone removes the tracking refs of deleted branches,
after which a task with no register is a new task for that clone. The guide is a person's
document and may name such commands. The factory's messages name none.

The fate of `VersionOneBranchFixture.applyReleaseNotesRestart` and
`releaseNotesRestartSteps`, by the rule for a decision that deletes
(`.claude/rules/design-decisions.md`).

- Callers: `applyReleaseNotesRestart` has one, `BT/app/VersionOneBranchMigrationSpec.groovy:73`.
  `releaseNotesRestartSteps` has one, `applyReleaseNotesRestart`
  (`VersionOneBranchFixture.groovy:127`). `releaseNotesSection` has a second caller,
  `VersionOneBranchMigrationSpec.groovy:55`, and stays.
- Duties: they prove that the text an operator reads in the notes is true, by running it as it
  is written, and the feature then proves that a take after it starts at the first stage in
  visit 1 on a branch of version 2.
- Carriers: the block they read is removed, so both methods are deleted. The duty "the notes
  are true" moves to the feature, which is rewritten: the refused task stays parked, a new task
  with another id is taken, it starts at its first stage in visit 1 on a version 2 branch, and
  the refs of the old task are unchanged. A second assertion holds that the notes quote
  `NewTaskAdvice`, as the neighbouring feature holds the quoted diagnosis
  (`VersionOneBranchMigrationSpec.groovy:53-63`). What the old feature proved beyond that, a
  fresh start of the same task after every ref was removed by hand, is the scenario "Nothing
  anywhere is a new task", which the spec of the measured take holds.

The stable scenario "The steps of the release notes restart a refused task" keeps its title,
which OpenSpec does not let a MODIFIED block change, and gets the new text and a note
(Q3 of the proposal).

*Alternatives rejected:* (0) No change of the texts: the factory would refuse a state that its
own notes tell the operator to produce on every other instance. (1) Keep the steps as "how to
discard the old branch" and keep the spec that runs them: the block ends with two pushes that
delete refs at origin, and a spec that runs it and then returns the same task proves a flow the
owner ruled out.

**D8. The quarantine report gives advice by what the diagnosis names.**

*Context:* driven by FR10 and UX4.

`A/branch/BranchQuarantineReport.java:118-137` chooses the next step by the type of the shape,
and every `Unknown` gets the advice to inspect files under `.gnomish-task/`.
`D/branch/BranchShapeClassifier.java` builds `Unknown` in four places. Three name a file
(`:92`, `:170`, `:173`). The fourth, `:119-122`, is a register that is not an ancestor of the
tip, and no file repairs it. That state is reached when the history of a branch is changed by
hand: a reset, a rebase or an amend in the clone, or a forced push to origin.

`BranchShape.Unknown` gets a second component, an enum `Subject` with `ENVELOPE` and `PAIR`.
The classifier sets it at its four places. The shape stays `Unknown`, with the owner and the
disposition it has (NG7 of the proposal). `BranchQuarantineReport.nextStep` gives the `PAIR`
subject this text:

"Next: the task branch no longer contains the commit its factory register names, so its history
was changed after the factory's last record. No file on the branch repairs that. To keep the
recorded work, put the branch back on a descendant of <register> and return the task to the
ready state. Otherwise close this task and create a new task."

The last sentence is `NewTaskAdvice` (D5).

*Alternatives rejected:* (0) No type, one text for every `Unknown` that says "if the diagnosis
names a file": the reader must then choose, which is what the report exists to do. (1) A new
shape `Rewritten`: it changes the closed shape set and every `switch` over a shape, for one
sentence of advice.

**D9. Sync surfaces.**

This change adds no parallel implementation. The rule "is this branch gone" has one
implementation, `G/GoneBranchCheck.java`, which the classifier and both creations call (the
shared abstraction, first in the order of `.claude/rules/manual-sync-pairs.md`). Rejected: the
rule written into each creation, as a declared pair.

It touches both ends of one declared pair, and the mirrored edit is in scope:
`G/GitTaskRepository.java` and `G/GitObjectsTaskRepository.java` ("Kept in sync with", `:56`
and `:63`). Both call `GoneBranchCheck.beforeCreation` first in `createTask`, and each marker
gains the sentence that no ref is written before that call.

The pair `A/GitModeRunner.java` and `A/ContainerGitModeRunner.java` (`:64`, `:25`) is not
edited: neither catches the refusal (D6). `docs/sync-pair-registry.md` holds no row for either
pair today, so no row changes.

**D10. The order with the siblings.**

1. `fix-torn-pair-read` is archived first. This change builds on its classifier, its
   `RefLookup`, its `BaseRefusal` and its scenario "An inspection shows the earlier copy of a
   branch the fetch did not deliver", which stays true: a gone branch is one of the reasons the
   copy was not refreshed.
2. `answer-git-questions-once` may land before or after. Its NG8 names the restart of a task as
   the change that follows it. If it lands first, task group 0 reads what it changed in two
   places: `OriginRemote.url` in place of `isConfigured`, and its table of exit codes for
   `ls-remote`, from which `OriginPairListing` then builds its answer. If this change lands
   first, that change adds `G/OriginPairListing.java` and `G/GoneBranchCheck.java` to its lists
   of files that read a git exit code.
3. `model-branch-register-pair` comes after. It was written on the earlier form of this change
   and relies on classes that no longer exist: a removal of a left register, a replacement at
   origin and a push form with a lease. Its artifacts must be corrected before it starts. What
   it takes from this change is `OriginPairListing`, `GoneBranchCheck` and the variant
   `BranchLocation.Gone`.
4. `unify-run-ending` and `single-entry-task-run` come after this change. The first reads the
   new arm of `ClaimedRunFailureDispatch`, the new park method and the new entry of the exit
   code table. Its scenario "The restart steps move a branch with the old text" names steps
   that the release notes no longer hold. The second reads that `createTask` begins with the
   check of D3.
5. `own-sandbox-box` takes the measurement of task 1.7 (NG10 of the proposal).

**D11. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `G/OriginPairListing.java` (D1) | Origin's answer about a task's branch and register: `Carries`, `NoBranch`, `Unanswered` | A clone with an `origin`. The network | `G/UndeliveredFetchClassifier.java` (`heldCopy`, `noCopy`), `G/GoneBranchCheck.java` (`beforeCreation`) | `RemoteBranchTip.confirmBranch` is deleted. The sweep: `grep -rn "confirmBranch" --include='*.java' .` is empty | The sealed type. `BT/architecture/PairReadBoundarySpec.groovy` lists the file with its reason, in place of the entry it holds for `RemoteBranchTip.confirmBranch`, and `BT/architecture/UntrustedTextGateSpec.groovy` holds its parser warrant |
| `G/GoneBranchCheck.java` (D2, D3) | Whether the branch of a task is gone, as `GoneBranch` | A `.git`. The network only in `beforeCreation`, and only when the clone holds a tracking ref or a register of the task | `G/UndeliveredFetchClassifier.java` (`after`), `G/GitTaskRepository.java` and `G/GitObjectsTaskRepository.java` (`beforeCreation`, first in `createTask`) | The fallback of `heldCopy` to the unobserved copy when origin answers "no branch", and `NotFound` from `noCopy` beside a register. The creation of a head beside a register that was left | `GoneBranch` has no public constructor outside its package, and a feature of `BT/architecture/PairReadBoundarySpec.groovy` lists the one file that constructs it. The identity spec: the take and the creation give one `GoneBranch` for one state, on the host and with a box (`BT/app/GoneBranchAtTakeSpec.groovy` and its container twin) |
| `A/port/git/GoneBranchReader.java` (D5) | The report of a gone branch, `UntrustedText` | Nothing | `A/branch/BranchQuarantineReport.java` (`ofGone`), `A/port/git/BranchGoneException.java` (its message), `A/StatusCommand.java`, `A/UsageCommand.java` | None existed. The texts of today for the same state are removed with their producers: the "not refreshed" reason for a gone branch, and the advice about files for a branch with nothing recorded | The enum is the only code that reads the components of `GoneBranch` for text: a feature of `AT/port/git/GoneBranchReaderSpec.groovy` scans the main sources for another reader |
| `A/port/git/NewTaskAdvice.java` (D5, D7) | The sentence "close this task and create a new task", a constant | Nothing | `A/port/git/GoneBranchReader.java`, `A/port/git/BaseRefusalReader.java` (`PINNED_TASK`), `A/branch/BranchQuarantineReport.java` (`nextStep`, the `PAIR` subject) | The literal of `BaseRefusalReader.java:23-24`. The sweep: `grep -rn "start the task again\|releases/v0" --include='*.java' application adapters bootstrap/src/main` is empty | A feature of `AT/port/git/GoneBranchReaderSpec.groovy` that scans the main sources for the words "create a new task" outside the constant |

## Risks / Trade-offs

- [A delivered task that someone moves back to ready is parked, where a clone with no ref of it
  used to start it again.] → That is the decision: new work needs a new task. The report names
  the cause.
- [A hosting service that deletes merged branches leaves a register at origin for every
  delivered task, so `gnomish status` of such a task prints several lines where it printed
  one.] → Q1 of the proposal. The exit code does not change.
- [A person who wants the same task to run again can still remove every ref by hand.] → Then
  the task is a new task for the factory, by the owner's decision, and the guide says so.
- [The tracking ref of a gone branch stays and costs the delivered-branch pass one failing
  fetch and one listing for each tick.] → NG3 of the proposal. Task 1.6 measures it.
- [The creation asks origin once more in a clone that holds a ref of the task and no local
  branch.] → One `ls-remote`, only in that state (NFR-P1).
- [A fresh manual run beside a tracking ref alone refuses, where it used to work.] → Q4 of the
  proposal.
- [The report names a commit to restore at that only the factory's clone may still hold.] →
  The report says where each ref is, so the operator knows which store holds the commit.
- [The container path was not run before this design was written.] → Task group 1 writes its
  red spec with a real box before any fix. If a row fails for another reason than the one read
  from the code, the task stops and the design is corrected.
- [`model-branch-register-pair` is written on classes this change no longer adds.] → D10. Its
  artifacts are corrected through `/opsx:update` before it starts, and task 8.3 hands over the
  list.
- [This change and `answer-git-questions-once` edit `UndeliveredFetchClassifier` and
  `RemoteBranchTip`.] → They are not applied at the same time. Task group 0 reads the code
  again.

## Migration Plan

Nothing is migrated. A task that the old code left with a branch that has nothing recorded on
it beside a register keeps that branch: its clone holds a local branch, so the take resumes it
and quarantines it as today, and the operator closes the task. A task that loops today on a
tracking ref is parked at its first pickup after this change.

## Open Questions

The four questions for the owner are in `proposal.md`, "Open Questions": the lines `status`
adds after "task not found" (Q1), the two exit codes of `status` for one origin (Q2), the
scenario title that keeps the word "restart" (Q3), and the fresh manual run beside a tracking
ref alone (Q4).
