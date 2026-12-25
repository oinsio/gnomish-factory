# Proposal: refuse-task-with-gone-branch

## Why

A task that the factory worked on has a branch at origin, `gnomish/<task>`, and a factory
register, `refs/gnomish-factory/<task>`. Sometimes the branch disappears from origin while the
task is still open or is returned to work. An operator deletes it by hand. A hosting service
deletes it after a merge and leaves the register, because its web interface removes only refs
under `refs/heads`. Or a task that was delivered is moved back to ready.

The factory then meets a task that had a branch and has none. What it does today was measured on
2026-12-23 on a real take from a `serve` slot (macOS, git 2.56.1) and on a scratch origin on
2026-12-24. The result depends on which refs of the earlier branch are left:

| What is left | What a claimed take does today |
|---|---|
| A tracking ref in the clone, with or without a register | The fetch fails with `couldn't find remote ref`. The locate answers the earlier copy as "not refreshed". The take releases its claim outside the abort accounting and opens the outage condition of origin, while origin answers. The task is taken again at once. No attempt is counted and no person is called |
| A register in the clone alone | The creation of a new branch fails. On the host a branch with nothing recorded stays in the clone, and the next take quarantines the task with advice to repair files under `.gnomish-task/`. Over bare objects the creation fails with "cannot lock ref ... reference already exists" on every attempt |
| A register at origin alone | The take creates a new branch, and its first push is rejected whole: `[rejected] (non-fast-forward)` for the register and `[rejected] (atomic push failed)` for the branch |
| Nothing, in the clone or at origin | The take starts the task on a new branch. This case works |

In three of the four rows the task never reaches a person with a message that says what
happened. In one of them the factory tells the operator to repair files that are not the
problem.

The owner decided on 2026-12-24 how the factory treats such a task. A task is not sent to work
a second time. A team that gives up the work of a task closes it and creates a new task. So the
factory does not repair a missing branch: it removes no ref, forces no push and starts no new
branch for the same task. It stops, and it says what the problem is, what the likely cause is,
and what a person can do. A task of which no ref is left anywhere is a new task for the factory
and starts as one.

Two texts of the factory say the opposite today. `docs/releases/v0.2.0.md` has a paragraph "To
restart a task whose branch is refused" with seven git commands, and every refusal of a pinned
base names that paragraph (`BaseRefusalReader.PINNED_TASK`). Release 0.2.0 is not tagged, so
both are corrected here.

The gap is known. It is NG12 of `fix-torn-pair-read`, NG8 of `answer-git-questions-once` and
NG5 of `model-branch-register-pair`. Each of them names a change called
`refuse-task-with-gone-branch` as its pickup. This change takes all three up under its new
name, and it answers them by a refusal and not by a restart.

## What Changes

- The factory tells a gone branch from a new task. A branch is gone when the clone holds no
  local branch of the task, origin answers that it carries no such branch, and an earlier
  branch left a ref: a tracking ref in the clone, a factory register in the clone, or a factory
  register at origin. With none of the three the task is new and starts fresh, as today.
- A claimed take of a task whose branch is gone parks the task once for a person. It counts no
  attempt, releases no claim outside the abort accounting, opens no outage condition, and
  writes no ref.
- The creation of a branch refuses before it writes a ref, a worktree or a commit, when the
  clone holds a tracking ref or a register of the task and no local branch. One implementation
  serves the creation through the task worktree and the creation over bare objects.
- A manual `gnomish run`, fresh or with `--resume`, and `gnomish admit` refuse such a task with
  exit code 2 and the same report.
- `gnomish status <task>` and `gnomish usage <task>` print the same report and change nothing.
  Their exit codes stay what they are today.
- One owner composes the report. It has three parts in this order: what the factory saw, the
  likely causes, and the two things a person can do. The first is to restore the branch at
  origin at a commit that contains the registered commit and to return the task. The second is
  to close the task and to create a new task.
- The quarantine report of a branch whose tip no longer contains the commit its register names
  gives advice about the branch's history, with the same two actions, and not about files.
- Every text that told an operator to start the same task again is corrected: the refusal of a
  pinned base, the release notes of 0.2.0, the operator guide, and the specs that hold those
  texts. One constant holds the sentence "close this task and create a new task".
- Origin is asked about a task in one listing that names the branch and the register.

