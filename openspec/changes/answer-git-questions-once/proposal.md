# Proposal: answer-git-questions-once

## Why

The factory asks git questions: is this commit an ancestor of that one, does the clone hold this
commit, does this commit carry this file, is the working tree clean, does the clone have an
`origin`. Git answers with an exit code. Every caller turns that exit code into "yes" or "no" by
itself, and nearly every caller reads each non-zero exit as "no". A failure of git is then taken
for a legitimate "no". Such a failure is exit 128 for a damaged object or a configuration that
cannot be read, or a process that was cut off by a shutdown.

A review of the code on 2026-12-23 read about fifty such places. The wrong "no" leads to an
action in several of them:

- The register of a task is deleted when the ancestry question fails during a reconciliation of a
  diverged branch (`OriginRegisterArms.adopting`, through `FactoryRegister.isAncestor`).
- A task was started again from its first stage when the read of `state.json` failed in
  container mode. Task 7.4a of `fix-torn-pair-read` closed that read (`readRecordedTask`, one
  value `RecordedTask` for both documents, on both media). A damaged `task.json` is still read
  as a missing file on both media, and a take then handles the task as delivered.
- An `Aborted` commit is written without `state.json` when the question "does the registered
  commit carry it" fails (`TaskLifecycleCommitWriter.registeredState`, through
  `GitObjects.exists`).
- A park counts as delivered, and a first push is skipped without a word, when the question about
  `origin` fails (`ParkDeliveryFence`, `FirstPush`, through `OriginRemote.isConfigured`).
- A refused write is reported as "a second writer holds this branch" whatever git said, a held
  lock or a disk error included (`ReplicaPairReconciler`, `CommitBuilder.advanceRef`).

None of these consequences was reproduced. Each is derived by reading the code, so the work on
each starts with a measurement on a real repository.

`fix-torn-pair-read` closed the class for the read of one ref (its design decision D11) and
deferred the rest as its non-goals NG9, NG10 and NG11, and the remainder of its NG2. Each of them
names a pickup condition that the next change to these files meets. This change is that change.

## What Changes

- One answer type for a question to git. It has three values: yes, no, and "git did not answer".
  It is built in one place, from the exit codes git documents for each command.
- "Git did not answer" cannot be turned into "no". A consumer either handles it as a case of its
  own or receives it as a thrown refusal, as it does today for a ref that could not be read.
- Each repeated question has one owner, and every copy is removed: ancestry of two commits,
  presence of a commit in the clone, presence of a path in the tree of a commit, the text of a
  commit, the cleanliness of the working tree, and the `origin` of the clone.
- A refused write is no longer read as a lost race by default. After a refusal the refs are read
  again and compared with the expected values. Only a ref that moved is a lost race. A refusal
  with no ref moved is repeated within the passes that exist today, and then reported with
  git's own reason. This is the requirement "A refused write is repeated within the existing
  passes". `model-branch-register-pair` (sequenced after this change) modifies this
  requirement: "refused, nothing moved" is then repeated by every writer of the pair within
  one bound (its design D4).
- Value types for git names inside the git modules: a full ref name, a short branch name and a
  commit range join the existing commit id. The owners of the questions take them.
- A revision as an operator wrote it (the text after `--base`, a pin without a kind) is a value
  of its own, with one owner that asks git to resolve it. It keeps every form it accepts today.
- The in-box salvage script tells a failed git command from an answer for its two questions.
- A build gate lists every production file of the git modules that may read a git exit code, and
  every file that may spell the command of an owned question.

No operator-facing format, file, option or exit code changes. Nothing is breaking.

## Capabilities

### New Capabilities

- `git/git-answers`: how the factory reads git's answer to a question, and which answers it may
  act on.

### Modified Capabilities

None. The requirements of `git/git-task-persistence` that `fix-torn-pair-read` adds or modifies
are not modified here. This change is sequenced after `fix-torn-pair-read` and builds on its
code.

## Impact

- `gitobjects`: the answer type, the table of documented exit codes, the name types, the value
  of an operator's revision with its owner, the owners
  of the questions about commits and trees, and `GitObjects`, `CommitBuilder`, `RefRead`,
  `MissingObjectException`, `StaleTipException`.
- `adapters/git`: `GitCommandResult`, `GitReadGate`, `OriginRemote`, `RefTransaction`,
  `RefLookup`, and the callers of the questions (about 45 files, named in the design's
  single-owner table).
