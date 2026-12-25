# Design: answer-git-questions-once

## Context

See `proposal.md`, "Why", for the fault. This change is sequenced after `fix-torn-pair-read` and
builds on its code and on its design decision D11 (one ref is read by one owner, which answers
present, absent or unavailable).

Paths below use `G` for `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git` and
`O` for `gitobjects/src/main/java/com/github/oinsio/gnomish/gitobjects`.

The factory runs git through two process seams, and neither gives a caller an answer:

| Seam | What a caller gets today |
|---|---|
| `G/GitRunner.java`, result `G/GitCommandResult.java` | `exitCode()`, `termination()` and `succeeded()`. 51 files of `adapters/git` read `exitCode()`, in 94 places. `G/GitReadGate.java` refuses a command that was cut off and lets exit 128 through as an answer. |
| `O/GitExec.java`, result `GitExec.Result` | `exitCode()` only. A cut-off command is thrown before a result exists, so every result ran to its own exit. `O/GitObjects.java` reads every non-zero exit as "missing". |

A third way to run git exists for a box: `G/WorkingCopyGit.java` and `G/InBoxGitCommand.java`
run git inside the task's environment and hand back a `GitCommandResult`.

What the code already does right, and what this design keeps: `RemoteBranchTip.ancestryVerdict`
maps exit 0, exit 1 and everything else to three values, `GnomeRangeInspection.inspect` and
`HarvestAdmission` do the same for their second question, and `RefLookup` with `RefRead` answer
"absent" only on git's documented exit code. The design generalises that reading and gives it
one home.

The owner's constraint on the git code applies: `gittransfer`, `gitobjects` and the generic part
of `adapters/git` are to become a library. Types of git concepts live inside these modules, and
no edge from them to the core is added.

Facts measured during `fix-torn-pair-read` on git 2.56.1 that this design relies on:

- `git cat-file -e <id>` exits 1 for a missing object and 0 even for a loose object that holds
  garbage. `git cat-file -e <id>^{commit}` and `git cat-file -t <id>` exit 128 for both.
- No command tells a commit the clone does not hold from a commit it holds in a pack it cannot
  read. The table "What git says about one commit id" below holds the measurement.
- `git rev-parse --verify --quiet --end-of-options <rev>^{commit}` exits 0 and prints the full id
  for a full id, an abbreviation in either letter case, a short name and a full ref name
  (`refs/heads/master`). It exits 1 for an id the clone does not hold, an abbreviation or a name
  that does not resolve, `<root>^`, and an id that names a tree.
- `git rev-parse --verify --quiet --symbolic-full-name --end-of-options <rev>` exits 0 and prints
  the full ref name for a name a ref answers to. It exits 0 and prints nothing for an object id,
  full or abbreviated. It exits 1 for a text that resolves to nothing.
- `git update-ref --stdin` on a reftable clone whose `tables.list.lock` is held exits 128 with
  "cannot lock references" after about 0.2 s. That is git's own wait (`reftable.lockTimeout`,
  100 ms by default, and the factory does not set it). With `reftable.lockTimeout=1000` it exits
  128 after about 1.2 s, and it exits 0 when the lock is released inside the wait. After the
  refusal `show-ref --verify` answers 0 for a ref that existed, and `show-ref --exists` answers 2
  for the ref the transaction was to create. So no ref moved. A wrong expected value and a ref
  that already exists also exit 128, with other words.
- `git ls-tree <commit> -- <path>` prints one line for a path the tree holds, prints nothing and
  exits 0 for a path it does not hold, and exits 128 when the commit or its tree cannot be read.
  `git cat-file -e <commit>:<path>` exits 128 for a missing path and for a missing commit alike.
- `git remote get-url origin` exits 2 for a remote that is not there and 128 for a configuration
  that cannot be read.
- `git show-ref --exists` exits 2 for every ref when the reftable store has no `tables.list`,
  and `git symbolic-ref --quiet HEAD` exits 1 on such a store (design D11 of
  `fix-torn-pair-read`). An exit code that git documents as "no" can therefore still come from a
  store git took for an empty one.

What git says about one commit id, measured on 2026-12-23 on git 2.56.1, macOS. The clone holds
the commit in every row but the second and the last. `--batch-check` got the id on standard
input, with and without `--buffer`, and printed the same line both ways.

| Object store | `cat-file -e <id>` | `rev-parse --verify --quiet --end-of-options <id>^{commit}` | `cat-file --batch-check` |
|---|---|---|---|
| Sound, the commit is held (loose or packed) | exit 0 | exit 0 | `<id> commit 116`, exit 0 |
| Sound, the id is not held | exit 1 | exit 1 | `<id> missing`, exit 0 |
| The pack index is truncated | exit 1 | exit 1 | `<id> missing`, exit 0 |
| `objects/pack` cannot be opened (mode 000) | exit 1 | exit 1 | `<id> missing`, exit 0 |
| `objects/xx` of the loose object cannot be opened | exit 1 | exit 128 | `<id> missing`, exit 0 |
| The loose object holds garbage | exit 0 | exit 128 | `<id> missing`, exit 0 |
| No `objects` directory | exit 128 | exit 128 | no line, exit 128 |
| Sound, the id names a tree | exit 0 | exit 1 | `<id> tree 0`, exit 0 |

So the documented `missing` line of `--batch-check` is printed for every damaged store too, and
it separates less than `rev-parse` does. In the two pack rows git writes an `error:` line to
stderr and still answers as for an id that is not held. `git fsck --connectivity-only` does
separate them (exit 0 on the sound store, 2 or 128 on each of the four damaged ones), at the
price of a walk over every reachable object.