Nothing is removed and nothing is forced. The rule "the factory never forces a push" (ADR 0002)
and its build gate `NoForcePushGuardSpec` stay as they are.

Order: this change starts after `fix-torn-pair-read` is archived, because it builds on that
change's classifier, its three-way ref read and its `BaseRefusal`. It is written against the
code before `answer-git-questions-once`, and either order with that change works (design D10).
It lands before `model-branch-register-pair`. The requirement "Routing decides only on
origin-confirmed state" of `tracker/tracker-take` is modified by `fix-torn-pair-read` and by
this change. This delta is layered on that one and says what must survive.

No file format and no option changes. One exit path changes for the operator: a claimed take
that used to loop or crash now parks the task. Nothing is breaking for a script, apart from the
lines `status` and `usage` add (Open Questions, Q1).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `tracker/tracker-take`: the requirement "Routing decides only on origin-confirmed state" is
  modified: a fresh claim needs that no ref of an earlier branch is left. Requirements are
  added on the park of a task whose branch is gone, on the three parts of the report, on the
  advice of a quarantine report, and on the texts that advised a restart.
- `git/git-task-persistence`: requirements are added on origin's one listing, on the refs that
  make a branch gone, on the refusal of a creation, and on the rule that nothing is repaired.
  The requirement "State-file JSON contract v1" is modified in one scenario and one note: the
  release notes no longer give steps that start the same task again.
- `cli/manual-run`: one requirement is added on the refusal of a manual run.
- `cli/task-inspection`: the requirement "Missing task reported plainly" gains a note, and one
  requirement is added on what `status` and `usage` print for a gone branch.

## Impact

- `adapters/git`: a new listing of origin's pair (`OriginPairListing`), a new owner of the
  question "is this branch gone" (`GoneBranchCheck`), `UndeliveredFetchClassifier`,
  `RemoteBranchTip` (one method deleted), `GitTaskRepository`, `GitObjectsTaskRepository`, and
  the readers that switch over a location (`GitTaskBranches`, `TaskBranchLocator`,
  `TaskBranchAdoption`, `DeliveredBranchReader`, `BranchStateReader`, `UsageHistoryWalker`,
  `UnrefreshedTrackingRead`).
- `application`: one new variant of `BranchLocation`, the value `GoneBranch`, the exception
  `BranchGoneException`, the one owner of the report `GoneBranchReader`, the one sentence
  `NewTaskAdvice`, `BaseRefusalReader`, `BranchQuarantineReport`, `TakeQuarantinePark`,
  `ClaimedRunFailureDispatch`, `RunExitCodeMapper`, `RunExceptionReporting`, `StatusCommand`,
  `UsageCommand`, `BranchStateResult`, `UsageHistoryResult`.
- `domain`: `BranchShape.Unknown` says whether its diagnosis is about a file or about the pair,
  and `BranchShapeClassifier` sets it. No shape is added.
- `docs`: `docs/releases/v0.2.0.md`, `docs/guides/operator-guide.md` (a new section),
  `docs/guides/operator-guide-inspect.md`, `docs/guides/operator-guide-run.md`,
  `docs/glossary.md`.
- Tests: new specs on a real clone and a real origin, with a real box for the container path.
  `VersionOneBranchFixture` loses its reader of the restart steps, and
  `VersionOneBranchMigrationSpec` proves the new advice. `NoForcePushGuardSpec` is not touched.
- No new module, no new dependency between modules, no new library. The git floor (2.56) does
  not change. The git modules gain no dependency on the core.

## Goals

- G1: a task whose branch is gone from origin reaches a person once, with a report that needs
  no log to be understood.
- G2: the factory changes no ref because a branch is gone. No register is removed, no tracking
  ref is deleted and no push is forced.
- G3: the factory starts no second branch for a task that had one, as far as a ref of the
  earlier branch shows it.
- G4: no text of the factory advises to start the same task again.
- G5: the take, the manual run and the inspection commands say the same thing about such a
  task, from one owner.

## Non-Goals

- NG1: a clone that holds a local branch of a task whose branch origin lost. The locate answers
  the local branch without a fetch, the take resumes it, and the reconciliation with origin
  pushes the branch to origin again, so the factory restores the branch without a word. The
  factory cannot tell this state from a first push that never reached origin, which is an
  ordinary state. A tracking ref beside the local branch would tell them apart, and the code
  that would read it is the reconciliation, which this change does not touch. Pickup: the
  sibling `model-branch-register-pair`, whose delivery owns "origin does not carry the branch"
  (its `ensureCarried`), or the first report of a deleted branch that came back at origin.
