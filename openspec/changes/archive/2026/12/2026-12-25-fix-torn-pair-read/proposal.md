# Proposal: fix-torn-pair-read

## Why

A task has two refs that always move together in one ref transaction: its branch and its factory
register. Git cannot answer two separate lookups from one moment of the ref store, and the factory
reads the two refs by separate lookups. A reader that runs beside a writer can therefore get a pair
that never existed, such as the old branch tip with the new register.

The factory then acts on that pair. A sound task is quarantined as `Unknown` because "the register
is not an ancestor of the branch tip". This failed the CI build of pull request #162 on 2026-12-22
(`InMemoryTakeAdmissionSpec`, "an admission beside a take"), failed the build of `main` on
2026-12-06, and was reproduced locally in 14 of 40 runs under CPU load. The same fault has three
more forms: origin's pair is read back by two lookups after a fetch, a push lets git resolve the
two ref names one after the other, and a branch is created without holding the register it was
observed with.

The gap is known. NG12 of `harden-verification-integrity` deferred "reading the branch tip and the
register in one git process" until "the first task quarantined as `Unknown` whose pair reads
consistent on the next read". That condition is met.

## What Changes

- The pair is read in one git process over one pass of the ref store, so no ref transaction can
  split it. Every reader of the pair takes it from that one reading.
- A read that failed is told from a ref that is absent, for this reader.
- Origin's pair is taken from the report of the touchpoint fetch itself, not from a later read of
  the two tracking refs.
- Every push of a task sends the commit ids of one reading of the pair, never two ref names for
  git to resolve.
- The adoption of a branch from origin creates the local head only while the register is still the
  one that was observed.
- `gnomish admit` names the commit its own write created, not a later reading of the branch.
- A branch that a touchpoint located only at origin is classified and decided on from the pair
  that touchpoint's fetch observed. Today the observed pair is dropped and the clone's tracking
  ref is read again by name.
- A write through the task worktree (host mode) reads the pair first, reads the register's files
  at the commit that reading named, and lands under that same reading. Today it reads the register
  by name several times, decides, and compares the refs with a reading it takes at the very end.
- The command a park report gives the operator for a delivery that failed, and the command a
  refused admission gives for removing a range, push the branch and the register together. Today it pushes the branch alone, which leaves origin's register behind
  the park's commit and makes another clone park the task once for nothing.
- A failure of a take is classified by its cause in every branch shape. Today the resume of a
  parked task wraps its failures as "the repair failed" before they are classified, so an outage
  of origin during such a resume spends a recovery attempt and can park the task for a human.
- `gnomish status` without a task prints one row for a branch whose register git refused to read,
  and the rows of the other branches beside it. Since this change such a read is a refusal and no
  longer "no register", and without the row one such branch would fail the whole list.
- A build gate lists every file that may resolve the local task head or the register, so a new
  separate lookup fails the build.

No operator-facing format, file or command changes. Nothing is breaking.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `git/git-task-persistence`: requirements are added on how the pair is read, observed at
  origin, pushed, adopted and reported.
- `cli/task-inspection`: the requirement on the task list gains the row of a branch that git
  refused to read.
- `tracker/tracker-take`: one requirement is added on how a failure met during a repair is
  classified.

## Impact

- `adapters/git`: `FactoryRegisterRead`, `TouchpointFetch`, `OriginObservation`, `ClosingPush`,
  `FactoryRegister`, `RefTransaction`, `TaskBranchAdoption`, `TaskBranchLocator`,
  `GitOperatorAdmission`, `TaskLifecycleCommitWriter`, and the host write path:
  `WorktreeClosingCommit`, `GitTaskRepository`, `GitAttemptPersistence`, `WorktreeSnapshot`,
  `WorktreeSalvage`, `HostRoundBoundary`, `EnvelopeRestore`, `RegisterBase`, `RequiredTaskJson`,
  `RequiredTaskState`, `TerminalWriteMarker`.
- `adapters/git`: `ParkDeliveryNotes`. `application`: `AdmissionLine`.
  `docs/guides/operator-guide-run.md`: the fence's line and the sentence on mid-round pushes.
  `docs/guides/operator-guide.md`: the command of a refused admission.