Each of these was measured on macOS. Task group 1 measures all of them again on macOS and on
Linux before any decision is implemented (`design-decisions.md`, "A platform fact is measured on
every platform CI runs").

## Goals / Non-Goals

**Goals:** one reading of git's exit codes, one owner for each repeated question, and a typed
answer that a consumer cannot shorten to a boolean without naming what happens when git did not
answer.

**Non-Goals:** a model of the pair, a merge of the relation and verdict vocabularies, one retry
loop, and the move of result types out of the core. They are NG1 to NG4 of the proposal. This
design also does not bound the wait of `GitExec` (NG15 of `fix-terminal-receipt-convergence`
stands: a local plumbing command that never returns is a broken machine).

## Decisions

**D1. One answer type, built from one table of exit codes.**

*Context:* driven by FR1 and FR11.

A new sealed type `O/GitAnswer.java` has three members: `Yes<T>(T value)`, `No<T>()` and
`Unanswered<T>(String command, Termination ending, int exitCode, String words)`. `Termination` is
the type of `subprocess` (`EXITED`, `TIMED_OUT`, `INTERRUPTED`), a module `gitobjects` already
depends on. The ending says whether git ran to its own exit, was cut off by a deadline or was
interrupted, because three readers of a refusal act on that difference (D2).
A question that only confirms a fact carries the
fixed value `GitAnswer.Fact.HOLDS` in `Yes`. A question that reads a value (a URL, a tree entry,
a commit message) carries that value.

A new enum `O/GitQuestion.java` is the table. Each constant names one git command the factory
asks as a question, the exit code that means "yes" and, when git has one, the exit code that
means "no":

| Constant | Command | Yes | No |
|---|---|---|---|
| `IS_ANCESTOR` | `merge-base --is-ancestor <a> <b>` | 0 | 1 |
| `REF_EXISTS` | `show-ref --exists <ref>` | 0 | 2 |
| `RESOLVES_COMMIT` | `rev-parse --verify --quiet --end-of-options <rev>^{commit}` | 0 | 1 |
| `NAMES_REF` | `rev-parse --verify --quiet --symbolic-full-name --end-of-options <rev>` | 0 with a line | 0 with no line, and 1 |
| `HEAD_NAMES_BRANCH` | `symbolic-ref --quiet HEAD` | 0 | 1 |
| `REMOTE_URL` | `remote get-url <name>` | 0 | 2 |
| `TREES_EQUAL` | `diff-tree --quiet <a> <b> -- <paths>` | 0 | 1 |
| `PRINTS` | a command whose answer is its output (`ls-tree`, `status --porcelain`, `log -1`, `rev-parse --show-ref-format`, `worktree list`) | 0 | none |

`GitQuestion.answer(Termination ending, int exitCode, String words)` is the only code that
compares an exit code of a question with a number. An exit code outside the row, and a command
that did not run to its own exit, give `Unanswered` with that ending and that exit code. The
codes come from git's documentation. Where the documentation is silent (`rev-parse --verify
--quiet`, `remote get-url`), the code is the one measured on both platforms at the git floor, and
a spec against real git holds it (M5 of the proposal).

The "no" of `RESOLVES_COMMIT` means "git established no such commit". The table of the Context
shows that it also comes from a pack git could not read, so the owner that reads this row does
not call it "missing" (D5).

Each seam has one method that hands its result to the table:
`GitCommandResult.answer(GitQuestion)` and `GitExec.Result.answer(GitQuestion)`. The first passes
its `termination()`. The second passes `EXITED`, because `GitExec.await` throws
`GitObjectsInterruptedException` before a result exists and passes no deadline. No termination
field is added to `GitExec.Result`: a field that always holds one value would be read by nobody.
`G/GitReadGate.java` stays for the readers this change does not move: the pair read of
`G/ShownPair.java`, `FactoryRegisterRead.completedBefore`, and the range listings of
`G/TaskStateWalk.java` and `G/DecisionCommitWalk.java`. Its rule (a cut-off command is no
answer) is also the first rule of the table. Its other callers, at 17 places in nine files, move
to the owners below. `RefLookup` keeps its three calls beside the table.

*Rationale:* the three values already exist about ten times as local types (`Carriage`,
`HeadPosition`, `RangeVerdict` and others), each built by its own comparison. One table makes a
wrong comparison impossible to write in a new place, and it is the one thing the two seams can
share without sharing a process runner.

*Alternatives rejected:* (0) No mechanism: each caller keeps its comparison and is fixed in
place. About fifty places stay fifty readings of the same codes, and the next question copies
the nearest wrong one, which is how the six copies of the ancestry question came to be. (1) A
method `answeredNo()` on `GitCommandResult` beside `succeeded()`: it cannot know which code
means "no" for the command that ran, since exit 1 is "no" for `merge-base` and a failure for
`show-ref --exists`. (2) Three-valued result types per question, with no shared type: this is
today's state done consistently, and it leaves the exit codes in every owner. This is the
strongest alternative, because each owner would read naturally. It is rejected because the gate
of D10 needs one place that may compare an exit code, and because the two seams would each hold
a copy of every row.

**D2. "Git did not answer" is a value inside the library and a thrown refusal for a consumer
that has no case for it.**

*Context:* driven by FR2 and NFR-R2. The task is to stay consistent with `RefLookup` (absent is
empty, unknown is `BranchTipUnavailableException`).

`GitAnswer` has no accessor that returns a boolean or an `Optional` on its own. A consumer has
two ways to use it:

- an exhaustive `switch` over the three members, for a consumer that has a case of its own for
  an unanswered question (`Carriage.UNKNOWN`, `RangeVerdict.CannotVerify`, `HeadPosition.Unread`,
  `AdmittedRange.Unverified`, `ParkDeliveryVerdict.Undelivered`, `Delivery.Undelivered`, and the
  skipped push of a best-effort step);
- `holdsOr(Function<Unanswered, RuntimeException>)` and `valueOr(...)`, which return `boolean`
  and `Optional<T>` and throw what the function builds for `Unanswered`.

The function is the seam's one refusal. In `adapters/git` it is a new `G/GitRefusal.java`, which
builds `BranchTipUnavailableException`, the exception `RefLookup` throws today. That exception
has two constructors, and `GitRefusal` picks one by the ending of the `Unanswered`. For
`TIMED_OUT` and `INTERRUPTED` it is the constructor that takes the termination, which fills
`cutOff()`. For `EXITED` it is the constructor that takes the exit code and git's words. This is
the choice `G/GitReadGate.java` makes today. Three readers depend on it.
`G/TaskBranchLister.java:137` throws a refusal that was cut off and lists every other one as a
row "not read". `G/PairAnswer.java:30` records the ending.
`application/…/app/TrustedTierStartup.java:150` reads it at startup. `PairRelation` reaches them
through `GitReadGate` today and through `CommitGraph` after this change, so an interrupted
`merge-base` still stops a listing. In `gitobjects` the refusal is `GitObjectsException`, the
exception `RefRead` throws today. So a consumer of an owner sees exactly what a consumer of
`RefLookup` sees: a value for "yes" and "no", and a thrown refusal otherwise.

Throwing is the default for a consumer with no case of its own. It is not the rule. The rule is
that "git did not answer" is never read as "no". A consumer whose contract is "never throws"
(the best-effort pushes of D8) has a case of its own: it skips its work and writes git's words
into the line the operator reads.

What a thrown refusal leads to is unchanged from design D11 of `fix-torn-pair-read`: inside a
claim it reaches `ClaimedRunFailureDispatch.onFailure` as a crashed run with a backoff and a
count towards the fuse. A command outside a claim fails with git's words. No consumer turns the
refusal into an answer about origin.

*Rationale:* the library cannot name an exception of the core (G4), and five consumers already
have a third case that must not become a throw and a catch. The value serves them. Everyone else
gets the refusal without writing a case, and cannot forget it, because the only way to a boolean
takes the refusal as an argument.

*Alternatives rejected:* (0) No third value at all, the owner throws and nothing else: the five
consumers with their own case would each wrap the call in a `try`, and `HostBranchProbe` already
shows that shape for one ref. It is workable and is the strongest alternative. It is rejected
because the library would then have to choose the exception type, and the choice is the core's
`BranchTipUnavailableException` (a new edge) or a new library exception that
`ClaimedRunFailureDispatch` and the outage decorators do not know (a behaviour change in the
core that this change does not own). (1) `Optional<Boolean>` or a nullable `Boolean`: the third
value has no name and no words of git, and `orElse(false)` is one call away.

**D3. The questions about commits and trees are written once, over a small port of the process
seam.**

*Context:* driven by FR3 to FR6. This is the sync-surface decision for the question owners.

A question about objects needs only a git directory, so both seams can ask it. A new interface
`O/GitSeam.java` has one method, `GitReply ask(List<String> argv)`, and `O/GitReply.java` is a
record of the `Termination`, `exitCode`, the bytes of stdout and the text of stderr, with
`answer(GitQuestion)`. Three implementations exist: `GitExec` itself, a new `G/RunnerGitSeam.java`
over a `GitRunner` and a directory, and `G/WorkingCopyGit.java` for git inside a box. The owners
of D4 to D7 and of D16 are classes of `gitobjects` that take a `GitSeam`.

*Rationale:* `manual-sync-pairs.md` asks for a shared abstraction as soon as a second
implementation of a rule is needed, in a module both consumers can reach. `gitobjects` is that
module: `adapters/git` already depends on it, and it depends on nothing of the factory.
`RefLookup` and `RefRead` became a declared pair for lack of this port. They are not merged
here (NG4 of the proposal): they throw different exceptions by contract, and their files are
being changed by `fix-torn-pair-read`. They do read their exit codes through `GitQuestion`, so
the part of their pair that is "the exit codes read" stops being kept in step by hand.

Text that comes back through a `GitSeam` in `adapters/git` is git's output. The owners return
parsed values (an `ObjectId`, a tree entry, parent ids). Where a consumer needs the text itself
(a file's content, a commit subject), the consumer in `adapters/git` mints it as
`UntrustedText.subprocess`, as the readers of `GitObjects.readBlob` do today.

*Alternatives rejected:* (0) No port, each seam gets its own owner of each question, declared
as pairs: four new declared pairs, each with a two-step procedure to keep in step. (1) Routing
every object question of `adapters/git` through `GitObjects`: `GitObjects` is opened over a
`.git` directory, and `adapters/git/GitTaskRepository` resolves that directory by
`cloneDir.resolve(".git")`, which is wrong for a worktree. The port lets the host seam keep its
working directory. One value for the clone's git directory is NG1 of the proposal.

**D4. Ancestry has one owner, and it is asked only about commits the clone holds.**

*Context:* driven by FR3. It takes up NG10 of `fix-torn-pair-read`.

A new `O/CommitGraph.java` has `GitAnswer<Fact> isAncestor(ObjectId ancestor, ObjectId
descendant)`. It runs `merge-base --is-ancestor` and reads it through `GitQuestion.IS_ANCESTOR`.
Equal ids are answered "yes" without a process, as `ReplicaRelation` and `PairRelation` do
today.

`ReplicaRelation.of` and the two methods of `OriginRegisterArms` stop taking a
`BiPredicate<String, String>`. They take the `CommitGraph` and ask it through `holdsOr` with
`GitRefusal`. So they need no "unknown" member: an unanswered question leaves them as a thrown
refusal, before any arm is chosen. A lambda can no longer stand in for the question.

One caller asks about a commit the clone may not hold. `OriginReconciliation.reconcile` compares
the local tip with a tip that `ls-remote` printed, and `RemoteBranchTip.isAncestor` documents
that it "answers false for any commit the clone does not know". That case is legitimate, and
`merge-base` exits 128 for it. So that caller first asks the presence of the commit (D5). A
commit that is not established takes today's arm, "origin holds something this clone does not
know", and the catch-up push is declined as before. A commit that is held is then compared.
`RemoteBranchTip.confirm` does the same. It answers `Carriage.UNKNOWN` for a tip that is not
established, as it does today for a tip the clone cannot resolve, and for an unanswered
question.

What each consumer does with an unanswered question:

| Consumer | Today, on a failure | After |
|---|---|---|
| `G/FactoryRegister.java` with `G/OriginRegisterArms.java` | "Not an ancestor": a diverged branch with no register at origin deletes the clone's register. | The refusal is thrown and no transaction runs. |
| `G/ReplicaPairReconciler.java` with `G/ReplicaRelation.java` | `DIVERGED`: `DivergedBranchException`, or the local line is discarded under a tenure. | The refusal is thrown. |
| `G/PairRelation.java` | `TipRelation.Diverged`: the branch is quarantined. | The refusal is thrown, as for a ref that cannot be read. |
| `G/ForeignRangeRetreat.java` | The local line stays. | The refusal is thrown. |
| `G/HostBranchProbe.java`, asked by `G/BestEffortPush.java` | The push is skipped with "previous tip is not an ancestor". | The push is skipped and the line says that git did not answer, with git's words. |
| `G/RemoteBranchTip.java`, asked by `G/OriginReconciliation.java` | The catch-up push is declined. | A held commit that cannot be compared skips the reconciliation with one log line (best effort, design D11 of `fix-torn-pair-read`). |
| `G/SalvageImport.java` | The import goes on and fails later. | `GitSalvageFailedException` with git's words. |
| `G/HarvestAdmission.java` (first question) | Falls through to the second question. | `AdmittedRange.Unverified`, which carries the unanswered question as a value. A read that was cut off leaves the round write as the bare exception, as on the host (NG14 of `fix-torn-pair-read`). |
| `G/GnomeRangeInspection.java` | Already `CannotVerify`. | Unchanged in behaviour, asks the owner. |

*Alternatives rejected:* (0) No owner: add the three-way switch at each of the nine files. (1) A
fifth member "unknown" on `DivergenceOutcome` and `TipRelation`: both types live in the core,
every switch over them (24 uses of `TipRelation` in `adapters/git`) gains an arm that means
"fail", and the two vocabularies are to be merged by `model-branch-register-pair` (NG1). It is
the strongest alternative, because a value is easier to test than a throw. It is rejected
because every one of those arms would do the same thing.

**D5. The presence of a commit has one owner, and it answers "held", "not established" or
"git did not answer".**

*Context:* driven by FR4. It takes up the base commit read of NG9 of `fix-torn-pair-read`.

The question is asked about a commit the factory names by its full id: a base commit, a tip that
`ls-remote` printed, a law commit. The measurement in the Context decides the design. No command
tells "the clone does not hold this id" from "the clone holds it in a pack git cannot read".
`cat-file -e`, `rev-parse` and the documented `missing` line of `cat-file --batch-check` all
give one answer for both. Git's stderr differs in the two pack rows, and it is not read: the
words are no contract of git, and they are translated on the `GitRunner` seam.

So the owner does not promise "missing". A new `O/CommitPresence.java` has
`GitAnswer<Fact> holds(ObjectId commit)`. It asks the owner of revisions (D16) with the full id.
That is one process, `rev-parse --verify --quiet --end-of-options <id>^{commit}`, read through
`GitQuestion.RESOLVES_COMMIT`:

- Exit 0 is `Yes`: the commit is held and git read it as a commit. Measured: exit 0 came only
  from a sound store.
- Exit 1 is `No`, and its meaning is "not established": git found no such commit. The id is
  absent, or it sits in a pack git could not read, or it names another kind of object.
- Everything else is `Unanswered`: exit 128 for a loose object git could not open or inflate and
  for a clone with no `objects` directory, and a command that was cut off.

The two-step form of the first version of this decision (`cat-file -e`, then `rev-parse`) is
dropped. The first step added nothing: it exits 0 for a loose object that holds garbage, and
`rev-parse` alone exits 128 there.

Every consumer takes, for "not established", the arm it takes today for a commit that is not
there. Each of those arms declines to act:

| Consumer | On "not established" | Why it is safe when the commit is in fact held |
|---|---|---|
| `G/TaskBranchCreator.java` | `BranchCreationResult.BaseCommitMissing`, as today. | No branch is created and the take does not start. |
| `G/OriginReconciliation.java`, `G/RemoteBranchTip.java` | The catch-up push is declined, and `confirm` answers `Carriage.UNKNOWN`, as today. | Nothing is pushed and nothing is recorded as absent. |
| `G/GitObjectsTaskRepository.java` (`:155`) | The law commit is refused as one the clone does not hold, as today. | The task is not created. |
| `G/HarvestedStateCommitCheck.java` (`:60`) | The verification fails as unverifiable. | The harvested commit is not accepted. |

*Rationale:* the honest answer of git is "I found no such commit", and a design that names it
"missing" would promise what was measured to be false. The cases git does report as a failure
(exit 128) stop being read as "not there", which is the part of FR4 that can be kept.

*Alternatives rejected:* (0) No owner: `TaskBranchCreator` keeps `cat-file -e <id>^{commit}`
with "any non-zero exit is missing", and `GitObjectsTaskRepository` keeps its own spelling. A
damaged loose object stays a missing base. (1) `cat-file --batch-check` with the id on standard
input, read by its documented stdout: measured, it prints `missing` in all four damaged rows,
so it separates less than `rev-parse` and adds a parser. (2) `git fsck --connectivity-only`
after an exit 1, as the proof that the store was read: measured, it does separate the pack
rows. It is the strongest alternative. It is rejected because it walks every reachable object
of the clone, and "not established" is the frequent and legitimate answer for
`OriginReconciliation` (a tip of origin the clone has not fetched), asked at every take.
Pickup: the first report of a base refused as missing on a clone whose pack was unreadable.
(3) Reading a non-empty stderr on exit 1 as `Unanswered`: it reads text git does not promise,
and `--quiet` exists to silence that stream.

**D6. The presence of a path is read from the tree's listing, and a file is missing only on
that answer.**

*Context:* driven by FR5. It takes up the remainder of NG2 of `fix-torn-pair-read`.

A new `O/CommitTree.java` has `GitAnswer<TreeEntry> entry(ObjectId commit, String path)`. It
runs `git ls-tree <commit> -- <path>` through `GitQuestion.PRINTS`. One line is `Yes` with the
entry's kind and object id. No line with exit 0 is `No`. Everything else is `Unanswered`. The
path passes `TreePaths.validate` first. Measured on macOS: `ls-tree` does not expand `*` or `[`
in the path, and a path with a leading `:` is read as pathspec magic when
`GIT_LITERAL_PATHSPECS` is not set (`:README.md` finds `README.md`). `GitExec` sets that
variable and `GitRunner` may not, so task 1.5 measures a path with a leading `:` on both seams.

The readers of content keep one process on their good path and ask `entry` only after a failure:

- `GitObjects.exists` becomes `entry(...)` read through `holdsOr`.
- `GitObjects.readBlob` and `GitObjects.listTree` run `cat-file blob` and `ls-tree -z` as today.
  On a non-zero exit they ask `entry`. `No`, or an entry of the wrong kind, is
  `MissingObjectException`. An entry of the right kind means that the read itself failed, which
  is a `GitObjectsException` with git's words. `Unanswered` is that exception too.
- `GitObjects.listChanges` throws `GitObjectsException`, not `MissingObjectException`, for a
  non-zero exit. Both commits are named by id, so nothing is "missing by design".
- `GitShowTip.readAtRegister`, `DeliveredBranchReader`, `TaskStateWalk`, `DecisionCommitWalk`
  and `RegisterBase` run `git show <commit>:<path>` as today and ask `entry` on a non-zero exit:
  `No` is the empty answer, anything else is the refusal.
- `PairRelation.withoutRegister` and `RegisterBase.carries` ask `entry` in place of
  `cat-file -e <commit>:<path>`.
- `PendingStateLag.chainCarries` asks `entry` over the box's seam and compares the entry's
  object id, in place of `rev-parse <commit>:<path>` through `VerifiedTip.read`.

So `MissingObjectException` keeps its meaning for the four files that catch it
(`ContainerTipReader`, `TakeContainerResumeBootstrap`, `PinnedBlob`, `GitObjectsLawSource`), and
none of them changes its `catch`. What changes is when it is thrown.

*Alternatives rejected:* (0) No owner, each reader inspects git's stderr for "does not exist":
the words differ between `show`, `cat-file` and git versions, and they are translated when the
operator's locale is not neutral on the `GitRunner` seam. (1) Ask `entry` before every read: one
more process on every read of `task.json` and `state.json`, for the benefit of the failure path
alone. (2) `cat-file --batch-check`, which prints `missing` for an absent object: measured in
`fix-torn-pair-read`, it prints `missing` for `<commit>:<path>` whether the path or the commit
is absent.

**D7. The text of a commit is read by one owner and has no "no".**

*Context:* driven by FR6.

A new `O/CommitText.java` reads a commit the caller names by id: `subject`, `message` and
`parents`, each `GitAnswer` over `GitQuestion.PRINTS` of `git log -1 --format=…`. There is no
`No`: the commit is held or the question is unanswered. Consumers:

- `GitObjects.commitMessage` returns the message or throws. `G/SnapshotJudgement.java` then
  reports a failed read as `GitPersistFailedException` (cannot verify) and keeps
  `RoundBoundaryViolationException` for a message that was read and does not carry the subject.
- `G/HarvestedStateCommitCheck.java` reads `parents` once and checks "exactly one parent, the
  expected one" on that list. Today it resolves `tip^` and `tip^2` separately, and a failed
  second read passes the check.
- `G/GitShowTip.java` (`isCleanupCommit`), `G/SnapshotTipCheck.java` and `G/PendingChain.java`
  read through it. `PendingChain` walks commits it took from git's own output one step earlier,
  so a commit it cannot read is a refusal and not the end of the chain.
- `GitObjects.historyContains` ignores the exit code and has no caller in main sources. It is
  deleted.

*Alternatives rejected:* (0) No owner, check the exit code at the four call sites. (1) Reading
the message through `cat-file commit` and parsing the header: one more parser of git output for
what `log --format` already prints.

**D8. The working tree's status and the clone's origin each have one owner in `adapters/git`.**

*Context:* driven by FR7 and FR8. Both need a working directory or the clone's configuration,
so they stay on the `GitRunner` seam. It takes up NG11 of `fix-torn-pair-read`.

A new `G/WorkingTreeStatus.java` has `GitAnswer<Fact> dirty(Path worktree, List<String>
pathspec)`: `status --porcelain --untracked-files=all` through `GitQuestion.PRINTS`, where output
is `Yes` and no output is `No`. `WorktreeSalvage.hasLeftovers` reads it through `holdsOr` with a
salvage failure. `EnvelopeRestore.uncommittedEdits`, which already checks the exit, moves to it
and keeps its `CannotVerify`.

`G/OriginRemote.java` keeps its name and gets one question, `GitAnswer<String> url(Path repo)`,
through `GitQuestion.REMOTE_URL`. `isConfigured` is deleted. The 14 call sites that asked it
become `origin.url(repo)` read one of two ways:

- A step that must run, or whose skip changes what the factory records, uses `holdsOr` with
  `GitRefusal`: `FirstPush`, `RemoteAttemptDelivery`, `RemoteBaseRef`, `RemoteDefaultBranch`,
  `ResumeBaseResolution`, `UndeliveredFetchClassifier` (both places).
- A step with a case of its own switches over the answer and does not throw:

| Consumer | Its contract today | On an unanswered question |
|---|---|---|
| `G/ParkDeliveryFence.java` | It answers a verdict. | `Undelivered` with git's words. |
| `G/OriginDelivery.java`, asked by `G/GitOperatorAdmission.java:68` | It answers a `Delivery`: `NoOrigin`, `Delivered` or `Undelivered`. | `Delivery.Undelivered` with git's words. The operator of the admission reads what a failed push gives today: the admission landed in the clone and was not delivered, with git's reason. |
| `G/LifecyclePush.java` (`pushAfter`) | "It never throws": the lifecycle commit already landed and "must not be undone by a network failure" (`G/LifecyclePush.java:18-20`). | The push is skipped. The one WARN of this push (`LIFECYCLE_PUSH_FAILED`) says that git did not answer the question about `origin`, and quotes git. |
| `G/HarvestAdmission.java` (`pushAdmitted`) | "Never a throw, a retry or a force" (`G/HarvestAdmission.java:126-128`). | The push is skipped. The one WARN of this push (`BRANCH_PUSH_FAILED`) says the same. |
| `G/BestEffortPush.java`, `G/BestEffortClosingPush.java`, `G/OriginReconciliation.java` | Best effort. | The step is skipped with one WARN that quotes git. |

The stable requirement "Best-effort push" of `git/git-task-persistence` stands unchanged: the
lifecycle operation succeeds and work continues whatever the push met. A push skipped for an
unanswered question is never silent. The silent no-op belongs to the answer "no origin" alone.

The three readers of the URL in `bootstrap` (`ContainerRunSupportFactory`,
`SandboxLifecyclePassFactory`, `TrackedImageReadiness`) take `Optional<String>` through
`valueOr`, so a clone without `origin` keeps its identity and an unanswered question fails the
derivation.

`UndeliveredFetchClassifier` keeps its guard that the fetch ran to its own exit. A cut-off fetch
still falls through to origin's answer.

*Alternatives rejected:* (0) No owner change, fix `isConfigured` to compare with 2: it stays a
`boolean`, so "did not answer" has to become one of the two values or a throw that the three
best-effort callers must catch. (1) Reading `remote.origin.url` with `git config --get`: it
exits 1 for a missing key and for some read failures alike.

**D9. A write has three answers, and the owner of a retry repeats a refusal inside the budget
it has today.**

*Context:* driven by FR9, NFR-P1 and NFR-R1. It takes up NG9 of `fix-torn-pair-read`.

`git update-ref --stdin` does not say why it refused in a form a program can rely on. So a write
is read by its effect. It has three answers, and a fourth for a command that was cut off:

- Written: the transaction exited 0.
- Lost race: git refused, and a ref the transaction named no longer holds the value it expected.
  Another writer moved it.
- Refused with nothing moved: git refused, and every ref still holds its expected value.
  Measured: a held `tables.list.lock`, which the reftable backend takes for the whole ref
  store. A disk error and a refused name read the same way.
- Unknown: the transaction did not run to its own exit. It is not judged, as the callers say
  today. Reading the refs could not tell "it landed" from "another writer landed the same
  value".

A new `O/RefusedWrite.java` judges a refusal. It takes the expectations of the transaction (each
a `RefName` with the expected `ObjectId`, or "must not exist") and a reader of one ref. It
answers `LostRace(RefName ref)` or `NothingMoved(String words)`. The reader is `RefLookup` on
the `GitRunner` seam and `RefRead` on the `GitExec` seam, behind one small interface. A ref that
cannot be read is that reader's refusal and passes through.

On the `GitRunner` seam a new `G/RefWrite.java` is the one place that runs a `RefTransaction`
and returns a sealed `RefWriteOutcome`: `Written`, `LostRace`, `NothingMoved`, `Unknown`. The
methods of `G/FactoryRegister.java` that return a `GitCommandResult` today (`follow`, `adopt`,
`close`, `advance`, `createHead`, `dropFetchedCopy`) return it.

"Refused with nothing moved" is not an immediate failure. The lock of the ref store is shared
with a fetch of another slot and with a gnome's `git commit` in a sibling worktree
(`G/GitProcessRunner.java:219-226`), and such a writer may hold it longer than git waits. Today
the four retry loops absorb that, because they repeat every refusal. They keep doing so:

- The owner of a retry repeats `LostRace` and `NothingMoved` alike, inside the budget it has
  today: three passes in `ReplicaPairReconciler`, in `TaskBranchAdoption`, in `SalvageImport`
  with `SalvageCommit`, and in `GitOperatorAdmission`. No pass and no loop is added.
- When the budget is spent, the message follows the last answer. "A second writer holds this
  branch" and "moved under every one of 3 passes" are said only when the last pass lost a race.
  When the last pass was `NothingMoved`, the failure says that git refused the write while no
  ref moved, and quotes git.
- A writer that does not retry today still does not: `TouchpointFetch.dropFetchedCopy`,
  `HarvestAdmission.move`, `WorktreeClosingCommit` and `TaskLifecycleCommitWriter` name the two
  answers apart in the evidence or the message they already produce.

The two waits do not multiply. Git's wait on the lock sits inside each `update-ref` process
(100 ms by default, about 0.2 s for the whole command as measured). `GitProcessRunner` runs a
ref transaction outside `CloneMutationLock` and adds no retry of its own. The factory's passes
are the only repeat above git, so a held lock costs at most three passes of one git wait each,
which is what it costs today.

Consumers on the `GitRunner` seam: `G/ReplicaPairReconciler.java` (`adopt`,
`followOriginRegister`) and `G/TaskBranchAdoption.java` read the outcome in their loops as
above. `G/TouchpointFetch.java` (`dropFetchedCopy`) reads `LostRace` as the copy a later fetch
wrote, and its DEBUG line says so. It logs `NothingMoved` at WARN with git's words and returns
the observation as before, since the copy is removed by the next fetch.
`G/HarvestAdmission.java` (`move`) and `G/WorktreeClosingCommit.java` name the two apart in the
evidence they already return.

On the `GitExec` seam `CommitBuilder.advanceRef` throws `StaleTipException` only for `LostRace`.
For `NothingMoved` it throws a new `O/RefusedWriteException.java`, a `GitObjectsException` that
is not a `StaleTipException`. The two consumers that retry catch it beside the exception they
catch today: `G/SalvageCommit.java:77` and `G/GitOperatorAdmission.java:154` repeat the pass for
either and report the last one. `G/TaskLifecycleCommitWriter.java:216` does not retry. It names
"tip moved concurrently" only for `StaleTipException`, and the new exception carries git's
words.

The four retry loops keep their bounds and their places (NG1 of the proposal).

*Rationale:* a refusal with nothing moved is the one answer that may pass on the next try while
nothing else changes. Dropping its retry would turn a short contest for the lock into a failed
reconcile, adoption, salvage or admission. What is wrong today is the message, not the retry.

*Alternatives rejected:* (0) No mechanism, quote git's stderr in the "second writer" message:
this is what the code does, and the operator still reads a cause that may be wrong. (1) Fail at
once on "refused with nothing moved", which the first version of this decision chose: the
operator reads git's reason one or two passes sooner, and a refusal that cannot pass (a full
disk) is not repeated. It is the strongest alternative. It is rejected because the factory
cannot tell that refusal from a held lock without reading git's words, and the held lock is the
case the passes absorb today. (2) Parsing the stderr of `update-ref` for "cannot lock
references" and "but expected": the words are not a contract of git and differ by backend. (3)
Setting `reftable.lockTimeout` higher and not repeating this answer: it changes the
configuration of every git command of the clone, and the bound of a pass would then be a git
setting instead of the loop's own count. (4) Reading the refs before the transaction instead:
every writer already does, and the race is between that read and the write.

**D10. Names of git get value types in `gitobjects`, and this change converts the owners'
signatures only.**

*Context:* driven by FR10 and NFR-S1.

`O/ObjectId.java` exists and is the commit id. Three types join it in the same package:

- `RefName`: a full ref name. It starts with `refs/` and passes the syntax git accepts for a
  ref name. The checks that `RefLookup.requireFullName`, `RefRead`, `RefTransaction` and
  `CommitRequest` each make today move into its constructor.
- `BranchName`: a short branch name, with `RefName head()` and `RefName tracking(String remote)`.
- `CommitRange`: two `ObjectId` values, rendered as `<from>..<to>` by one method.

The shape of an object id is then checked in one place for the two modules: `VerifiedTip` and
`RegisteredCommit` build an `ObjectId` and drop their own patterns. `RegisteredCommit` stays as
the role "the commit the register names" and holds an `ObjectId`.

`G/CommitBaseFetch.java` is not one of them. Its pattern (`[0-9a-fA-F]{7,64}`,
`G/CommitBaseFetch.java:41`) is no check of a full id. It asks "could this text an operator
wrote be a commit", and it is wider than an id on purpose, so that `--base 1a2b3c4` works
offline. Its two length constants decide another thing: whether the text is a full name that
may be asked of origin. Both stay. The text it handles is an operator's revision (D16) and
never an `ObjectId`.

These types are for names the factory builds or has read from git. A text an operator wrote is
neither, and it has its own value (D16).

Scope of the conversion: every owner of D4 to D9 and of D16 takes and returns these types, and
`RefLookup`,
`RefRead`, `RefTransaction` and `CommitRequest` take a `RefName` where they check a `String`
today. The six places that spell `a + ".." + b` (`DecisionCommitWalk`, `TaskHistory`,
`GnomeRangeInspection` twice, `SalvageCommit`, `AdmissionTrailer`) build a `CommitRange`. Every
other `String` parameter stays, and a caller converts at the owner's door with
`ObjectId.of(...)`. That is NG2 of the proposal.

The types live in `gitobjects` and not in a new leaf. `gittransfer` cannot reach them, so
`GitPush`, `Refspec` and `QuarantineRef` keep their own checks (NG3 of the proposal).

*Alternatives rejected:* (0) No types, validate in each owner: the owners would be five more
copies of the check. (1) A new JDK-only leaf of names below `gittransfer`, so that all three git
modules share them: it is the strongest alternative. It is rejected because it adds a module and
an edge to `gittransfer`, whose emptiness is a stated security property of the requirement
"Enforced acyclic dependency direction". The sibling `model-branch-register-pair`, which makes
the git library, decided the same on 2026-12-24 and keeps the copies as a declared pair. (2) Converting all
parameters now: more than a hundred signatures in files that `fix-torn-pair-read` and the
sibling changes also edit.

**D11. The in-box salvage script follows the same rule, in shell.**

*Context:* driven by FR12 and NFR-S2.

Design D11 of `fix-torn-pair-read` left the script of `G/EnvironmentSalvage.java` unchanged on
the ground of trust: the box is the gnome's, no reading there is trusted, and the harvest
admission on the host judges what leaves it. That ground holds for deception. It does not cover
a plain failure of git inside the box, where `[ -n "$(git status --porcelain)" ]` reads a failed
status as "nothing left" and the leftovers are not committed.

The script changes in two lines. The guard becomes `tree=$(git ls-tree HEAD -- "$1") || exit 1`
followed by a test that `$tree` is not empty. The probe becomes
`left=$(git status --porcelain) || exit 1` followed by the test that exits with `NOTHING_LEFT`
when `$left` is empty. A failure is then exit 1, which the caller already reports as a failed
in-box salvage commit.

No Java code can run inside the script, so the rule exists twice: in `GitQuestion` and in these
two lines. `EnvironmentSalvage` and `WorktreeSalvage` are already a declared pair, and their
`Kept in sync with` comments and the registry row gain the obligation "a failed status or tree
question fails the salvage". The seed script of `DockerSeedCloneCommand` asks
`git symbolic-ref -q HEAD` only to word a failure message and is not changed.

*Alternatives rejected:* (0) No change, an explicit exemption on the trust boundary: the cost of
the fix is two lines, and the exemption would leave a known way to lose leftovers. (1) Running
the two questions from the host through `InBoxGitCommand` before the script: two more round
trips into the box, and a window between the question and the commit.

**D12. The single checks of the clone name their failures.**

*Context:* driven by FR13.

- `G/FactoryCloneRefFormat.java` reads `rev-parse --show-ref-format` through
  `GitQuestion.PRINTS`. `Unanswered` is the refusal of D2. Only an answered read that prints
  another format is `CloneRefFormatRefusedException`.
- `G/TaskWorktreeManager.java` (`isRegisteredWorktree`) reads `worktree list --porcelain`
  through `GitQuestion.PRINTS` and throws the refusal for `Unanswered`.
- `G/SalvageCommit.java` (`requireOwnedPathsOf`) reads `diff-tree --quiet` through
  `GitQuestion.TREES_EQUAL`. Today it compares the exit code with 1 without asking whether the
  command ran to its own exit.
- `G/GitProcessRunner.java` (`resolveCloneKey`) keeps its fallback to the working directory. It
  is the key of an in-process lock and its comment states why the fallback is safe. It is a
  listed reader of the gate (D13).
- `G/GitVersionCheck.java` already answers `Unreported` with git's stderr for a failed
  `--version`. It is a listed reader.

*Alternative rejected:* (0) leaving the first three as they are: each reports a failure of git
as a fact about the clone, and the first advises the operator to clone again.

**D13. The owners are listed, and the lists are a build gate.**

*Context:* driven by FR11 and G3.

A new architecture spec `GitAnswerBoundarySpec` in `bootstrap`, in the form of
`TaskBranchRefsGateSpec`, scans the production sources of `adapters/git` and `gitobjects` with
comments stripped and holds two lists, each compared for equality so that a stale entry fails
too:

1. The files whose code contains `exitCode()`, each with a reason. After this change the list
   holds `GitQuestion`, `GitReply` and the two seam results, the commands whose non-zero exit is
   a failure and whose message quotes the code (NG10 of the proposal), and the readers named in
   D12.
2. For each owned question, the string literal of its command and the one file that may spell
   it: `"--is-ancestor"` in `CommitGraph`, `"cat-file"` in `GitObjects`, `"ls-tree"` in
   `CommitTree` and `GitObjects`, `"get-url"` in `OriginRemote`, `"status"` in
   `WorkingTreeStatus`, `"update-ref"` in `RefTransaction` and `CommitBuilder`.

The literal `"rev-parse"` is not in list 2, because it already has a gate. Task 6.3 of
`fix-torn-pair-read` gives `RefReadBoundarySpec` three lists compared for equality: the files
under `src/main` that spell `"--verify"`, the files that spell `"show-ref"` and the files that
spell `"rev-parse"`. This change moves those words. In the working copy of 2026-12-23
`"rev-parse"` and `"--verify"` are spelled by `CommitBaseFetch`, `ResumeBaseResolution`,
`PendingStateLag` and `GitObjects` among others. They leave `CommitBaseFetch`,
`ResumeBaseResolution` and `GitObjects` (`resolveRef`), they leave `VerifiedTip` when that class
is deleted, and they enter `RevisionResolution`. `PendingStateLag` keeps them for its read of
the index. Each task that moves one of them edits the lists of `RefReadBoundarySpec` in the
same task, or the gate turns red. After the change those
lists are what holds `RevisionResolution` as the one file that hands a revision to `rev-parse`
(D16). `BaseNameResolutionBoundarySpec` keeps passing: `TaskBranchCreator` and the two
repositories call an owner of `gitobjects` and spell no `"rev-parse"`.

The spec carries a seeded intruder for each list, as the other owner gates of `bootstrap` do, so
a scan that matches nothing fails.

`succeeded()` is not gated. A question read through it is caught by the second list, because the
caller would have to spell the command.

*Alternatives rejected:* (0) No gate, the types are enough: `GitCommandResult.exitCode()` must
stay public to the package for the commands, so the type cannot stop a new comparison. (1)
Removing `exitCode()` from `GitCommandResult` and giving the commands a `failure()` value: it
closes the first list by type and is the better end state. It needs every command's failure
message rewritten (about 25 files). The sibling `model-branch-register-pair` re-deferred it as
its NG8, with a pickup condition of its own.

**D14. Sync surfaces.**

The change touches three declared pairs and adds no undeclared one.

- `RefLookup` and `RefRead` (registry row "the read of one ref by its full name"): both ends
  read their exit codes through `GitQuestion` in this change, a mirrored edit. The row's text
  drops "the exit codes read" from what is kept by hand and names the table. The pair is not
  collapsed (NG4 of the proposal, D3).
- `WorktreeSalvage` and `EnvironmentSalvage`: both ends change (D8, D11). The pair stays
  declared, because one end is a shell script in a box. The comments and the row gain the
  obligation of D11.
- `GitTaskRepository` and `GitObjectsTaskRepository`: the container end reads the base commit
  through `GitObjects.resolveRef` (`G/GitObjectsTaskRepository.java:155`) and the host end
  through the `TaskBranchCreator` it builds (`G/GitTaskRepository.java:100`). Both ask
  `CommitPresence.holds` (D5), so this part of the pair's rule gets one implementation. The pair
  stays declared for the rest of its invariant.

For the new question owners the decision is a shared abstraction (D3): one implementation in
`gitobjects`, reached by three seams through `GitSeam`. The rejected alternative is a declared
pair per question.

`GitCommandResult` is declared in sync with `DockerResult` on the factory shape of its streams.
This change adds `answer(GitQuestion)` to the git side only. The docker side gets its own typed
answer in the sibling `own-sandbox-box`, and the comment of `GitCommandResult` says that the
pair's invariant does not cover `answer`.

**D15. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `O/GitQuestion.java` (`answer`), reached through `GitCommandResult.answer`, `GitExec.Result.answer` and `GitReply.answer` | What git answered, `GitAnswer<T>` | Nothing: a pure function of an exit code. | Every owner in the rows below, and `G/RefLookup.java`, `O/RefRead.java`, `G/FactoryCloneRefFormat.java`, `G/TaskWorktreeManager.java`, `G/SalvageCommit.java`, `G/PendingStateLag.java`, `O/RevisionResolution.java`. | The comparison of a question's exit code with a number at the call sites the rows below name. Exemptions: the files of list 1 of D13, each with its reason, among them the four readers that keep `G/GitReadGate.java` (D1). | `GitAnswerBoundarySpec`, list 1. The type has no boolean accessor (D2). |
| `O/CommitGraph.java` (`isAncestor`) | Whether one commit is an ancestor of another, `GitAnswer<Fact>` | A `.git` and both commits held by it. No index, no working copy, no network. | `G/FactoryRegister.java`, `G/OriginRegisterArms.java`, `G/ReplicaRelation.java`, `G/ReplicaPairReconciler.java`, `G/ForeignRangeRetreat.java`, `G/PairRelation.java`, `G/HostBranchProbe.java` (for `G/BestEffortPush.java`), `G/RemoteBranchTip.java` (for `G/OriginReconciliation.java` and its own `confirm`), `G/SalvageImport.java`, `G/HarvestAdmission.java`, `G/GnomeRangeInspection.java`. | The five private `isAncestor` methods, `RemoteBranchTip.ancestryVerdict`, the inline `merge-base` calls, and the `BiPredicate<String, String>` parameters of `ReplicaRelation.of`, `OriginRegisterArms.forward` and `OriginRegisterArms.adopting`. No exemption. | The parameter type `CommitGraph` in place of `BiPredicate`, and `GitAnswerBoundarySpec`, list 2 (`"--is-ancestor"`). |
| `O/CommitPresence.java` (`holds`) | Whether the clone holds a commit the factory names by its full id, `GitAnswer<Fact>`, where "no" means "not established" | A `.git`. | `G/TaskBranchCreator.java`, `G/OriginReconciliation.java`, `G/RemoteBranchTip.java`, `G/GitObjectsTaskRepository.java` (`:155`, the law commit), `G/HarvestedStateCommitCheck.java` (`:60`, the tip). | `cat-file -e <id>^{commit}` in `TaskBranchCreator`, and `GitObjects.resolveRef` called with the hex of an id in `GitObjectsTaskRepository` and `HarvestedStateCommitCheck`. No exemption. | The parameter type `ObjectId`, and `BaseNameResolutionBoundarySpec`, which keeps `"rev-parse"` out of `TaskBranchCreator` and the two repositories. |
| `O/RevisionResolution.java` (`resolve`, `namesRef`), D16 | The commit a revision resolves to, `GitAnswer<ObjectId>`, and whether a ref answers to the revision, `GitAnswer<Fact>`. The revision is an `O/Revision.java`, the text as an operator wrote it. | A `.git`. No network. | `O/CommitPresence.java`, `O/GitObjects.java` (`resolveRef`) and through it `adapters/src/main/java/com/github/oinsio/gnomish/adapter/law/LawSources.java` (`:101`, the operator's `--base` and a pin without a kind), `G/CommitBaseFetch.java` (`commit`, `namesRef`), `G/ResumeBaseResolution.java` (`localTip`). | The `rev-parse … ^{commit}` calls read through `VerifiedTip.read` in `CommitBaseFetch` and `ResumeBaseResolution`, the exit code read in `CommitBaseFetch.namesRef` (`:163-165`), and the "empty for any reason" of `GitObjects.resolveRef`. Exemption: `FactoryRegisterRead.completedBefore`, which peels the parent of a commit it holds and already refuses a failure (design D11 of `fix-torn-pair-read`). | The parameter type `Revision`, and the `"rev-parse"` and `"--verify"` lists of `RefReadBoundarySpec` (D13), which this change keeps in step. |
| `O/CommitTree.java` (`entry`) | The entry of a path in a commit's tree, `GitAnswer<TreeEntry>` | A `.git` and the commit held by it. | `O/GitObjects.java` (`exists`, `readBlob`, `listTree`), `G/GitShowTip.java`, `G/DeliveredBranchReader.java`, `G/TaskStateWalk.java`, `G/DecisionCommitWalk.java`, `G/RegisterBase.java`, `G/PairRelation.java`, `G/PendingStateLag.java`. Through `GitObjects`: `G/TaskLifecycleCommitWriter.java`, `G/GitObjectsTerminalCommits.java`, `G/HarvestedStateCommitCheck.java`, `adapters/…/check/FilesExistCheckRunner.java`, `adapters/…/check/PinnedBlob.java`, `adapters/…/law/GitObjectsLawSource.java`, `bootstrap/…/app/ContainerTipReader.java`, `application/…/app/TakeContainerResumeBootstrap.java`. | "Any non-zero exit is missing" in the three methods of `GitObjects`, "any non-zero exit is absent" in the five `show` readers, and `cat-file -e <commit>:<path>` in `PairRelation` and `RegisterBase`. Exemption: the index reads of `PendingStateLag` (`:state.json`, `hash-object`), which ask about the index and not about a commit. They read through `GitQuestion` and report a failure as a failed restore. | `GitAnswerBoundarySpec`, list 2 (`"ls-tree"`), and `MissingObjectException` thrown by `GitObjects` alone. |
| `O/CommitText.java` (`subject`, `message`, `parents`) | The text of a held commit, `GitAnswer<String>` and `GitAnswer<List<ObjectId>>` | A `.git` and the commit held by it. | `O/GitObjects.java` (`commitMessage`) and through it `G/SnapshotJudgement.java`; `G/HarvestedStateCommitCheck.java`, `G/GitShowTip.java`, `G/SnapshotTipCheck.java`, `G/PendingChain.java`. | The four `log -1` calls that read a non-zero exit as empty, the `tip^` and `tip^2` reads of `HarvestedStateCommitCheck`, and `GitObjects.historyContains`, which is deleted. No exemption. | The return type, which has no empty value, and a review of list 1 of `GitAnswerBoundarySpec`, which no longer names these files. |
| `G/WorkingTreeStatus.java` (`dirty`) | Whether a working tree holds uncommitted changes, `GitAnswer<Fact>` | A working copy with an index. | `G/WorktreeSalvage.java`, `G/EnvelopeRestore.java`. | `status --porcelain` read by its output alone in `WorktreeSalvage.hasLeftovers`. Exemption: the two lines of the in-box script (D11), which no Java owner can serve. | `GitAnswerBoundarySpec`, list 2 (`"status"`), and the script's own spec for the exemption. |
| `G/OriginRemote.java` (`url`) | The URL of `origin`, `GitAnswer<String>` | A clone whose configuration git can read. No network. | `G/OriginDelivery.java`, `G/RemoteBaseRef.java`, `G/RemoteDefaultBranch.java`, `G/UndeliveredFetchClassifier.java`, `G/OriginReconciliation.java`, `G/BestEffortClosingPush.java`, `G/LifecyclePush.java`, `G/ParkDeliveryFence.java`, `G/RemoteAttemptDelivery.java`, `G/HarvestAdmission.java`, `G/BestEffortPush.java`, `G/FirstPush.java`, `G/ResumeBaseResolution.java`, `bootstrap/…/app/ContainerRunSupportFactory.java`, `bootstrap/…/SandboxLifecyclePassFactory.java`, `bootstrap/…/TrackedImageReadiness.java`. | `OriginRemote.isConfigured`, which is deleted, and the `Optional` of `url` that is empty for a failure. No exemption. | The return type `GitAnswer<String>`, and `GitAnswerBoundarySpec`, list 2 (`"get-url"`). |
| `O/RefusedWrite.java` (`judge`), reached through `G/RefWrite.java` and `O/CommitBuilder.java` | Why a ref transaction was refused: `LostRace` or `NothingMoved` | A `.git` on the reftable backend. It runs only after a refusal. | `G/FactoryRegister.java` and through its outcome `G/ReplicaPairReconciler.java`, `G/TaskBranchAdoption.java`, `G/TouchpointFetch.java`, `G/HarvestAdmission.java`; `G/WorktreeClosingCommit.java`; `O/CommitBuilder.java` and through `StaleTipException` and `RefusedWriteException` `G/SalvageCommit.java`, `G/GitOperatorAdmission.java`, `G/TaskLifecycleCommitWriter.java`. | "A non-zero exit of `update-ref` is a lost race" in `CommitBuilder.advanceRef` and in the two methods of `ReplicaPairReconciler`, the message "a second writer" after a last pass that lost no race, and the `GitCommandResult` return type of the six methods of `FactoryRegister`. Exemption: `G/TaskBranchCreator.java`, whose `git branch` is not a ref transaction and which already asks `RefLookup.present` after a refusal (design D11 of `fix-torn-pair-read`). | The return type `RefWriteOutcome` of `FactoryRegister`, and `GitAnswerBoundarySpec`, list 2 (`"update-ref"`). |
| `O/ObjectId.java`, `O/RefName.java`, `O/BranchName.java`, `O/CommitRange.java` | A checked git name | Nothing. | The owners of the rows above, `G/RefLookup.java`, `O/RefRead.java`, `G/RefTransaction.java`, `O/CommitRequest.java`, `G/VerifiedTip.java`, `G/RegisteredCommit.java`, and the six builders of a range named in D10. | The object id patterns of `VerifiedTip` and `RegisteredCommit`, the `refs/` checks of `RefLookup`, `RefRead`, `RefTransaction` and `CommitRequest`, and the six `a + ".." + b` concatenations. Exemptions: `gittransfer`, `adapters/agent` and `adapters/scm` (NG3 of the proposal), every `String` parameter outside the owners (NG2), and the wide pattern of `CommitBaseFetch`, which asks about an operator's text (D10). | The parameter types of the owners. For the exemptions, nothing in this change. |

No row claims that two values are one by construction, so no identity spec is added.

**D16. A revision an operator wrote is its own value with its own owner, and it keeps every
form it accepts today.**

*Context:* driven by FR14, NFR-R3 and UX3. It takes up the resolvers of an operator's revision
of NG2 of `fix-torn-pair-read`.

Three kinds of text name a commit, and they are different things. A commit id is one full
object id that the factory read from git. A ref name is a full name that the factory builds or
has read. A revision is what an operator typed after `--base`, or what a pin without a kind
recorded: `main`, `v1.2`, `refs/heads/x`, `1a2b3c4`, `1A2B3C4`. Git resolves it by its own
lookup order. Design D11 of `fix-torn-pair-read` leaves exactly these with
`LawBinding.atRevision`: "the operator's `--base`, a pin without a kind, and commit ids".

A new value `O/Revision.java` holds such a text. It refuses only a blank text. It does not
refuse a prefix `refs/`, an abbreviation, an upper-case letter or a leading `-`, because its
owner passes it to git after `--end-of-options`, as the three resolvers do today. A `Revision`
can be built from an `ObjectId`. Nothing turns a `Revision` into a `RefName` or an `ObjectId`
without asking git.

A new `O/RevisionResolution.java` is the owner that resolves it, over a `GitSeam`:

- `GitAnswer<ObjectId> resolve(Revision)` runs `rev-parse --verify --quiet --end-of-options
  <rev>^{commit}` through `GitQuestion.RESOLVES_COMMIT`. Exit 0 is the commit. Exit 1 is "does
  not resolve", measured for an abbreviation and a name that resolve to nothing. Everything else
  is `Unanswered`. This answers Q1 of the proposal. "Does not resolve" has an exit code of its
  own, and the same code comes from a pack git could not read, so it is no proof that the commit
  is absent (D5).
- `GitAnswer<Fact> namesRef(Revision)` runs `rev-parse --verify --quiet --symbolic-full-name
  --end-of-options <rev>` through `GitQuestion.NAMES_REF`. A printed ref name is `Yes`. Exit 0
  with no line (an object id) and exit 1 (nothing resolves) are `No`. This is the guard of
  `G/CommitBaseFetch.java:158-165`, which keeps a local ref named in hex from answering for a
  commit (ADR 0006). It reads its exit code by itself today.

Consumers:

- `GitObjects.resolveRef` takes a `Revision` and returns an `Optional` through `valueOr`.
  `LawSources.commitOf` (`adapters/…/law/LawSources.java:101`) builds the `Revision` from the
  text of `LawBinding.atRevision`. The core keeps a `String`, so no type of git enters it. A
  `--base refs/heads/main`, a `--base 1a2b3c4` and a pin without a kind resolve as today. In an
  operator's revision a tag named `refs/heads/x` can still answer for a branch that is gone.
  That is today's behaviour, and `fix-torn-pair-read` kept it on purpose for this door.
- `G/CommitBaseFetch.java` (`commit`) asks `namesRef` for a text that is not a full object name,
  then `resolve`. It keeps `looksLikeCommit` and its length test. "Does not resolve" is followed
  by the fetch from origin, as today. An unanswered question is the thrown refusal of D2. It is
  not `BaseRefreshOutcome.Unavailable`, which reports an origin that could not be reached.
- `G/ResumeBaseResolution.java` (`localTip`) asks `resolve` for a pin without a kind.
- `CommitPresence.holds` (D5) asks `resolve` with the `Revision` of a full id. Git ignores a ref
  whose name is a full object name (`G/CommitBaseFetch.java:144-147`), so the id resolves to the
  object.

*Rationale:* the first version of this change put the operator's text into the owner of the
factory's names and refused a prefix `refs/` there. That would have broken
`--base refs/heads/main`. The two things need different checks. A name the factory holds is
checked strictly where it is built. A text an operator wrote is checked by git, which is the
only party that knows its lookup order.

*Alternatives rejected:* (0) No value and no owner: the three resolvers keep their spellings
and their "any non-zero exit is empty". (1) Narrowing `--base` to a full ref name or a full
commit id, so that `RefName` and `ObjectId` suffice: it removes git's lookup order and with it
the tag that answers for a branch. It is the strongest alternative. It is rejected because it
changes what an operator may type (UX3) and what recorded pins hold, which is a breaking change
this proposal excludes. (2) A `String` parameter on the owner: the type then does not stop a
caller from handing a ref name the factory built to git's lookup order, which is the defect
`RefLookup` closes.

## Risks / Trade-offs

- [The consequences are derived from the code and were not reproduced.] → Task group 1 writes a
  red spec for each before its fix. A consequence that the spec refutes ends that part of the
  work, and the task records the measurement.
- [More runs end as crashed runs.] A clone with a damaged object or a configuration git cannot
  read now fails takes that used to go on with a wrong answer. → This is the intended direction
  and it is the behaviour design D11 of `fix-torn-pair-read` chose for refs. NG7 of the proposal
  keeps the question of a dedicated outcome open with its pickup condition.
- [A commit the clone holds in a pack git cannot read is answered "not established", as an
  absent one is.] It is measured on macOS, see the Context. No command separates the two short
  of `fsck`. → Accepted. Every consumer takes an arm that declines to act (D5), and D5 names the
  pickup. Task 1.3 repeats the measurement on Linux and holds it with a spec, so a git that
  starts to separate the cases is noticed. If Linux differs, D5 is corrected through
  `/opsx:update` before group 4.
- [A write that cannot pass is repeated up to three times before the operator reads git's
  reason.] A full disk reads as "refused with nothing moved", like a held lock. → Accepted (D9).
  The passes are the ones that run today, and the message after them is git's own.
- [A legitimate "missing object" may now be refused.] A caller that today relies on exit 128 as
  "no" for a commit the clone does not hold would start to throw. One such caller is known
  (`OriginReconciliation`) and is handled in D4. → Task 3.1 greps the callers of every deleted
  `isAncestor` and writes a spec with a commit that is not held for each.
- [`fix-torn-pair-read` is still being applied in the same files.] → This change starts after
  that change is archived. Task 2.1 re-reads the files named in D15 and corrects the lists
  before any code is written.
- [The gate's first list is long while the commands keep `exitCode()`.] → Each entry has a
  reason, and D13 names the change that may shorten it.
- [One more process on a failed read and on a refused write.] → Both are failure paths
  (NFR-P1).

## Migration Plan

No data, file or wire format changes. The change lands in the order of the task groups, and each
group leaves `adapters/git` compiling and its specs green. Rollback is a revert of the change.

## Open Questions

None. Q1 of the proposal is answered by the measurement on macOS (D16). Task 1.4 repeats it on
Linux.