- NG2: a fresh manual `gnomish run` in a clone that holds no ref of the task, while origin
  holds a branch or a register of it. The manual run does not locate, and it asks origin only
  when the clone holds a ref of the task (design D3). It creates a local branch, and its first
  push is rejected with git's words. Pickup: the change that gives the manual run a locate
  (`single-entry-task-run` gives every run one entrance), or the first report of a manual run
  that forked a second branch for a task.
- NG3: the tracking ref of a gone branch stays in the clone, by the decision that the factory
  deletes no ref. The list mode of `gnomish status` goes on showing its row. The
  delivered-branch pass of `serve` hands a row of the shapes `Unregistered` and
  `CompletedUncleaned` to the claimless cleanup on every tick, and each tick then runs one
  fetch that fails and one listing. Task 1.6 measures it. The operator guide names what a
  person can do in the clone. Pickup: the first report of a `serve` log or a tick that such
  refs slow down, or the change that gives the delivered-branch pass a memory between ticks.
- NG4: a local branch without its register. It is NG5 of `fix-terminal-receipt-convergence`,
  whose pickup is "the change that next touches the local arm of the task-branch locate or the
  quarantine park". This change adds an arm beside the quarantine park and does not touch the
  park of a shape or the local arm of the locate. One producer of that state goes away: a
  branch is no longer created beside a register that was left (FR5). Pickup, restated: the
  change that next touches the local arm of the locate or the park of a quarantine shape, or
  the sibling `model-branch-register-pair`.
- NG5: the second locate of a claimed take. It is NG7 of `fix-terminal-receipt-convergence`,
  whose pickup is "the change that next touches the claimed take's routing (`TakeWorkRouter`)
  or its resume bootstrap". This change touches neither: the refusal leaves the first
  classification as an exception. Pickup, as written there, and the entry
  "model-task-run-aggregate O2" of `docs/refactoring-register.md`.
- NG6: the entry "model-task-run-aggregate O1" of `docs/refactoring-register.md`. Its evidence
  names `GitTaskRepository` and `GitObjectsTaskRepository`. This change adds one call at the
  start of `createTask` in both and adds neither a `RunCommand` variant nor a
  `TaskLifecycleEvent`. Pickup, as the entry states: the change that adds one of them, or a
  third medium.
- NG7: a new branch shape, for a gone branch or for a pair that diverged. A gone branch is no
  shape of a branch, because there is no branch to classify, and it parks through an arm of
  its own (design D4). A diverged pair stays `Unknown`, and only its advice changes (FR10).
  Pickup: the sibling `model-branch-register-pair`, which names the standing "Diverged" in its
  state table.
- NG8: one model of the pair. This is the sibling `model-branch-register-pair`, which lands
  after this change. It moves the answer of the locate into the git library, and the new
  variant with it (design D10).
- NG9: host mode's shared ref store, where the gnome can write a tracking ref or a register
  and so make its own task park. This stays NG3 and NG10 of `harden-verification-integrity`.
  The refusal writes nothing, so a gnome gains nothing but a park of its own task.
- NG10: the kept container environment of a task that starts fresh under an id that was used
  before. A kept box is not a ref, so the check of this change does not read it. Nobody has
  measured what a fresh take does beside a kept box of the same task id. Task 1.7 measures it.
  Pickup: the sibling `own-sandbox-box`, which owns the box and its disposal, with that
  measurement as its input.
- NG11: a command of the factory that discards an old branch. The guide says in words how a
  person keeps or discards it. Pickup: the first report of an operator who needed it.

## Users & Scenarios

- U1: a hosting service deleted the branch of a delivered task after its merge and kept the
  register. Someone moves the task back to ready. Today the take creates a new branch and
  crashes on its first push. After this change the task is parked once, and the comment says
  that the branch is gone, that the task was probably delivered, and that new work needs a new
  task.
- U2: an operator deletes a task's branch at origin by hand and returns the task. An instance
  whose clone still holds the tracking ref picks it up. Today it returns the claim in a loop and
  holds every other task behind an outage condition. After this change the task is parked once.