- `adapters`: `LawSources`, `GitObjectsLawSource`, `PinnedBlob`, `FilesExistCheckRunner`.
- `application`: `TakeContainerResumeBootstrap`. `bootstrap`: `ContainerTipReader`,
  `ContainerRunSupportFactory`, `SandboxLifecyclePassFactory`, `TrackedImageReadiness`.
- `bootstrap` tests: one new architecture spec.
- `docs/glossary.md`, `docs/sync-pair-registry.md`.
- No new module, no new dependency between modules, no new library. The git floor (2.56) does
  not change.

## Goals

- G1: no action of the factory follows from a failure of git that was read as "no".
- G2: each question to git is asked and read in one place.
- G3: the class cannot return unnoticed: a new reader of a git exit code outside the owners fails
  the build.
- G4: the git modules gain no dependency on the core, and the types of git names live inside
  them.

## Non-Goals

- NG1: the pair of a task branch and its register as one model, and the split of the
  `adapters/git` package into layers. This covers one vocabulary for how two commits relate
  (`TipRelation` in `domain` and `DivergenceOutcome` in `application`), one verdict type for a
  judged range (`RangeVerdict`, `JudgedRange`, `AdmittedRange`), one retry loop for a write that
  lost a race (four loops exist today), the third parser of a `git show-ref` line (`ShownPair`),
  one value for the names of a task, and one value for the clone's git directory. This change
  gives the four loops and the three writers that do not retry one reading of the refusal, and
  leaves the loops where they are. Pickup: the sibling change `model-branch-register-pair`. The
  condition is the change that adds a fifth retry loop, a third relation vocabulary or a fourth
  verdict type, or that moves a class of `adapters/git` into another package.
- NG2: the conversion of the remaining `String` parameters that carry a commit id or a ref name.
  This change converts the signatures of the owners it creates or rewrites. Pickup: the change
  that next changes the signature of a class that still takes such a `String`, or the first
  defect in which a ref name was handed over where a commit id was expected.
- NG3: one commit id type for `gittransfer`, `adapters/agent` and `adapters/scm`. `GitPush`,
  `StatusEntries` and `AttemptSha` keep their own check of the shape, because their modules
  cannot reach `gitobjects` and this change adds no edge (G4). The sibling
  `model-branch-register-pair` decided on 2026-12-24 that no module of names is created below
  `gittransfer`, because stable scenarios promise that `gittransfer` gets no dependency in any
  later change, so the copies stay a declared pair. Pickup: the change that changes the accepted
  hash lengths.
- NG4: one implementation of the read of one ref for both process seams. `RefLookup` and
  `RefRead` stay a declared pair. They read their exit codes through the new table, and their
  flow stays in two places. `BranchTipUnavailableException` stays in `application` as a word of
  the port (sibling `model-branch-register-pair`, 2026-12-24), so that pickup does not arise.
  Pickup: the next change of the rule that pair keeps.
- NG5: the answers of docker, of the tracker and of launched programs. Pickup: the sibling
  changes `own-sandbox-box`, `answer-tracker-calls-once` and `unify-run-ending`, none of which
  exists yet. The condition, whichever change meets it first: the change that adds a reader of
  a docker exit code, of a tracker response status or of a launched program's exit code as
  "no", or the first defect in which such a failure was acted on as an answer.
- NG6: a `git branch`, `git add` or commit that failed through no mistake of the operator and is
  reported as a usage error with exit code 2. This is the second half of NG9 of
  `fix-torn-pair-read`. It is a question of how a run ends, not of how git's answer is read.
  Pickup, restated: the change that adds an outcome to `ClaimedRunFailureDispatch` or one table
  of exit codes (`unify-run-ending`).
- NG7: an outcome of its own for a clone that git cannot read. This is NG8 of
  `fix-torn-pair-read`. This change widens the cases that end a claimed run in the crash arm with
  git's words, and it does not split that arm by cause. Pickup, restated: the change that splits
  `BranchTipUnavailableException` by cause, or the first task parked by the fuse on such a clone.
- NG8: a task whose branch is gone from origin (task 1.19 of `fix-torn-pair-read`, on hold).
  Pickup: the change `refuse-task-with-gone-branch`, which follows this one and makes the
  factory refuse such a task with a report.
- NG9: `WorkingCopyCheck.stateBlobAt` in `adapters/agent`, which asks "does this commit carry
  `state.json`" inside the box. It answers "no lag recognised" for every failure, and its caller
  then refuses the difference, so a failure is not acted on. The module has no edge to
  `gitobjects`. Pickup: the change that gives `adapters/agent` such an edge, or the first report
  of a program result refused on a sound working copy.