- `docs/sync-pair-registry.md`: the rows of the host and container write pairs name the new
  obligation.
- `gittransfer`: `GitTransfer` gains a fetch form that reports what it wrote, and `GitPush.closing`
  takes commit ids.
- `application`: `ClaimedRunFailureDispatch` and `TakeDispositionResume`, for the classification
  of a failure met during a repair.
- `application`: `RemoteOutageSignalingTaskBranchGit` signals an outage of origin for an adoption
  too, since an adoption may now locate the branch again.
- `application`: `BranchLocation.OriginRead.Observed` carries origin's register beside its tip,
  and an observed location carries no ref name. `GitTaskBranches`, `BranchStateReader` and
  `DeliveredBranchReader` in `adapters/git` read an observed location from its pair.
- `bootstrap` tests: one new architecture spec, one amended.
- No new dependency. No change of the git floor (2.56).

## Goals

- G1: no reader, push or adoption of a task acts on a branch and register pair that never existed.
- G2: the fault cannot return unnoticed: a new separate lookup of the pair fails the build.
- G3: the fix adds no retry loop, no lock and no new durable step.

## Non-Goals

- NG1: one pointer instead of the branch and its register. This is NG11 of
  `harden-verification-integrity`, whose pickup condition names "a third decision review whose
  cause is the two pointers into one branch". This change is such a review, and it is deferred
  again on a stated ground: the branch on origin is also moved by people (an operator's push, a
  pull request's branch update), so it would still be read beside the factory's record, and the
  record cannot live inside the branch, where the gnome can write it. Pickup: the change that gives
  host mode a per-task clone (NG3 of `harden-verification-integrity`), or the first defect of the
  pair that one snapshot reading and id-carrying writes cannot express, whichever comes first.
- NG2: telling a failed read from an absent answer in the reads that are not reads of a ref.
  NG12 of `fix-untruthful-operator-reports` deferred the class, with the pickup condition "a
  reader of the register whose absent answer leads to a write". This change meets it and takes
  the class up for every read of one ref (FR2, FR12, design D1 and D11). What stays:
  `VerifiedTip.read` and `GitShowTip.readAtRegister` for a path inside a commit, and the resolvers
  of an operator's revision. Pickup, restated: the change that next touches one of them.
- NG3: the entry "model-task-run-aggregate O1" of `docs/refactoring-register.md` ("This write is an
  outcome's, and maybe an abort's" is worked out again at each step of a lifecycle write). This
  change touches `TaskLifecycleCommitWriter` only to return the commit it wrote, and
  `GitTaskRepository` only to read the pair first (FR8). Pickup, as the
  entry states: the change that adds a `RunCommand` variant or a `TaskLifecycleEvent`.
- NG4: a load test of the snapshot reading in the build. The operator decided on 2026-12-22 that
  the measurements of design D1 are enough and that the existing admission race spec is the
  canary. Pickup: the change that raises the git floor, or that allows a ref backend other than
  reftable, measures D1 again on Linux and macOS.
- NG5: host mode's shared ref store, where the gnome can move both refs. This stays NG3 and NG10 of
  `harden-verification-integrity`.
- NG6: one write path for the lifecycle commits of the two media. This is NG8 of
  `model-task-run-aggregate` (and NG1 of `fix-envelope-medium`). This change touches the host end
  of that pair and brings it under the rule the container end already keeps (FR8), and it adds
  neither a third medium nor a durable step. Pickup, restated: the change that adds a third
  medium, or a durable step to a lifecycle write.
- NG7: a listing of task branches that knows it was cut short. An empty listing of a store with
  no list of tables is not this case and is closed here (design D11). `git for-each-ref` discards the
  error of a damaged ref store, in git 2.56 and on git's main branch, and nothing else lists refs
  with an error. Pickup: the git release whose `for-each-ref` or `show-ref` exits non-zero on such
  a store, at the change that raises the git floor to it.
- NG8: an outcome of its own for a clone whose ref store cannot be read. A claimed run that meets
  it ends in the crash arm, as `BranchTipUnavailableException` documents, and this change widens
  the cases that reach that arm (design D1, D11). The damage is the operator's to fix, like the
  clone's ref format, and the same exception also covers a read cut off by a shutdown, which is
  not. A probe of the store was measured and rejected: `git refs verify` of git 2.56.1 passes one
  damaged store and dies on another. Pickup: the change that splits that exception by cause, or
  the git release whose `refs verify` refuses every damage in the table of design D1, or the first
  task parked by the fuse on such a clone, whichever comes first.
- NG9: the true cause of a refused write. Found at task 1.13. A refused `git update-ref` is read
  as a lost race whatever git said, a held lock or a disk error included:
  `ReplicaPairReconciler` (`adopt`, `follow`) reports a second writer after three passes, and
  `CommitBuilder.advanceRef` in `gitobjects` throws `StaleTipException`, "a ref moved
  concurrently", which the salvage retries. No wrong write follows, because the transaction
  compares both refs; the cause named to the operator can be wrong. A write needs a rule of its
  own, a reading of the refs after the refusal compared with the expected values, which this
  change of the reads does not design. The same holds for a `git branch`, `git add` or commit
  that failed through no mistake of the operator and is reported as a usage error with exit code
  2, and for `TaskBranchCreator`'s `git cat-file -e` of the base commit, where a damaged object
  and a missing one are one answer (an object read, as in NG2). Pickup: the change that next
  touches the retry of one of these writers or adds an outcome to `ClaimedRunFailureDispatch`,
  or the first report of "a second writer" on a clone that has one writer, whichever comes
  first.

- NG10: an ancestry question that git refused. `git merge-base --is-ancestor` exits 0 for yes, 1
  for no and another code for a failure, and its five callers in `adapters/git`
  (`HostBranchProbe`, `RemoteBranchTip`, `FactoryRegister`, `ReplicaPairReconciler`,
  `ForeignRangeRetreat`) read every non-zero exit as "no". Found at task 1.15. It is a question
  about two commits and not a read of a ref, so D11 does not cover it. Pickup: the change that
  next touches one of these five callers, or the first report of a sound branch judged as
  diverged or rewritten on a clone with a damaged object.

- NG13: a task worktree that stands behind the tip it writes on. Found at task 7.3 and measured by
  a temporary spec. A writer that goes past the worktree adds a commit with a new file. The host
  write that was under way is now refused, which is right. The worktree still lacks the file, the
  next host write reads the new tip, stages everything with `git add -A` and builds its tree from
  the index, and the file leaves the branch without a word. All four host writers stage so
  (`GitTaskRepository`, `GitAttemptPersistence`, `WorktreeSnapshot`, `WorktreeSalvage`), and
  nothing checks that the worktree stands on the tip that was read; only
  `ReplicaPairReconciler` brings a worktree to a moved tip, through `WorktreeResync`. The defect
  is older than this change, and before it the same race overwrote the file at once. Two host
  writers share one worktree, so it needs a writer on bare objects for the same task in the
  same clone, such as a run of the task in a box between two host runs; whether a claim excludes
  that was not verified. A fix needs the commit a worktree stands on as a known value, with its
  own kill windows, or a write path with no worktree in it, and neither is a change of a read.
  Pickup: the change `drive-task-run-over-medium`, which gives the host and the box one port of
  the execution medium, or the first report of work missing from a task branch after a run in
  another medium, whichever comes first.
- NG12: a task whose branch is gone from origin while the clone still holds its tracking ref or its
  register. Today such a take releases its claim outside the abort accounting and opens the
  outage condition while origin answers, and a clone with no such leftovers routes the task
  fresh. Routing fresh in both was measured at task 1.19 and stopped: the register left in the
  clone makes the creation of the new branch fail, with the register alone as well, on the
  untouched code. The state follows from the documented restart of a task
  (`docs/releases/v0.2.0.md`, "To restart a task whose branch is refused") on every other
  instance's clone. The owner decided on 2026-12-24 that a task is not started a second time and
  that the factory repairs no state in which a branch is missing: it refuses and reports what it
  saw, the likely cause and what a person can do. The steps of that restart are named in every
  refusal of a pinned base since task 1.31, and that advice is replaced by the same change.
  Pickup: the change `refuse-task-with-gone-branch`, proposed right after this one together
  with `answer-git-questions-once`.
- NG11: a clone whose configuration could not be read. `OriginRemote.isConfigured` answers "no
  origin" for every non-zero exit of `git remote get-url origin`, while git exits 2 for a remote
  that is not there and 128 for a configuration it cannot read (measured on git 2.56.1). It has
  14 callers in 13 classes, and for one of them, the classification of a fetch that did not
  deliver, "no origin" means that the task has no branch. Found at task 1.22. It is a question
  about the clone's configuration and not a read of a ref, and the refs of the same clone are
  read before it, so a damaged clone is refused earlier; what is left is a read that was cut
  off. Pickup: the change that next touches `OriginRemote`, or the first report of a task routed
  fresh on a clone that has an origin.
- NG14: a cut-off read of the pair in the container's round write. `HarvestAdmission.admit`
  turns a read of the pair that was cut off into `AdmittedRange.Unverified` with a text, and
  `SnapshotJudgement` and `InBoxPendingCommit` make `GitPersistFailedException` of it without a
  cause. The host end, `GitAttemptPersistence`, lets the bare exception out, so the two ends
  differ in the type and the text of the failure. Found at task 7.5a. The outcome for the task
  is the same on both media, and the poll in the middle of a round judges again at the next
  poll. `Unverified` has to carry the cause as a value, and that is the answer form the change
  `answer-git-questions-once` designs. Pickup: task 3.4 of `answer-git-questions-once`, which
  moves `HarvestAdmission` to its owner.

## Users & Scenarios

- U1: an operator runs `gnomish admit` for a parked task while a `serve` instance picks the same
  task up. Today the pickup may quarantine the task. After this change the pickup either parks the
  foreign range it read or resumes over the admission.
- U2: two `serve` slots of one clone touch one task at the same moment, one closing a round and one
  reading its state. The reader sees the pair before the close or after it, never a mix.
- U3: a factory instance pushes a task while another writer in the same clone lands a closing
  commit. Origin receives one of the two pairs whole.
- U4: a host instance lost its claim and still runs, and another instance of the same clone took
  the task and wrote to its branch. The first instance's next write fails with a named step. Today
  it lands on top of the other instance's commit with content computed from the older state.
- U5: an IDE's periodic `git fetch` runs in the factory clone right after a pickup located a
  parked task's branch at origin. The pickup classifies the pair its own fetch saw. Today it may
  read the moved tracking branch beside the unmoved register and take the task for one with
  foreign commits.

## Requirements

### Functional

- FR1: a reading of a task's branch and its register returns two values that the ref store held at
  one moment, whatever ref transactions run beside it.
- FR2: that reading tells "the ref does not exist" from "git could not answer". Only the first is
  absence.
- FR3: what a touchpoint fetch answers about origin's pair is what that fetch itself reported it
  wrote or found unchanged. A fetch that did not exit zero answers that origin was not observed.
- FR4: every push of a task sends the commit ids of one reading of the pair. A clone that holds no
  register for the task pushes nothing.
- FR5: the adoption of a branch from origin creates the local head only while the clone's register
  equals the register the observation carried. Otherwise it locates the branch again.
- FR6: `gnomish admit` reports the commit that its own ref transaction created.
- FR7: the production files that may resolve the local task head or the register name to a commit
  are listed in one architecture spec with a reason each, and a file outside the list fails the
  build.
- FR8: a write through the task worktree reads the pair before it reads anything at the register,
  reads the register's files at the commit that reading named, and lands its commit under that
  same reading. When the pair moved since, nothing lands and the write fails.

- FR9: when a touchpoint located a task branch only at origin and its fetch observed origin's
  pair, every classification and every decision over that location uses the observed tip and
  register, and no tracking ref of the clone is read for it again.

- FR10: a command the factory gives an operator to push or to check a task by hand names the task
  branch and its register together, and the push is one atomic push.

- FR12: a read of one ref answers that the ref is present, that it is absent, or that it could
  not be read. It answers "absent" only when git reported the ref as missing, and no caller can
  turn "could not be read" into "absent".
- FR13: the task list of `gnomish status` gives one row to a branch whose pair git refused to
  read. The row names the branch and git's reason, and every other branch keeps its own row. A
  read that was cut off before git exited still fails the command, as a cut-off enumeration does.
- FR14: a ref of the clone that could not be read is never reported as an outage of origin. It
  does not open the daemon's outage condition and does not release a claim outside the abort
  accounting.
- FR15: a fetch of a task's branch that failed while origin answers is never reported as an
  outage of origin. It is retried within the bounded budget, and a failure that outlives the
  budget ends a claimed take as a crashed run that carries git's words. An inspection still shows
  the earlier copy the clone holds, and says that it was not refreshed and why.
- FR11: the failure of a claimed take is classified by its cause in every branch shape. A failure
  that has an outcome of its own keeps it when it is met while a branch is being repaired, and
  only a failure with none counts as a failed repair.

### Non-Functional: Performance

- NFR-P1: a reading of the pair runs one git process to learn the two ids when the register
  exists, where it ran two. When the listing prints no register, a second process asks git whether
  the register exists. A reading of the register alone runs two processes, one for the ref's id
  and one for the commit it names. An answer "absent" costs one more process, which confirms that
  the ref store was read at all.

### Non-Functional: Reliability

- NFR-R1: no sound task is quarantined, parked or refused because a closing commit landed while its
  pair was read.
- NFR-R2: no durable step is added. Every write stays one ref transaction or one atomic push, and
  each kill window keeps its recovery owner.
- NFR-R3: the reading has no retry and no "could not read consistently" outcome, so a busy clone
  cannot starve a reader.

### Non-Functional: Observability

- NFR-O1: no log line is added or removed, with one exception: an adoption that locates the branch
  again says so once at DEBUG.

### Non-Functional: Security

- NFR-S1: every id taken from git's output is checked to be one full object id before it is used
  in a ref transaction or a push.

### Non-Functional: Cost

Considered: this change makes no model call and has no cost requirement.

## Operator Experience Criteria

- UX1: the line `gnomish admit` prints names the admission commit even when another instance wrote
  above it in the same second. The line says that the commit was written to the branch and
  the register together, where it said that the two refs name it, which a later write makes false.
- UX2: the operator sees no new option, file or message. A task that was quarantined by this fault
  is simply no longer quarantined. One existing failure message changes a word: when a host round
  commit, a snapshot or a salvage cannot read the pair, the failed step it names is `git
  show-ref`, where it was `git rev-parse`. A host lifecycle write names its step "locating task
  branch" and carries git's own words, the command included, in what the operator is shown. A manual run in place over a directory whose `.git` exists and cannot be read
  is refused with git's words, where it ran on without a pinned commit. The reason of a failed touchpoint fetch over HTTP gains one line of git's own
  output, `POST git-upload-pack (N bytes)`, before git's error.

- UX3: the extra line of a park report whose delivery failed or could not be verified gives one
  command that names both refs. The line stays within the report's size budget.

## Success Metrics

- M1: the race feature of `InMemoryTakeAdmissionSpec`, run 40 times under CPU load, passes 40 of 40
  on macOS and on Linux. Before this change it failed 14 of 40 on macOS.
  Measured at task 8.1: 40 of 40 on each, and every take continued over the admission, so these
  runs did not meet the torn pair. The proof that a torn pair is not read is the feature of
  `FactoryRegisterReadSpec` that moves both refs after the first call of git (M3); the 40 runs
  are the canary beside it.
- M2: the architecture spec of FR7 lists every resolver, and a new one outside the list fails
  `:bootstrap:test`.
- M3: each of FR1, FR3, FR4, FR5, FR6, FR8, FR9 and FR11 has a spec that moves the refs at the exact step where the
  old code read them apart, and that spec fails on the old code every time.
- M4: the root `./gradlew check` is green.

## Open Questions

None.