- U3: an operator deleted a branch by mistake. He reads the park comment, restores the branch
  at the commit it names, and returns the task. The next pickup resumes the branch.
- U4: an operator starts `gnomish run` for a task id whose branch he deleted by hand. Today a
  branch with nothing recorded is left in the clone. After this change the run refuses with exit
  code 2, creates nothing, and says to resume after a restore or to use another task id.
- U5: an operator runs `gnomish status <task>` for such a task. He sees the last copy the clone
  holds, when it holds one, and the report that origin no longer carries the branch.
- U6: a task is quarantined because its branch was rewritten by hand. The report says what
  happened to the history and names the two things the operator can do.
- U7: a task whose base pin can no longer be repaired is refused. The report says to close the
  task and to create a new one, and no longer names seven git commands.
- U8: an operator returns a task of which no ref is left, in the clone or at origin. The
  factory starts it as a new task.

## Requirements

### Functional

- FR1: a branch of a task is gone when the clone holds no local branch of the task, origin
  answers that it carries no such branch, and at least one of three refs exists: the clone's
  tracking ref of the branch, the clone's factory register of the task, origin's factory
  register of the task. In a clone that has no origin, the clone's own two refs decide.
- FR2: a task of which none of the three refs exists is a new task. A take of it routes to a
  fresh claim and creates the branch, as today.
- FR3: origin is asked about a task in one listing that names the branch and the register by
  their full ref names. An origin that did not answer makes no branch gone.
- FR4: a claimed take of a task whose branch is gone parks the task once for a person, through
  the park a quarantined branch takes. It counts no attempt, does not release the claim outside
  the abort accounting, signals no outage of origin, and writes no ref.
- FR5: the creation of a task's branch refuses before it writes a ref, a worktree or a commit,
  when the clone holds a tracking ref or a register of the task and no local branch. The
  creation through the task worktree and the creation over bare objects use one implementation.
  With neither ref in the clone the creation asks origin nothing.
- FR6: a manual `gnomish run`, fresh or with `--resume`, and `gnomish admit` refuse a task whose
  branch is gone with exit code 2, with the report and no stack trace. They remove nothing.
- FR7: `gnomish status <task>` and `gnomish usage <task>` print the report for such a task.
  They show the clone's copy first when it holds one, and "task not found" otherwise. Their exit
  codes do not change, and they change no ref.
- FR8: one owner composes the report of a gone branch for every reader. It has three parts in
  this order: what the factory saw (the task, the branch, each ref that is left with its place
  and its commit), the likely causes, and the two actions. It names no command that deletes a
  ref and gives no advice about files.
- FR9: the factory removes no register, in a clone or at origin, deletes no tracking ref and
  builds no push with a forcing option, because a branch is gone.
- FR10: the quarantine report of a branch whose tip does not contain the commit its register
  names says that the history was changed, and names two actions: put the branch back on a
  descendant of the registered commit and return the task, or close the task and create a new
  task. It gives no advice about files.
- FR11: no message, report, guide or release note of the factory tells an operator to remove a
  task's branch and to return the same task to work. One constant holds the advice to close the
  task and to create a new one, and every message that gives it uses that constant.

### Non-Functional: Performance

- NFR-P1: a take makes no network call it does not make today. The one question to origin after
  a fetch that did not deliver stays one `git ls-remote`, which now names two refs. A creation
  reads two more refs of the clone, and asks origin once only when one of them is present.

### Non-Functional: Reliability

- NFR-R1: the refusal adds no durable state. It writes nothing to git, so a kill at any point
  leaves the refs as they were, and the next pickup reads the same refs and refuses again. The
  park is the existing tracker write, and a second pickup of a parked task is skipped as today.
- NFR-R2: a ref of the clone that git could not read is not taken for an absent ref. The locate
  and the creation fail with git's words, as `fix-torn-pair-read` decided for every ref read.

### Non-Functional: Observability

- NFR-O1: the park of a gone branch writes the ERROR line a quarantine park writes, with the
  event code of a quarantined task. A refusal of a manual run and an answer of an inspection
  command write no WARN and no ERROR beyond what they write today for the same clone.
- NFR-O2: the report is whole without a log: an operator who reads only the tracker comment
  learns the branch, the refs that are left, their commits and both actions.