- NG10: commands whose non-zero exit is a failure and not an answer (`fetch`, `push`, `commit`,
  `add`, `worktree add`). They keep `GitCommandResult.succeeded()`. This is how the non-goal NG1
  of `harden-logging-observability` ("a general check of every git exit code") is judged against
  this change: the questions are taken up, the commands are not, and the gate lists each of them.
- NG11: typed names of the factory (task id, stage name, executor name). NG4 of
  `type-untrusted-text` kept validated structural values as `String`. This change takes that up
  for the names of git only. Pickup: the sibling change `model-task-coordination`, or the change
  that adds a second validation of a task id.

Deferrals of earlier proposals that this change takes up: NG9 (the true cause of a refused
write, and the base commit read of `TaskBranchCreator`), NG10 (an ancestry question that git
refused), NG11 (a clone whose configuration could not be read) and NG14 (a cut-off read of the
pair in the container's round write) of `fix-torn-pair-read`, and the remainder of its NG2 (a path inside a commit read by `GitShowTip.readAtRegister` and
`VerifiedTip.read`, and the resolvers of an operator's revision).

## Users & Scenarios

- U1: an operator's clone has one damaged object after a disk fault. A `serve` instance
  reconciles a task branch that diverged from origin. Today the ancestry question fails, the
  failure reads as "not an ancestor", and the register can be deleted. After this change the take
  ends as a crashed run that carries git's words, and no ref is moved.
- U2: a container-mode resume reads `state.json` from the registered commit while the object
  store cannot be read. Today the task starts from its first stage. After this change the resume
  fails with git's words and the task keeps its progress.
- U3: a shutdown cuts off `git remote get-url origin` during a park. Today the park counts as
  delivered. After this change the delivery is reported as not verified.
- U4: a `git update-ref` fails because a lock file was left behind. Today the operator reads "a
  second writer holds this branch" after three passes. After this change the write is repeated
  within the same three passes, since a lock that another writer holds for a moment reads the
  same way, and the report then carries git's own reason and names no second writer.
- U5: a developer adds a new git question to `adapters/git` and compares the exit code with zero.
  The build fails and names the file and the gate's list.

## Requirements

### Functional

- FR1: a question to git is answered "yes", "no" or "git did not answer". "No" is answered only
  for the exit code that git documents as "no" for that command. Every other exit, and a command
  that did not run to its own exit, is "git did not answer".
- FR2: no consumer can obtain "no" from "git did not answer". A consumer that has no case of its
  own for it receives a thrown refusal that carries the command and git's words.
- FR3: the question "is commit A an ancestor of commit B" has one owner. A branch is not judged
  as diverged, a register is not deleted, a local line is not discarded and a push is not skipped
  because that question was not answered.
- FR4: the question "does the clone hold this commit" answers that the commit is held, that it
  is not established, or that git did not answer. "Held" is answered only when git read the
  commit. "Not established" is answered only for the exit code with which git reports that it
  found no such commit. It is not called "missing", because git gives the same code for a commit
  in a pack it could not read, and no command tells the two apart (measured). A consumer acts on
  "not established" only by declining: no branch is created, no push is made, and nothing is
  recorded as absent. An object git reports as unreadable is "git did not answer".
- FR5: the question "does this commit carry this path" answers that the path is there, that it
  is not there, or that git did not answer. "Not there" is answered only when git listed the tree
  and printed no entry for the path. A read of a file's content reports the file as missing only
  on that answer.
- FR6: the subject, the message and the parents of a commit that the clone holds are read or the
  read fails. A read that failed is never an empty text, a missing parent or "not the cleanup
  commit".
- FR7: the working tree is clean only when `git status` exited zero and printed nothing. A
  status that failed is never "nothing to salvage".
- FR8: the question about `origin` answers the URL, "no origin is configured", or that git did
  not answer. "No origin" is answered only for the exit code git documents for a remote that is
  not there. No push is skipped, no park counts as delivered, no task is routed as one without a
  branch and no project identity is derived on an unanswered question.
- FR9: a ref transaction has three answers: written, lost race, and refused with nothing moved.
  After a transaction that git refused, the refs it named are read again. The refusal is a lost
  race only when one of them differs from the value the transaction expected. Otherwise it is
  refused with nothing moved, and it carries git's words. A writer that retries today repeats
  either refusal within the passes it has today. When the passes are spent, it names a second
  writer only if the last pass lost a race, and otherwise it fails with git's words.
- FR10: a commit id, a full ref name, a short branch name and a commit range each have one value
  type inside the git modules. Each is checked once, where it is built, and the owners of the
  questions take these types.
- FR11: the production files of `adapters/git` and `gitobjects` that read the exit code of a git
  invocation are listed in one architecture spec with a reason each, and so are the files that
  spell the command of an owned question. A file outside a list fails the build.
- FR12: the in-box salvage script tells a git command that failed from one that answered, for
  the question "does `HEAD` carry the state directory" and the question "is anything left to
  commit".
- FR13: the check of the clone's ref format and the check that a worktree is registered name a
  failed git command as a failure. Neither reports it as "another ref format" or as "not
  registered".
- FR14: a revision as an operator wrote it is a value of its own inside the git modules, apart
  from a ref name and a commit id. One owner asks git to resolve it and answers the commit,
  "does not resolve", or that git did not answer. Every form accepted today stays accepted: a
  short name, a full ref name such as `refs/heads/main`, a full commit id, and an abbreviated
  commit id in either letter case.

### Non-Functional: Performance

- NFR-P1: an answered question costs the same number of git processes as today, with two
  exceptions. A read of a file's content that failed runs one more process, which asks whether
  the commit carries the path. A refused write runs one read of the refs it named.

### Non-Functional: Reliability

- NFR-R1: no retry loop, no pass, no lock and no durable step is added. Every write stays one
  ref transaction. A refused write is repeated only where a write is repeated today, and no
  more often.
- NFR-R2: a run that meets an unanswered question inside a claim ends as a crashed run, as it
  does today for a ref that could not be read. A best-effort step, whose contract is that it
  never fails the operation it follows, skips its work and says why with git's words. Neither
  moves a ref.
- NFR-R3: a missing commit, a missing path and a clone without `origin` keep the outcome they
  have today.

### Non-Functional: Observability

- NFR-O1: a refusal carries the git command and git's own words. The DEBUG lines that say
  "reading as absent" for a failed read are removed with the reading. No operator event code is
  added or removed.

### Non-Functional: Security

- NFR-S1: a ref name is accepted only when it starts with `refs/`, a commit id only as one full
  object id, and a range only as two commit ids, so none of them can be read by git as an option
  or as a name in another namespace. An operator's revision is handed to git only after
  `--end-of-options`, as today, and is never taken for a ref name or a commit id without git's
  answer.
- NFR-S2: no reading taken inside a box is trusted more than today. What leaves the box is still
  judged by the harvest admission on the host.

### Non-Functional: Cost

Considered: this change makes no model call and has no cost requirement.

## Operator Experience Criteria

- UX1: an operator whose clone git cannot read sees a failed run with git's command and words.
  The operator does not see a task quarantined as diverged, a task that started over, or a park
  that counts as delivered.
- UX2: the message "a second writer holds this branch" appears only when the last pass lost a
  race. A write that git refused while no ref moved is reported with git's reason.
- UX3: the operator sees no new option, file, command or exit code, and every `--base` value
  that is accepted today is accepted after the change.

## Success Metrics

- M1: `merge-base --is-ancestor` is spelled in one production file. It is spelled in nine files
  of `adapters/git` today.
- M2: every consequence named under "Why" has a spec on a real git repository or on the scripted
  git stand-in that shows it before the fix and passes after it. A consequence the measurement
  refutes is recorded as refuted, with the measurement, and its fix is dropped.
- M3: the architecture spec of FR11 lists every reader of a git exit code in `adapters/git` and
  `gitobjects`, and a seeded new reader fails `:bootstrap:test`. The list holds fewer than half
  of the 51 files of `adapters/git` that read `exitCode()` today.
- M4: the shape of a full object id is checked in one place across `adapters/git` and
  `gitobjects`. It is checked in three today (`ObjectId`, `VerifiedTip`, `RegisteredCommit`).
  The pattern of `CommitBaseFetch` is not one of them: it asks whether an operator's text could
  be a commit, abbreviated or not, and it stays.
- M5: the table of exit codes is confirmed by a spec that runs each command against real git on
  macOS and on Linux, for the answer "yes", the answer "no" and one failure.
- M6: the root `./gradlew check` is green.

## Open Questions

- Decided by the owner on 2026-12-24: on a clone git cannot read, more runs end as a crashed run
  that counts an attempt. This is accepted, as the continuation of `fix-torn-pair-read`.

- Q1 (answered on 2026-12-23, macOS, git 2.56.1): `git rev-parse --verify --quiet
  <revision>^{commit}` exits 1 for a revision that does not resolve, and it exits 1 as well for
  a commit in a pack it could not read. It exits 128 for a loose object it could not read. So
  exit 1 is "does not resolve" or "not established", and exit 128 and a cut-off read are a
  refusal (FR4, FR14). The first task group repeats the measurement on Linux.