### Non-Functional: Security

- NFR-S1: every commit id that reaches the report from origin's listing is checked to be one
  full object id. The report passes through the exits that every text with git's words takes.
  The rule against a forced push keeps its build gate with no exception.

### Non-Functional: Cost

Considered: this change makes no model call and has no cost requirement.

## Operator Experience Criteria

- UX1: the park comment of a gone branch reads, in this order: that origin carries no branch
  `gnomish/<task>` and which refs of an earlier branch are left, where and at which commit;
  that the branch was deleted by hand, or by the hosting service after a merge, or that the
  task was returned to work after it was delivered; and "To continue the work, restore the
  branch at origin at <commit> or at a descendant of it, and return the task to the ready
  state. Otherwise close this task and create a new task."
- UX2: a manual run that is refused prints the same three parts as one calm message with exit
  code 2. Its actions read `gnomish run --resume <task>` and "another `--task-id`".
- UX3: `gnomish status <task>` prints the report after the copy or after "task not found", on
  the human path. The `--json` document does not change.
- UX4: the report of a quarantined branch whose history was changed names the registered commit
  and the tip, and the same two actions.
- UX5: the operator guide has one section that says that a task is not started a second time,
  what the two actions are, and how a person keeps or discards the old branch.

## Success Metrics

- M1: the spec of the measured take passes its five rows on the host: a tracking ref and a
  register, a tracking ref alone, a register alone, a register at origin alone, and nothing.
  Four of the five fail before this change.
- M2: the same five rows pass on the container path, with a real box.
- M3: after each of the four refusing rows, `git for-each-ref` of the clone and of origin
  prints what it printed before the take.
- M4: `NoForcePushGuardSpec` passes with no edit.
- M5: `grep -rn "To restart a task\|start the task again" --include='*.java' --include='*.md'
  application adapters bootstrap docs` is empty.
- M6: the root `./gradlew check` is green.

## Open Questions

- Q1, a printed line for the owner to accept. A team merges a pull request, and the hosting
  service deletes the branch and keeps the register. Later someone runs `gnomish status 42`.
  Today it prints one line, `task not found: 42`, and exits with code 6. The stable spec says
  "without stack traces or warnings". After this change it prints that line and then the report
  of a gone branch, because origin still lists the register. The exit code stays 6. The options
  are: (a) print the report after the line, which is what the artifacts say; (b) keep the one
  line and print the report only when the clone holds a ref of the task; (c) keep the one line
  always, so that only a take and a run say more. The recommendation is (a): the report is the
  truth about the task, it is neither a warning nor an error, and a script that reads the exit
  code or the first line sees no difference.
- Q2, an exit code for the owner to accept. A clone holds the tracking ref of a branch that
  origin lost. `gnomish status 42` shows that copy today and exits as for a branch it found,
  usually with code 0, because the stable lookup order says that a tracking ref is shown when
  origin cannot deliver. A clone without that ref answers "task not found" with code 6 for the
  same origin. This change keeps both and adds the report to both. The options are: (a) keep
  the two exit codes, which is what the artifacts say; (b) answer "task not found" with code 6
  in every clone, and name the commit of the copy in the report; (c) exit with code 7, the code
  of a branch that a take would quarantine. The recommendation is (a): it changes no exit code
  that a spec fixes, the copy is the last state of the task a person can read, and the list
  mode of the same clone shows that copy too.
- Q3, a scenario title that no longer fits. The stable scenario "The steps of the release notes
  restart a refused task" cannot be renamed, because OpenSpec refuses a MODIFIED block that
  lacks a scenario of the requirement. This change keeps the title, rewrites its text to the
  new advice, and adds a note that the title is historical. The other option is to remove the
  whole requirement "State-file JSON contract v1" in one change and to add it again in the
  next one, which moves eleven scenarios twice. The recommendation is to keep the title.
- Q4, a manual run that worked and now refuses. A clone holds only the tracking ref of a branch
  that origin lost, and an operator starts a fresh `gnomish run` with that task id. Today the
  run creates a new branch and its push lands. After this change it refuses, because the same
  refs make a claimed take refuse, and one rule serves both. The other option is to refuse a
  manual run only beside a register, as the first wording of this change's scope said. The
  recommendation is one rule for both: a tracking ref shows that the task had a branch as
  surely as a register does.
