# Design: fix-torn-pair-read

## Context

See `proposal.md`, "Why", for the fault. The code already models the pair well. One reading
(`FactoryRegisterRead.RegisterReading`) is a value, and every writer takes it and names both
expected values in its ref transaction (`FactoryRegister`, `PairCommitWrite`). Origin's pair is a
value too (`OriginObservation.Observed`). The fault lives where the code leaves that model:

| Place | What it does today |
|---|---|
| `FactoryRegisterRead.at(Path, String, String)` | Builds the reading from two `rev-parse` processes. |
| `TouchpointFetch.fetch` | Runs one atomic fetch, then reads the two tracking refs back by two `rev-parse` processes. |
| `ClosingPush.push` | Passes two ref names to `git push`, which resolves them one after the other. |
| `FactoryRegister.createHead(Path, String, String)` | Creates the head at the observed tip and checks nothing about the register. |
| `GitOperatorAdmission.admit` | Reads the branch again after its write to learn the commit it wrote. |
| `GitTaskBranches.classifyShape`, `BranchStateReader.read`, `DeliveredBranchReader` | For a branch located only at origin they drop the observed pair and read the clone's tracking ref, or its register, again by name. |
| `WorktreeClosingCommit.commit` and its four callers | The caller reads the register by name, decides and stages. The closing commit then takes its own reading of the pair at the very end and compares the refs with that. |

Paths below use `G` for `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`.

## Goals / Non-Goals

**Goals:** close the five places with one principle. A pair is learned once, as commit ids, and
every later step carries those ids.

**Non-Goals:** the fences that read the local tip alone and compare it with origin (`FirstPush`,
`ParkDeliveryFence`, `TaskBranchReconciliation`). One ref cannot be torn, and their push goes
through D3.

## Decisions

**D1. The pair is read by one git process that makes one pass over the ref store.**
`FactoryRegisterRead.at` runs `git show-ref <tip ref> <register ref>` and takes the two ids from
that one output. It keeps its signature and its result type, so its consumers do not change. The
ancestry question (`merge-base --is-ancestor`) stays a second process, which is safe because it is
asked about two fixed ids.

Three facts of `show-ref` shape the reader. They were checked on git 2.56.1:

- It matches a pattern against the end of every ref name, so `refs/keep/refs/heads/gnomish/x` is
  printed for the pattern `refs/heads/gnomish/x`. The reader therefore takes a line only when its
  ref name equals the name asked for.
- It exits 1 with no output when no ref matches, and 128 in a directory that is no repository or
  for a matched ref whose object is missing. Its exit code does not say that the pass over the
  store was whole, and its output does not say that an unprinted ref is absent. When a block of
  the ref store cannot be read, the pass stops there without a message, and git exits 0 with the
  refs it had printed, or 1 when it had printed none. A ref that is a symbolic ref to nothing is
  skipped without a message. Both were measured (see "A damaged ref store" below), and git's
  source shows the cause: `show-ref` and `for-each-ref` discard the error the ref iterator
  returns, in git 2.56 and on git's main branch alike. The reader therefore takes a printed ref
  as present and never takes an unprinted ref as absent. An answer without the tip ref stays what
  it is today, a required tip that did not resolve. Every exit above 1, or an invocation that did
  not run to its own exit, is unavailability (FR2).
- Each id is checked to be one full object id before use (NFR-S1).

`show-ref` prints the id a ref holds and does not peel it to a commit, as `^{commit}` did. Two
readings change with that, and `FactoryRegisterReadSpec` pins both:

- A register that names an object the clone does not hold was read as "no register". Git now
  exits 128 for it, so the reading is unavailable (FR2). The clone is damaged, and the answer says
  so with git's own words. A ref of another task that names a missing object does not affect the
  reading. Both facts were measured on macOS (git 2.56.1) and Linux (git 2.56.0).
- A register that names an object that is no commit was read as "no register". Its id is now
  taken, the ancestry question fails, and the relation is `Diverged`. The branch is quarantined on
  the first classification with a diagnosis that names the register. No factory writer can produce
  such a register.

The owner is `FactoryRegisterRead`, split over three files to stay within the file-size limit.
`G/ShownPair.java` parses the output. `idsAt` answers the two ids, or the refusal with its
termination, and never throws. `G/PairRelation.java` names where a tip stands relative to a
register, for two ids it is given; `FactoryRegisterRead` is its one caller. `at` is `idsAt`, the
relation, and the throw. `observed` is the relation for the two ids of an observed location (D8).

The owner answers "no register" only when git reports the register as missing (amended
2026-12-22 at task 1.5; the rule and its owner are D11). When the one `show-ref` prints the tip
and no register, `idsAt` asks `RefLookup.present` for the register. A missing register is the
answer "no register". A register that exists was not printed, because it was created in between,
because the pass stopped early, or because the ref is broken. `idsAt` then reads the pair once
more, takes a printed register, and answers that the pair was not read when the second reading
prints none. The second process runs only for a branch without a register.

The refusal keeps how the read ended. `A/port/git/BranchTipUnavailableException.java` gains
`cutOff()`, the termination of a read that did not run to its own exit, and none for a read git
answered with a refusal. `idsAt` hands it to `ClosingPush` (D3) through `PairAnswer.Unread.of`, and
the task list reads it to tell a branch git refused from a read that was cut off (D12).
`ShownPair.withRegister` puts the register of the second reading into the first.

`FactoryRegisterRead.registered` reads the register alone through `RefLookup.commit` (D11), so a
register that names an object the clone does not hold is unavailable to it as it is to `at`.
Before, it asked `rev-parse --verify --quiet <name>^{commit}`, whose exit 1 for that register was
taken as "no register" (measured on macOS). Its signature does not change. One difference between
the two readers remains and is accepted: a register that names an object that is no commit is
`Diverged` to `at` and unavailable to `registered`. Neither answers "no register", and no factory
writer can produce such a register.

Three alternatives were rejected:

- Trusting the name order. Git prints refs in the order of their names, and the register's name
  sorts before every tip, so a printed tip would prove that the pass went beyond the register.
  Git's manual does not promise the order, and the proof fails for a register that is a symbolic
  ref to nothing, which the pass skips (measured: the tip is printed, the register is not, exit 0).
- Asking for the register beside a second ref that is known to exist. Every caller of `registered`
  would have to name such a ref, and `G/DecisionCommitWalk.java` and the usage walk of a branch
  that is not local have none.
- Reading the register alone by `show-ref` of its one name. It makes a pass over the whole store
  for one ref, and its silence needs the same confirmation.

*A damaged ref store.* Measured on macOS (git 2.56.1) on a store of 3000 refs in one table, with
200 bytes overwritten at different places; the implementing session measured the first four rows
on Linux (git 2.56.0) too:

| Clone | `show-ref <register>` | `rev-parse <register>^{commit}` | `show-ref --exists <register>` | `show-ref <tip> <register>` | `refs verify` |
|---|---|---|---|---|---|
| Sound, no register | 1, silent | 1 | 2 | 0, the tip alone | 0 |
| Register names a missing object | 128 | 1 | 0 | 128 | not measured |
| Register is a symbolic ref to nothing | 1, silent | 1 | 0 | 0, the tip alone | 0 |
| Store cannot be opened (footer damaged, table cut in half, table missing) | 1, silent | 1 | 1 | 1, silent | killed by a signal |
| The first block is damaged | 1, silent | 0, the right id | 0 | 1, silent | 0 |
| A later block before the register is damaged | 1, silent | 0, the right id | 0 | 1, silent | 255 |
| A block between the register and the tip is damaged | 0, the register | 0 | 0 | 0, the register alone | 255 |

`show-ref --exists` is the one column that never calls a present register missing in these
damages. It does call it missing when the store has no list of tables at all, which the table does
not show (found at task 1.24, design D11, "A store with no tables").
`for-each-ref <register>` exits 0 with no output when the store cannot be opened. `git refs
verify` passes a store whose first block is damaged and dies of a signal on a store that cannot be
opened, so it cannot serve as a probe of the store (NG8 of the proposal).

The callers of `registered` get these changes: `G/GitTaskStore.java`, `G/SnapshotTipCheck.java`,
`G/TaskStateWalk.java`, `G/DecisionCommitWalk.java`, `G/DeliveredBranchReader.java`,
`G/UsageHistoryWalker.java`, `G/TaskBranchLocator.java` and `ContainerTipReader` in `bootstrap`.

*Rationale:* git reloads the reftable stack for every single lookup and for every new iterator, so
two lookups see two states. One iterator sees one state. Measured under a writer that committed a
transaction every few milliseconds, far busier than a factory:

| Reading | macOS arm64, git 2.56.1 | Linux arm64 container, git 2.56.0 |
|---|---|---|
| Two `rev-parse` processes (today) | 294 torn of 300 | 280 torn of 300 |
| One `rev-parse` with two names | 9 torn of 300 | 24 torn of 300 |
| `for-each-ref` with two exact names | 53 torn of 3000 | 115 torn of 3000 |
| `show-ref` with two names | 0 torn of 8300 | 0 torn of 8300 |
| Read both refs twice, three passes, writer every 20 ms | 0 torn, gave up in 298 of 300 | 0 torn, gave up in 212 of 300 |

The `show-ref` reading took 1.5 ms on Linux and 5 ms on macOS, and about 3 ms beside 8000 other
refs. CI runs on amd64, which was not measured.

*Alternative zero, no pair to read:* one pointer instead of two. Rejected for this change, see NG1
of the proposal.
*Alternative rejected:* read both refs twice and retry on a difference. It returned no torn pair,
but under a writer every 20 ms it gave up in 71% of readings on Linux and in 99% on macOS, so it needs a "could not
read" outcome that every one of the consumers would have to handle, and for a claimed take that
outcome is the crash arm, which spends an attempt.
*Alternative rejected:* a verify-only `update-ref --stdin` transaction around the read. It takes
the writers' lock, so readers would contend with every slot.

**D2. Origin's pair comes from the fetch's own output.** The touchpoint fetch runs with
`--porcelain --verbose`, and `TouchpointFetch` builds `OriginObservation.Observed` from the lines
git prints on standard output: `<flag> <old id> <new id> <local ref>`, one per ref. The new id of
the tracking branch's line is origin's tip. The new id of the register's line is origin's register.
The rules, each measured on both platforms:

- Lines count only when the fetch exited zero. An atomic fetch that could not write one ref prints
  its lines and exits 254, and neither ref moved.
- `--verbose` is needed, because a ref that did not change is printed (flag `=`) only with it.
- An observation needs exactly one line for the tracking branch. Zero or two is not an
  observation.
- An id that is not one full object id is not an observation either. The old read-back raised
  `BranchTipUnavailableException` for it; the answer is now "origin was not observed", which moves
  nothing and returns a claim to the pool. A capture that the runner knows was cut still fails
  with `CutCaptureException`.
- The plain fetch form is narrowed to one refspec. Several refspecs are fetched by the reporting
  form alone, which carries `--atomic`, so a pair cannot be fetched without its report.
- When origin carries no register git exits 128 and prints nothing. The existing fallback then
  fetches the branch alone, in the same reporting form, and the tip comes from that fetch's line.

The transfer owner (`gittransfer`, ADR 0008) gains the reporting fetch as its own form, so the
base-refresh and tag fetches keep their argv. The two `rev-parse` read-backs in `TouchpointFetch`
are deleted.

*Rationale:* the class says it "answers what this fetch saw, never what the clone's tracking names
happen to hold". Only the fetch's own output is that.
*Alternative rejected:* read the two tracking refs with the snapshot reading of D1. It returns a
pair the clone held at one moment, but a third party's plain `git fetch` moves the tracking branch
and never the tracking register, so that pair need not be a pair of origin.
*Alternative rejected:* read the values from git's messages on standard error. They are translated
by locale, which was the ground for rejecting it on 2026-12-03.

**D3. A push sends ids.** `ClosingPush.push(Path, String)` keeps its signature. It reads the pair
with D1 and pushes `<tip id>:refs/heads/<branch>` and `<register id>:<register ref>`, atomic and
unforced as today. `GitPush.closing(String branch, RegisterRef register)` is replaced by a form
that takes each ref with its id as one value (`closing(Branch(name, tipId), Register(ref,
closingId))`), so two ids never stand side by side in a parameter list. It refuses a value that
is not a full object id, the all-zero id included. A reading with no register
sends nothing and answers a failed result, which is what a push of a missing source ref answered
before. The same holds for a reading that could not be made, the task branch missing included:
`push` raises nothing of its own, since its callers were written for a result (`BestEffortPush`
promises that it never throws). One exception predates this change and stays: the runner's
`CutCaptureException`, raised when git exited zero while a descendant still held its output. It
could reach a caller from the push before, and it now can from the reading as well. Nothing is sent, and the result fails the way the reading failed. A reading
that was interrupted or timed out answers as a push that did not run to its own exit, with that
termination, because `ParkDeliveryFence` tells "exited with an error" from "did not finish". For that,
`FactoryRegisterRead` has a form that answers instead of throwing (`idsAt`, which returns the two
ids or the refusal with its termination), and `at` builds on it, so no other consumer changes.

A push needs the two ids and nothing else. The reading's second question, where the tip stands
relative to the register (`merge-base`, or `cat-file` when there is no register), is not asked
for a push: it would cost a process on every push and add a way for a push to fail. The push
takes the two ids of `idsAt` alone. Measured on both platforms: ids create both refs, fast-forward both, and a register that is
not a fast-forward rejects both.

*Alternative rejected:* `--force-with-lease=<ref>:<expected>`. A lease is a force, so the factory
would have to prove the fast-forward itself, and origin's own refusal is the existing guard
(design D25 of `harden-verification-integrity`).

**D4. The adoption verifies the register it observed.**
`BranchLocation.OriginRead.Observed(String tip)` becomes `Observed(String tip, Optional<String>
register)`, filled by `TaskBranchLocator` from the observation. `FactoryRegister.createHead(Path
repo, String taskId, String tip)` gains the register the adoption stands on and adds one line to
its ref transaction: the register is verified equal to that id, or verified absent with the
all-zero id. That register is the observed one when origin carried a register. When origin
carried none, it is the clone's own register, which may be absent (amended 2026-12-22, see D8,
"An origin without a register"). The adoption does not read it: it is the register the location
carries, the one the shape was read at.
`RefTransaction` gains a verify-only entry for it. Measured on both platforms: the transaction
creates the head in both cases and creates nothing when the register differs.

A refused transaction is handled where it is today, in `TaskBranchAdoption.create`. It locates the
branch again. A local head means another adopter won, as now. A fresh observation is adopted in
its turn, at most three passes. After the third refusal it locates once more: an origin that
cannot be reached then answers with the typed unavailability, and the existing
`IllegalStateException` is left for an origin that answered while the create was still refused. One DEBUG
line says that the branch was located again.

Two consequences of locating again. An adoption can now reach origin, so the `serve` wrapper that
signals an outage of origin (`RemoteOutageSignalingTaskBranchGit`) wraps `adopt` as it wraps the
classification of a ready location; its comment said that an adoption never reaches origin. And
the head can be created at a newer tip than the one the shape was read at, when the pair moved
in between. A caller that acts after the adoption reads the local branch again, as the delivered
cleanup does (`DeliveredCleanup`); task 4.4 checks the other callers of `adopt` for one that
acts on the earlier shape.

*Alternative rejected:* move the register in the same transaction as the create. The adoption
moves no register by design (D9 of `fix-terminal-receipt-convergence`), and the locate fetch
already landed it.

**D5. A lifecycle write returns the commit it wrote.** `TaskLifecycleCommitWriter.commit(String,
List<TreeEdit>, TaskLifecycleEvent, LifecycleRange.Closing)` returns the `ObjectId` that
`PairCommitWrite.land` already returns to it, where it returned nothing. Its siblings `landAbort`,
`create` and `createFirst` return the id they landed too (task 5.1), so the writer has one shape.

The line `gnomish admit` prints says what the command did and nothing about where the refs stand
when it is printed (found at task 5.2). It read "closed by the factory's commit <id>, which the
branch and the register name", and those words are false when another writer has moved the pair
since. It now reads "closed by the factory's commit <id>, written to the branch and the register
together". `AdmissionLine` in `application` owns the sentence, and the sample in
`docs/guides/operator-guide.md` follows it. `GitOperatorAdmission`
uses that id for `OperatorAdmission.Admitted` and its private re-read of the pair is deleted.

*Alternative rejected:* keep the re-read and check that the tip's parent is the foreign tip. It
still reads a state that another writer may have moved.

**D6. The owners are listed, and the list is a build gate.** A new architecture spec,
`PairReadBoundarySpec`, follows `OriginObservationBoundarySpec`: it scans the production sources
with comments stripped and compares two sets for equality with allowlists that give each file its
reason.

- The files that spell the local task head (`TaskBranchRefs.head(`).
- The files that spell the register (`FactoryRegisterRefs.of(`).

The spec holds the two lists, so no count is kept here.

A new speller fails the build, and its author either routes it through the reading or adds a row
with a reason that a reviewer reads. `OriginObservationBoundarySpec` keeps its lists, and the
reason of `TouchpointFetch` changes to "the fetch's destination, never read back".

*Alternative rejected:* ban the `rev-parse` call. A single-ref read is legitimate in several
places, and the token does not say which ref is read.

What the detector of `PairReadBoundarySpec` catches, as built at task 6.1. It strips comments and
finds a direct call (also one broken over lines), a method reference through `::`, a static
import (also one with a star), `TaskBranchRefs.HEAD_NAMESPACE` and
`FactoryRegisterRefs.fetchedInPlace`. The list of the branch held 21 files and the list of the
register 12 at task 6.1, `RegisteredBranchFixture` of `test-fixtures/src/main` among them. After
task 7.5 the list of the branch held 20 files and the list of the register 10, and after task
7.5a the list of the branch holds 19. The lists of
D11 hold 11 files for `--verify`, 7 for `show-ref` and 20 for `rev-parse`. It does not catch a name that arrives as a ready value (`BranchLocation.Local(ref)`),
a branch read through the `HEAD` of a working copy (`HostBranchProbe.readHead`,
`RoundTokenMint.openOnHead`), or a short branch name handed to git (`TaskBranchCreator`,
`TaskWorktreeManager`, `TouchpointFetch`). The first two are covered by D11, whose owner reads
`HEAD`; the third is what the sibling `model-branch-register-pair` measures and closes.

**D11. One ref is read by one owner, which answers present, absent or unavailable.** Found by
the implementer at task 1.5 and confirmed by measurement on 2026-12-22 (the table of D1).

*Context:* driven by FR2 and FR12. The factory reads one ref in a dozen places by
`rev-parse --verify --quiet`, each with its own handling of the exit code, and takes every
failure as "the ref does not exist". Git answers that command the same way for a missing ref and
for a store it could not open, by design: the lookup returns nothing for any failure. A register
read as absent gives the task an empty state, and the host resume then starts the task from its
first stage. A task branch read as absent sends a take to a fresh claim. This is the class NG12 of
`fix-untruthful-operator-reports` deferred, and its pickup condition is met.

*What the references say.* Git has one documented way to tell a missing ref from a failed lookup:
`git show-ref --exists <ref>` (git 2.43; `git refs exists` since 2.52), which exits 0 when the ref
exists, 2 when it is missing, and 1 when the lookup failed. It was added because no other command
lets a caller tell the two apart. The libraries that read refs in process (libgit2, JGit,
gitoxide as Jujutsu uses it) all return three outcomes and never turn an error into "not found".
The command prints no id and does not check the object, so the id still comes from a read that
resolves it.

The decision:

- A new class `G/RefLookup.java` owns the read of one ref by its full name. It has three
  questions. `present(Path, String)` runs `show-ref --exists` and answers yes on exit 0 and no on
  exit 2. `id(Path, String)` answers the id the ref holds, and `commit(Path, String)` the commit
  it peels to.
- The id is read by `git show-ref --verify <ref>`, which looks up exactly the name it is given,
  prints `<id> <ref>`, and refuses a ref whose object is missing (amended 2026-12-23 at task 1.5).
  `rev-parse` is not used for a ref name, because it searches for the name in other namespaces
  too: with no ref `refs/gnomish-factory/T-1` and a tag `refs/tags/refs/gnomish-factory/T-1`, it
  prints the tag's id and exits 0 (measured on macOS and Linux). Whoever can create a tag in the
  clone could so choose the registered commit of a task that has no register. An ordinary `git
  fetch` in the clone brings such a tag, and a gnome in host mode writes to the same ref store.
- `commit` peels the id it read by `rev-parse --verify --quiet --end-of-options <id>^{commit}`.
  Git never takes a full object id for a ref name, so that read cannot be redirected.
- `show-ref --verify` exits 128 for a missing ref, for a store it cannot open and for a symbolic
  ref to nothing alike, so its failure is not an answer. The owner asks `present` when it fails.
  "Absent" is answered only after git reported the ref as missing. When the ref exists, the owner
  reads once more, because the ref may have been created in between. A second failure is
  unavailability: the ref exists and does not resolve.
- Every other exit, and an invocation that did not run to its own exit, is unavailability, thrown
  as `BranchTipUnavailableException` with git's own words. A caller cannot get from
  "unavailable" to "absent".
- **A store with no tables.** Exit 2 is not yet "absent" (amended 2026-12-23 at task 1.24).
  Measured on git 2.56.1, macOS, from a clone and from a linked worktree: when `reftable/tables.list`
  is missing or empty, or the `reftable` directory is missing, git takes the store for an empty
  one, and `show-ref --exists` exits 2 for every ref, a branch that exists included. The task's
  branch or register would then be read as absent. In the red run of task 1.27, with the branch
  in the clone and on origin, the take continued the task from origin's copy; that commits the
  clone alone holds are then left behind is reasoned and not shown by a spec. A
  repository that can be read always holds one ref, `HEAD` of its main worktree, also right after
  `git init` and in a bare repository. So the owner confirms exit 2 by `git show-ref --exists
  main-worktree/HEAD`: exit 0 means that the store is read and the ref is absent, and anything
  else is unavailability. The plain name `HEAD` does not serve, because a linked worktree keeps
  its own `HEAD` outside the damaged store. The confirmation costs one process, and only when a
  ref is absent. It does not notice a list of tables that lost some of its lines; git refuses
  such a store or it is the case of NG7. Reading `tables.list` directly was rejected: it ties the
  factory to the layout of git's store. Measured at task 1.27 on hosts' takes: one process for
  each answer "absent", which is 3 of 172 processes for a new task, none of 159 for a resume
  with the branch in the clone, and 2 of 167 for a resume with the branch on origin alone. Linux
  (git 2.56.0) answers as macOS does.
- **A listing of such a store is empty.** `git for-each-ref refs/heads/gnomish` prints nothing and
  exits 0 on the same three stores (measured on macOS at task 1.27), so `G/TaskBranchLister.java`
  would answer that the clone holds no task. The listing is not cut short, it is wholly false,
  and the same confirmation applies: an empty listing is believed only when `main-worktree/HEAD`
  exists, and is unavailability otherwise. A listing that printed at least one ref needs no
  confirmation. A store that lost part of its tables stays NG7. One case of it was seen at task
  1.30: after the list of tables was lost, a fetch that writes a ref makes git start a new list,
  so the listing shows the fetched branch as a row that could not be read and passes over the
  branches the clone alone holds.
- The owner refuses a name that does not start with `refs/`, because `--exists` takes a full name
  and `rev-parse` would search for a short one in several namespaces.
- A consumer keeps its result type, and the refusal propagates through every one of them. No
  consumer turns it into an answer about origin (amended 2026-12-23 at task 1.14). The first
  form of this decision let `TaskBranchLocator`, `RefreshedTip` and `TagBaseFetch` answer their
  own "unavailable", and that answer means "origin did not answer" to its readers:
  `RemoteOutageSignalingTaskBranchGit` and `RemoteOutageSignalingBaseRefGit` open the daemon's
  outage condition on it, the claim is released outside the abort accounting, and only a probe
  of origin closes the condition. With origin alive the task is claimed and released without
  end and no human is called; with no `origin` remote the daemon takes no task at all. The
  thrown refusal reaches `ClaimedRunFailureDispatch.onFailure` as a crashed run: a backoff, a
  count towards the fuse, and a park with git's words, which is what NG8 describes for such a
  clone. A command outside a claim fails with git's words, and the janitor reports the task and
  tries it on the next tick.
- The reader over the bare object store, `GitObjects` in the `gitobjects` module, has another
  process seam and cannot call `RefLookup`. It gains `ref(String)`, the same rule for a full ref
  name, for its two callers that read a ref and act on its absence. `resolveRef` stays what it
  is, a resolver of revisions (`<tip>^`, an object id, `HEAD`).

`G/SalvageImport.java` and `G/HarvestAdmission.java` require the quarantine ref, and
`G/RoundTokenMint.java` requires the tip a round opens on. They derive no absence, and they move to
`RefLookup.id` all the same where they are given a ref name, because a tag of the same name could
stand in for a missing ref.

`G/ResumeBaseResolution.java` resolves a pinned base in a clone without `origin` by `rev-parse` of
the pin's short name, though it is given the pin's kind (found at task 1.11). For a pinned branch
a tag of the same short name answers first, because git searches `refs/tags` before `refs/heads`,
and every failure reads as "does not resolve locally". With the kind `BRANCH` or `TAG` it reads
the full name through `RefLookup.commit`, the rule `ManualResumeLawBinding` follows, and a ref
that cannot be read is thrown, never `ResumeBaseOutcome.Unavailable`, which means an outage of
origin to its readers. A pin with no kind or the kind `COMMIT` stays a revision. The full name of
a base by its kind is spelled in four places today (`ManualResumeLawBinding`, `RemoteBaseRef`,
`TagBaseFetch`, `BaseRefresh`); it gets one owner, a method of `A/port/git/BaseRefKind.java` that
answers the full ref name for `BRANCH` and `TAG` and nothing for `COMMIT` (`fullRefName`). `TaskBranchRefsGateSpec` in `bootstrap` holds that no other main source of `adapters/git`, `application` and `bootstrap` spells `refs/tags/`.

Not changed, each for a stated reason. `G/CommitBaseFetch.java` and the kindless arm of `G/ResumeBaseResolution.java` resolve a revision an operator wrote,
which need not be a ref name. `FactoryRegisterRead.completedBefore`, `G/WorkingCopyCheck.java` and
`G/PendingStateLag.java` resolve an object or a path inside a commit they hold by id.
`G/TaskBranchLister.java` lists refs by `for-each-ref`, and git gives no way to learn that a
listing was cut short; this stays a stated risk.

Two more readers of a name are named exemptions, found at task 6.3. The seed script of a box
(`DockerSeedCloneCommand.java:89`) gives `rev-parse` the word `HEAD`, and its answer goes only into
the text of a refusal that is already decided. The build's own mutation scope
(`build-logic/.../MutationScopeSource.groovy:150`) reads `refs/heads/main`,
`refs/remotes/origin/main` and `HEAD` by name; it is no code of the factory, and a refused read
only widens the scope of the mutation run.

Four more readers, found by the implementer at task 1.7 and verified on 2026-12-23.

- `GitObjects.commit` reads the ref it is about to move through `resolveRef`, and hands the answer
  to `CommitBuilder.checkPrecondition`, where "no commit" means "the ref is absent". A store that
  cannot be read therefore failed the write as `StaleTipException`, "is absent", though nobody
  moved the ref. The ref transaction checks the expected values itself, so no wrong write follows;
  the reason was wrong. It reads through `GitObjects.ref`, and the refusal is thrown as it is.
- `ContainerRunTermination.reconcileRemote` in `bootstrap` reads `ContainerTipReader.localTip`
  after the run's outcome is recorded. A refused read there skips the reconcile and is logged at
  DEBUG with git's reason, as `A/…/TaskBranchReconciliation.reconcile` does on the host since task
  1.7: the reconcile is a safety net behind a push that already ran, and it may not fail a run
  that is already recorded.
- The law of a manually resumed task. `A/ManualResumeLawBinding.java` builds a full ref name,
  `refs/heads/<base>` or `refs/tags/<base>`, so that a tag planted over the branch name cannot
  answer for it, and `LawSources.peel` then gives that name to `rev-parse`. A tag named
  `refs/tags/refs/heads/<base>` answers for a missing branch all the same (measured). `LawBinding`
  gains a fourth member, `AtRef(Path repositoryRoot, String refName)`, built by `atRef`, which
  refuses a name that does not start with `refs/`. `ManualResumeLawBinding` uses it when the pin
  names a branch or a tag, and `LawSources.open` reads it through `GitObjects.ref`. A missing ref
  is the `UsageException` of today, and a ref that cannot be read is the refusal. `atRevision`
  keeps the operator's `--base`, a pin without a kind, and commit ids.
- `HEAD`. Measured on git 2.56.1 in a worktree whose branch was deleted, with a ref
  `refs/tags/HEAD`: `git rev-parse HEAD` prints the tag's commit and exits 0. `RefLookup` gains
  `head(Path)` and `GitObjects` gains `head()`, one rule: `git symbolic-ref --quiet HEAD` exits 0
  and names a branch, which is then read as any ref (a missing branch is "no commit checked out",
  as in a repository with no commit yet); it exits 1 for a detached `HEAD`, which is read by `git
  show-ref --verify HEAD` (measured: it prints the id for a detached `HEAD` and for a worktree's
  own `HEAD`); every other exit is unavailability. Consumers: `G/RoundTokenMint.java`
  (`openOnHead`), `G/HostBranchProbe.java` (`readHead`, and the ancestry question, which is given
  the id read and no longer the word `HEAD`), and `LawSources.checkoutOf`. After this no
  `rev-parse` in the main sources is given a ref name.

Four more places hand the word `HEAD` or a short name to git, found at task 1.12 and measured on
2026-12-23.

- `HostBranchProbe.isOnExpectedBranch` compares the output of `git symbolic-ref --short HEAD` with
  the branch name. With a tag of the same name beside the branch git prints `heads/gnomish/X`, so
  a sound round is taken to have left its branch. It compares the full name, `refs/heads/<name>`,
  without `--short`.
- `WorktreeSalvage.discard` runs `git reset --hard HEAD`. Measured with the branch deleted and a
  ref `refs/tags/HEAD`: the command exits 1 and has already rewritten the working copy to the
  tag's commit. `discard` asks `RefLookup.head` first and runs no reset when no commit is checked
  out or the read is refused, which is a failed discard step as today. The reset keeps the word
  `HEAD` and is not given the id read: `reset --hard <id>` moves the branch, so an id read a
  moment earlier could move a branch back over a commit that landed in between.
- `LawSources.peel` is given the word `HEAD` when a manual run recorded its base without a kind,
  which `BaseRefResolver.LOCAL_HEAD_REF` is. It reads exactly that word through
  `GitObjects.head()`. Every other revision stays a revision.
- The in-box salvage script of `G/EnvironmentSalvage.java` (`git cat-file -e "HEAD:$1"`, `git
  checkout HEAD --`) is not changed. It runs in the box, on a clone the gnome owns and can rewrite
  in any way, so no reading there is trusted, and what leaves the box is judged by the harvest
  admission on the host.

Three more, found at task 1.15 and read in code on 2026-12-23.

- `HostBranchProbe.isOnExpectedBranch` answers `false` for every failure of `git symbolic-ref
  HEAD`, and `HostRoundBoundary.committed` turns `false` into `RangeVerdict.Violated`, "HEAD is not
  on the task branch". A read git refused is then a violation by the gnome, while the same refusal
  of `readHead` one line below is `CannotVerify`. The probe (`headPosition()`, which answers a
  `HeadPosition`, since task 1.22) answers one of three things from `git symbolic-ref --quiet
  HEAD`: on the branch (exit 0 and the full name), off the branch (exit 0 and another name, or a
  confirmed detached `HEAD`), and unread (anything else, or a read that was cut off). Exit 1 is
  not yet a detached `HEAD`. Measured on 2026-12-23, macOS and Linux: a reftable store with no
  `tables.list`, an empty one or no `reftable` directory makes git exit 1 with no text, because it
  takes the store for an empty one, and `git show-ref --verify HEAD` then exits 128. So exit 1 is
  confirmed by `git show-ref --verify HEAD`, as `RefLookup.head` already does: a commit id is a
  detached `HEAD`, and anything else is unread. The question "which ref does `HEAD` name" has one
  owner, `RefLookup.headName`, and the confirmation belongs to it, so the probe and `head` cannot
  differ. Since task 6.2 `RefLookup` is the one door and keeps two helpers of its package, split
  out for the file-size rule: `HeadRead` holds the read of `HEAD`, and `ShownRef` the one call of
  `show-ref --verify` with the parse of its answer. `HostRoundBoundary` answers `CannotVerify` for unread. `BestEffortPush` skips the
  push for unread and says that `HEAD` could not be read, and `MidRoundPushListener` skips its
  poll, as each does today for a refused read of the tip.
- The kindless arm of `G/ResumeBaseResolution.java` hands a pin to `rev-parse` as a revision. A
  manual run without `--base` records the word `HEAD` with no kind, so a tag `refs/tags/HEAD` can
  answer for a missing checkout there too. For exactly that word the arm asks `RefLookup.head`.
  Every other kindless pin stays a revision an operator wrote.
- `GitTransfer.clone` passes `--branch <short name>` for the clone a box starts from, and git
  takes a tag of that name when the branch is missing. It was accepted at first on the premise
  that the branch tip is always read before the clone. The implementer disproved that at task
  1.23: the first box and a new round read the branch, while a continued round, the
  verification box and the boxes of program and judge requests are given a commit and read no
  branch. Measured with the same flags on git 2.56.1: the box is always put on the given commit
  (`git reset --hard "$2"` in `DockerSeedCloneCommand.seedScript`), so the content is never wrong,
  but with a tag in place of the branch `HEAD` is detached and the box holds no branch, or the
  reset fails when the tag is older. The seed script, the one owner of that clone, checks after
  the clone that `git symbolic-ref HEAD` is `refs/heads/<branch>` and fails the step otherwise.
  One line closes every box, where a read of the branch before each clone would leave a window.
- A pin `HEAD` with no kind is answered by origin when the clone has one. `BaseRefresh` asks
  origin for `refs/heads/HEAD` and `refs/tags/HEAD` (`RemoteBaseRef.read`). Measured by the
  implementer on a real clone: with neither ref the resume is refused with the advice to push
  the base, and with a tag or a branch of that name on origin the base is bound to its commit,
  so whoever can create that tag chooses the law of the task. The word names the checkout of the
  clone a manual run started in, and origin holds no such thing. `ResumeBaseResolution` refuses
  that pin when an origin is configured, before any read of origin: the refusal says that the
  task was started from the checkout of a clone with no base named and that origin holds no such
  base. Reading the clone's `HEAD` there was rejected, because the trusted tier never takes a
  law from the clone's local state. The refusal names the way on: `gnomish run --dir=<clone>
  --resume=<task>`, which binds that pin from the clone's checkout (shown on the host by a spec
  at task 1.25). It carries that remedy as a value, and `ResumeBaseReport` prints the remedy of
  the refusal in place of its general ending, "Fix or re-point the base and return the task to
  work", which is false for this pin: it cannot be re-pointed, and a return ends in the same
  refusal. Since task 1.29 the refusal of a base is a value, `BaseRefusal`, with its reason and
  its remedy, `BaseRemedy`, which names the repair alone and has four kinds since task 1.31:
  repair and return (the base is not what is wrong), repair or replace (the base itself is
  wrong), replace (it cannot be repaired), and continue by hand. Every refusal in main sources has a remedy of its own, so the remedy is
  mandatory: a refusal without one does not compile, and the general ending
  (`ParkedBaseTrailer.REPOINT_BASE`) and the form of the refusal with no remedy are removed.
- A remedy names only what an operator can do. Several refusals advise to "correct the base this
  task's pin names". A pin is never re-resolved (stable requirement "The base decision is pinned
  at claim and never re-resolved", scenario "Retargeting a pinned task has no effect"), so no
  supported action corrects it. The two things an operator can do are to restore on origin the
  branch or the tag the pin names and return the task, or to close the task and create a new
  task for the work. The owner decided on 2026-12-24 that a task is not started a second time,
  by the factory or by hand, so the remedy no longer points to the restart steps of
  `docs/releases/v0.2.0.md`; that section of the release notes and the spec that runs it are
  rewritten by `refuse-task-with-gone-branch`. The texts of a resume name these two actions. A refusal of `BaseRefresh` has three readers, and each gets the remedy its
  operator can carry out. What to do without the refused base is said by one owner,
  `A/port/git/BaseRefusalReader.java` (`NEW_TASK`, `PINNED_TASK`, `STARTUP`), and a remedy cannot
  be printed without naming its reader. A new task has no pin yet (`TakeFreshClaim.claim` resolves
  the base before `createTask` records it, on the host and in a box), so naming another base and
  returning the task is true there. A resume has a pin. The startup read takes the branch origin
  itself names as default, so its remedy is to make another branch the default on origin, not to
  edit the configuration.
- The word `HEAD` is no name of a base on origin, for a new task either. Found at task 1.25 and
  measured by the implementer: a base `HEAD` with no kind, from `task-branch.base.default`, from
  a designator in the task under a wide pattern, or from `--base=HEAD`, is refreshed from
  `refs/heads/HEAD` or `refs/tags/HEAD` of origin, and with a branch of that name the fetch
  writes through the symbolic ref `refs/remotes/origin/HEAD` and moves the tracking ref of the
  default branch to a foreign commit. `DefaultBranch` already refuses the word for the default
  branch. The rule gets one owner in `baseref`, beside the syntax of a ref name: `HEAD` names a
  checkout and never a branch or a tag. `BaseRefresh`, the one door to origin for a base,
  refuses it for every kind before origin is asked; `DefaultBranch` and
  `BaseConfigMapper.checkDefault` ask the same rule, so the operator learns of a default `HEAD`
  when the configuration is loaded. A manual run without `--base` is not touched: it records the
  word for the checkout and never reaches the refresh.

Two consequences of `head`. A manual run in place over a directory whose `.git` exists and cannot
be read is refused with git's words, where it ran on without a pinned commit; a directory with no
`.git`, a `.git` that is a file, and a repository with no commit yet still give "no checkout". The
host poll during a round runs two git processes for each event where it ran one, and three when
the branch is missing.

One writer derives an absence the same way, found at task 1.8. `G/TaskBranchCreator.java` takes
every non-zero exit of `git branch <name> <commit>` for "the branch already exists", so a store
that cannot be read tells the operator that the task's branch is taken. After a refused `git
branch` it asks `RefLookup.present`: a branch that exists is `AlreadyExists`, and otherwise the
creation fails with git's own words. A `git branch` that was cut off is a failed creation and
asks nothing, because the cut-off call may itself have created the branch. The advice
`A/GitFreshTaskSupport.java` gives the operator names each remedy with its own cause. The causes
of other refused writes stay as they are (NG9 of the proposal).

*Alternatives rejected:* (0) no mechanism, each reader keeps its own check: the readers stay a
dozen copies of a wrong rule. (1) Treating every failed lookup as unavailable: a missing ref is an
ordinary answer for most of these readers. (2) `git update-ref --stdin` with `verify <ref>` and a
zero id, which fails loudly when the ref exists or cannot be read: it does not tell the two apart
and takes the ref lock for a read. (3) A check of the whole store before the reads, by `git refs
verify`: measured, it passes one damaged store and dies on another (the table of D1).

**D12. A branch the task list could not read is one row.** Found by the implementer at task 1.6
and verified in the code on 2026-12-23. `G/TaskBranchLister.java` reads the pair of every listed
branch through `FactoryRegisterRead.at` and catches nothing, so one refused read fails the whole
list of `gnomish status` and the whole branch pass of `serve`. Before this change a register that
names a missing object, and a register in a store that could not be opened, were read as "no
register" and gave an `Unregistered` row. D1 and D11 made them refusals, so the fault is this
change's own. The stable spec already promises that one bad branch never kills the listing.

- `A/port/git/TaskListRow.java` becomes a sealed type with two records. `Read` carries the fields
  the row has today. `Unread` carries the branch name and the `BranchTipUnavailableException` git's
  refusal was reported with.
- `TaskBranchLister.readRow` answers `Unread` when the read of one branch was refused by git. A
  read that did not run to its own exit, which the exception's `cutOff()` names, is thrown as
  today: a shutdown or a time limit says nothing about one branch, and the enumeration next to it
  already fails the command for the same reason.
- `A/TaskListRenderer.java` prints the row with the branch name in the task column, `Unread` in the
  shape column and "could not be read" with git's reason in the last column. The JSON view carries
  the same words in `shape` and `diagnosis`. The command's exit code is the listing's own, as for
  a `Corrupt` row.
- `A/serve/DeliveredBranchPass.java` handles every `Read` row first and then throws the first
  refusal, so the loop reports it as it reports it today and the other branches are no longer
  held back by it.

The row shows no stage and `0` attempts, as a `Corrupt` row does, because neither was read. The
reason is taken from `BranchTipUnavailableException.reason()`, the message without its opening
words, so the row does not say "could not be read" twice.

`BranchShape` gains no member. A shape is what a branch is, and every reader of a shape switches
over the sealed set, so a member that means "the read failed" would have to be handled by the
take routing and the classifier, where a refused read is thrown and never classified.

*Alternatives rejected:* (0) no mechanism, the list fails: one damaged register hides every other
task from the operator, at the moment the operator looks for what is wrong. (1) A new member of
`BranchShape`: see above. (2) Reading the refusal as `Unregistered`, as before this change: the
row would name a remedy, a fetch, that does not help, and it is the answer FR12 forbids.

**D13. A fetch that failed while origin answers is not an outage of origin.** Found by the
implementer at task 1.16 and measured on git 2.56.1 (2026-12-23): one ref of the clone that names
a missing object, even a ref of no task, makes every fetch that brings new objects fail with
`fatal: bad object <ref>`, because git checks what it received against every ref of the clone.
`git ls-remote origin` still answers. The fetch fails the same way on every later attempt. Other
causes behave alike: a ref standing under the tracking name, a store that cannot be written.

Today the task's touchpoint reports all of them as "origin did not answer". With no tracking ref
in the clone, the locator (`classifyFailedFetch`, before this decision) asks origin, learns that origin carries the
branch, and still answers `BranchLocation.Unavailable`. With a tracking ref it does not ask origin
at all and answers the copy as `OriginRead.Unobserved`, which every write path turns into
`BranchLocationUnavailableException`. Both open the daemon's outage condition and release the
claim outside the abort accounting. A probe of origin closes the condition at once, the task is
claimed again, and no person is ever called.

- **One question decides, and the locator asks it once.** After a touchpoint fetch that ran to its
  own exit, was not refused by object validation, and has an origin configured,
  `G/UndeliveredFetchClassifier.java`, the part of `G/TaskBranchLocator.java` that classifies a
  fetch that did not deliver, asks `RemoteBranchTip.confirmBranch` whether origin carries the branch, with a tracking ref in
  the clone or without one. Only "origin did not answer" (`UNKNOWN`) keeps today's answers, which
  are `Unavailable` and the unobserved copy. A fetch that was cut off keeps today's answers too:
  the unobserved copy when the clone holds one, with origin not asked, and `Unavailable` when it
  holds none, whatever origin then answers. A fetch that exited zero without reporting the branch
  is a fetch that did not deliver, and is classified by the same question.
- **A branch origin no longer carries is not changed here.** Measured by the implementer on a real
  take (2026-12-23): with a tracking ref of a branch origin no longer carries, the fetch fails
  with `couldn't find remote ref`, `UndeliveredFetchClassifier.heldCopy` answers the unobserved
  copy, the take releases its claim outside the abort accounting and the outage condition opens,
  while a clone with no such ref answers `NotFound` to the same origin and routes fresh. Answering
  `NotFound` in both was tried at task 1.19 and stopped: the register left in the clone makes the
  creation of the new branch fail (`UsageException`, "the pair takes no closing commit ...
  (Diverged)", a bare branch stays in the clone), and the second take quarantines the task with
  advice that does not fit. A clone that holds the register alone fails the same way on the
  untouched code, so the defect is older than this change. The fix needs a rule for what the
  clone still holds of a branch that is gone, and it is NG12.
- **"Origin carries it and the fetch did not deliver it" is an answer of its own.**
  `A/port/git/BranchLocation.java` gains `Undelivered(UntrustedText reason)` for a clone with no
  tracking ref, and `OriginRead` gains `Undelivered(String ref, UntrustedText reason)` for a clone
  that holds an earlier copy. The reason carries git's own words. The locator retries both under
  `GitInfrastructureRetry`, as it retries `Unavailable`, so a transfer cut by the network settles
  on the next attempt and only a failure that outlives the budget leaves the locator.
- **A reader shows, a write path refuses.** `G/BranchStateReader.java` and
  `G/UsageHistoryWalker.java` show the earlier copy of `OriginRead.Undelivered` as they show an
  unobserved one, and say why. `GitTaskBranches.classifyShape`, `TaskBranchAdoption.adopt`,
  `DeliveredBranchReader` and the two readers given no copy throw the new
  `A/port/git/BranchUndeliveredException.java`, which names the task and the reason.
  `RemoteOutageSignalingTaskBranchGit` opens nothing for either member and does not catch the
  exception. No handler that releases a claim outside the abort accounting catches it, so a
  claimed take ends in the crash arm of `ClaimedRunFailureDispatch`. `A/ClaimlessDeliveredCleanup.java`
  skips the tick for `OriginRead.Undelivered` as it does for an unobserved copy.
- **The type enforces it.** Both types are sealed, so every `switch` over a location names the new
  members or does not compile.
- **The base refresh already answers a refusal, and its advice stops naming one cause.**
  `RefreshedTip.undelivered` and `CommitBaseFetch.unresolved` ask `OriginProbe` and answer
  `BaseRefreshOutcome.Refused` when origin answers, which parks the task for a person and opens
  nothing. Their sentences say today that the cause is most often a permission, or protocol v0.
  They now give git's words first and name both causes: origin refused to serve the ref or the
  commit, or the clone could not store what origin sent.
- **A fetch that exits zero and leaves no ref stays `Unavailable`** (`RefreshedTip.of`,
  `docs/adr/0006-base-refresh-fetch.md`). Git reported no failure, and a ref the clone cannot read
  is thrown by D11 before this answer is reached. What is left is a ref removed between the fetch
  and the read, which the next attempt settles.
- **The startup read keeps its own event.** `TrustedTierStartup.refresh` turns a refusal of
  `RefLookup` that was not cut off into `DefaultBranchUnboundException` under
  `STARTUP_DEFAULT_BRANCH_UNBOUND` (GF134), with a cause that names the clone's ref and git's
  words. It was reported as an outage of origin before task 1.16 and as a generic failure after
  it. A read that was cut off propagates.
- **The message of `BranchTipUnavailableException` names what was read and the command, and no
  role and no place.** It reads "could not read `<ref>`: git `<command>` ...". The ref may be a
  base branch or a tag. The same exception is thrown for an answer of origin that is not an
  object id (`RemoteBranchTip.tipOf`, `git ls-remote`) and for a salvage import, so the words
  "in the clone", chosen first on 2026-12-23, blamed the clone for them. The command the message
  already carries says where the read was made.

Alternatives rejected. Checking every ref of the clone after a failed fetch names the damaged
ref, and git's message already names it, at the cost of a pass over the whole store. Reading
`bad object` out of git's text is what ADR 0005 and ADR 0006 refuse. Throwing inside `locate`
takes the earlier copy away from `gnomish status` and `gnomish usage`, which may show it.

**D10. A take's failure is classified by its cause, and the repair wrapper names only the
crash category.** Found by the implementer at task 4.4 and verified in the code on 2026-12-22.
The fault is older than this change. D4 adds a path into it, since an adoption can now meet an
outage of origin, so it is fixed here.

`TakeDispositionResume.resumeExisting(TakeOrder, BranchShape)` wraps what escapes the resume of a
branch that is not clean in `BranchRecoveryFailedException`, so that the crash handler can tell a
failed repair from a crash (FR14 of `harden-task-branch-contract`). A parked task is such a
branch (`BranchShape.isClean`). It passes five types through unwrapped, by a list of its own.
`ClaimedRunFailureDispatch.onFailure(TakeOrder, RuntimeException)` classifies by the type it is
handed, and so does `OperatorPreconditionRefusals.kindOf(Throwable)`. A failure that is not on
the list therefore arrives wrapped, matches no arm and falls to the crash arm. That happens to
`BranchLocationUnavailableException`, `DivergedBranchException`, and every operator precondition.
An outage of origin while a parked task is resumed spends an attempt of the abort fuse, and
enough of them park the task for a human. The dispatcher's own comment promises the opposite, and
`TakeClaimLocateOutageSpec` covers only a clean shape.

The decision: the dispatcher is the one classifier. It classifies the cause that a
`BranchRecoveryFailedException` carries, by the same arms as an unwrapped failure, and only its
last arm, the crash, sees the wrapper, which is what gives the attempt its category. The list in
`resumeExisting` is deleted: the wrapper wraps everything that escapes a repair, and nothing
between it and the dispatcher catches one of these types (checked: the only other catch of
`BranchLocationUnavailableException` is inside the git port's `serve` wrapper, below it).

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `ClaimedRunFailureDispatch.onFailure` | The outcome of a failed claimed take, `TakeResult` or the rethrown refusal | The tracker, to release the claim | `application/.../app/TakeDispositionResume.java` (wraps a repair's failure), `application/.../app/take/TakeCrashAbort.java` (reads the category from the wrapper) | The pass-through list in `TakeDispositionResume.resumeExisting` (`UsageException`, `BranchQuarantineException`, `BoundaryViolationException`, `RunEndingRefusal`, `BranchRecoveryFailedException`). The wrapper still does not wrap itself. | A spec that runs every typed arm of the dispatcher under a shape that is not clean and compares the outcome with the clean shape's. |

*Rationale:* the wrapper carries one fact, "this was a repair", and that fact matters to one arm.
Two lists of "failures with a meaning of their own", one at the wrapper and one at the
dispatcher, are what let them drift apart.
*Alternative zero, no wrapper:* the crash handler would lose the difference between a repair that
cannot converge and a process that keeps dying, which a quarantine report states.
*Alternative rejected:* add the missing type to the wrapper's list. The list and the dispatcher
can drift again, and the operator preconditions stay wrapped.
*Alternative rejected:* a separate change. The operator's rule is that a fault met is fixed, and
this change makes the fault easier to meet.

**D9. A hand push the factory advises carries the pair.** Found by the implementer at task 3.3
and verified in the code on 2026-12-22; an older fault, fixed here under the operator's rule.

`ParkDeliveryNotes.behind(String branch)` tells the operator to run `git push origin <branch>`,
and `unverified(String branch, String reason)` to check `git ls-remote origin <branch>` and push
the branch. A park's commit moves the branch with its register, so that push leaves origin's
register behind a closing commit that origin's branch holds. Another clone then refuses the range
and parks the task once (the operator guide of `serve` describes that state and its repair).
`docs/guides/operator-guide-run.md` gives the same command.

The decision: both notes take the task id, from which the branch name follows, and print one
command that names both refs in full, `git push --atomic origin refs/heads/<branch> refs/gnomish-factory/<task>`,
and the unverified note checks both with one `git ls-remote origin refs/heads/<branch>
refs/gnomish-factory/<task>`. The guide says the same.

A fourth place was found at task 3.5. The line of a refused admission
(`AdmissionLine`, the `RangeRefused` case, and the same command in
`docs/guides/operator-guide.md`) tells the operator to remove the range with `git push
--force-with-lease=<branch>:<tip> origin <register>:<branch>`. It moves the branch alone. When
origin's register lags the clone's, it leaves origin's branch on a closing commit that origin's
register does not name. The command becomes one atomic push of both refs to the registered
commit, with the lease named for the branch only: `git push --atomic
--force-with-lease=<branch>:<tip> origin <register>:refs/heads/<branch>
<register>:refs/gnomish-factory/<task>`. The register goes unforced, so it stays when origin
already holds it and moves forward when origin lags. That a lease named for one ref forces no
other ref was checked on macOS and Linux by a spec that runs the printed command against a real
origin. A register that cannot move forward is refused as `(non-fast-forward)`, or as `(fetch
first)` when the clone does not hold its commit, and a branch that moved after the reading as
`(stale info)`. In all three neither ref moves.

The application layer may not spell `refs/heads/` or the register's name
(`TaskBranchRefsGateSpec`, `FactoryRegisterOwnerSpec`). `OperatorAdmission.RangeRefused`
therefore carries the two ref names as one value, filled by `GitOperatorAdmission` from the
owners of those spellings, and `AdmissionLine` prints them.

These four places are the whole class. The hand publication of a lagging register in the `serve`
guide stays as it is: it is the repair of this very state.

*Rationale:* the rule "every push of a task carries the pair" (D25 of
`harden-verification-integrity`) bound the factory's own pushes and not the one it asks a human
to make.
*Alternative zero, no command:* the next touchpoint on that machine delivers the pair by itself.
Rejected: the note exists because a human is about to resume the task elsewhere, and "wait for
this machine" is no action they can take.
*Alternative rejected:* print the two commit ids in the command, as the factory's own push sends
them (D3). A parked task has no writer in that clone, so git resolving two names one after the
other cannot split the pair here, and two ids would lengthen a line that has a size budget.

**D8. An observed location is read from its pair, and carries no ref name.** Found by the
implementer at task 2.4 and verified in the code on 2026-12-22. It is fixed here under the
operator's rule of the same day that a fault met is fixed.

Today `BranchLocation.RemoteTracking(String ref, OriginRead origin)` carries the tracking ref's
name beside the observation, and `GitTaskBranches.classifyShape` matches
`RemoteTracking(String ref, OriginRead.Observed _)`, drops the observation and reads the pair
again through that name (`shapeAt` → `RefTipSource.at`). The reading is one snapshot of the clone
since D1, and still it need not be origin's pair: a third party's plain `git fetch` between the
touchpoint fetch and the reading moves the tracking branch and never the register. The tip then
stands above a parked register and the branch classifies as a foreign range. `TakeWorkRouter` and
`ClaimlessDeliveredCleanup` decide on that shape, and the head the adoption creates comes from the
observation, so the shape and the head can come from two different tips.

The decision:

- `OriginRead.Observed` carries the tip and the register (D4). The ref name moves from
  `RemoteTracking` into `OriginRead.Unobserved`, the one case that still has a ref to show:
  `RemoteTracking(OriginRead origin)`, `Observed(String tip, Optional<String> register)`,
  `Unobserved(String ref, UntrustedText reason)`. An observed location therefore has no name a
  reader could resolve, and the compiler says so.
- `FactoryRegisterRead` gains the reading of two given ids (`observed`): the part of `at` that
  follows the `show-ref`, which names the relation (equal, above, diverged, no register) and
  lives in `G/PairRelation.java`.
- The four readers of an observed location build their reading from the observation:
  `GitTaskBranches.classifyShape`, `BranchStateReader.read` (the `status` display, moved for the
  same reason and for one way of reading), `DeliveredBranchReader` and `UsageHistoryWalker.walk`
  (the `usage` report, found at task 4.6). The last two take the registered commit from the
  observation where they read the register by name.
- An origin without a register. When origin carried no register, the reading takes the clone's
  own register, read once by name, and it may be absent. The clone's register is not a copy with
  no date: a third party's fetch does not write `refs/gnomish-factory/`, and the main spec keeps
  it as the clone's anchor when origin lost its own ("A register origin no longer carries leaves
  no copy behind", "A clone register survives an origin that lost its own"). Reading such a
  location as "no register" would drop that anchor, and an adoption that demanded the clone's
  register to be absent would be refused on every pickup of that task.
  The rule is applied once, where the location is made: `TaskBranchLocator` reads the clone's
  register when origin carried none, and the register that `BranchLocation.OriginRead.Observed`
  carries is the register the location is read at. The readers and the adoption take that one
  value, so the shape and the head stand on the same register, and nothing reads it a second
  time. `OriginObservation.Observed` keeps its meaning, origin's own register, which the replica
  reconciler's arms need.
  A read of the clone's register that git could not answer is unavailability and never "no
  register", as everywhere in this change (FR2). The refusal propagates out of the locate
  (FR14, D11): a claimed take ends in the crash arm, and a display command names the cause.
- An unobserved location is unchanged: a write path refuses it, and a display reader shows the
  tracking ref and says that the fetch did not refresh it (`UnrefreshedTrackingRead`).

*Rationale:* it is D2's own argument one step later. D2 refused to read the tracking refs back
because they are copies with no date, and this reading was the same read-back with one hop
between.
*Alternative zero:* delete the name from an observed location and see what is left. Nothing that
needs it: the adoption's log line can name the ref from the task id.
*Alternative rejected:* keep the read and list it as an exemption. FR3 and G1 would not hold for
the path that routes a pickup.

**D7. A write through the task worktree stands on the reading it began with.** Found by the
implementer at task 1.3 and verified in the code on 2026-12-22. The operator decided the same day
that it is fixed in this change.

Today `WorktreeClosingCommit.commit(Path worktree, String taskId, String message,
Function<RegisterReading, JudgedRange> judge)` and `commitAllowingEmpty` (same parameters) read the
pair themselves, after the caller has prepared the content. The compare-and-swap therefore covers
only the last step. A second writer between the caller's reads and the closing commit goes
unnoticed, and the commit lands on top of its work with content computed from the older state.
`GitTaskRepository.apply` also reads `task.json` and `state.json` by the register's name in two
processes, so the two documents can come from two registered commits. The container end does not
have the fault: `GitObjectsTaskRepository.apply` takes one reading first and holds it to the end.

The decision:

- `WorktreeClosingCommit.commit` and `commitAllowingEmpty` take the `RegisterReading` from the
  caller and no longer read the pair.
- Each caller reads the pair first, before it reads or restores anything at the register:
  `GitTaskRepository` (`apply`, `confirmTerminalWrite`, and the first commit of `createTask`),
  `GitAttemptPersistence.persist`, `WorktreeSnapshot.commit` and `WorktreeSalvage.salvage`.
- What is read at the register is read at the commit the reading named. These take a
  `RegisteredCommit` where they take a task id today: `RegisterBase.show(GitRunner, Path, String
  taskId, String path)` and `carries` (same parameters), `EnvelopeRestore.restore()` (built by
  `EnvelopeRestore(GitRunner, Path, String taskId)`, also through `HostRoundBoundary.restore()`),
  `RequiredTaskJson.atRegisterOf(GitRunner, Path, String taskId, TaskLifecycleEvent)`,
  `RequiredTaskState.atRegisterOf` (same parameters) and `TerminalWriteMarker.clearPending(GitRunner,
  Path, String taskId)`. A reading with no register restores nothing, as a missing register does
  today, and a lifecycle write on it fails as it fails today, because there is no registered
  commit to read the task document at.
- `RegisterBase.carries` asks by `git ls-tree <commit> -- <path>` and no longer by `git cat-file
  -e`. Measured on git 2.56.1: `cat-file -e <commit>:<path>` exits 128 both when the path is not in
  the commit and when the commit or its tree is not in the clone, so "no envelope" and "could not
  look" were one answer, and `EnvelopeRestore.restore` skipped the restore on either. `ls-tree`
  exits 0 with one line when the path is there, exits 0 with no line when it is not, and exits 128
  when the commit or its tree cannot be read. `carries` answers the first two and throws
  `BranchTipUnavailableException` on any other exit.
- A pair that moved since the reading lands nothing. The caller fails as it fails today when the
  closing ref transaction is refused, with that step named. There is no retry: a second writer
  holds the branch, and the container end fails the same way.

Reachability, as far as the code shows it. `gnomish admit` beside a pickup is reachable and
harmless, because the admission commit changes no file. No second writer was found inside one process: the engine
writes a task from one thread. What remains is a holder that lost its claim and still runs beside
the new holder in the same clone. The self-fencing of `RevocationCheckingAttemptPersistence`
stands on the round's write; whether anything guards the lifecycle write was not verified.

*Rationale:* this is the ordinary rule of optimistic concurrency. The version is read before the
work, and the write is refused when the version moved. Reading the version after the work checks
nothing. It is also the rule of the delta ("every decision and every write that needs both values
takes them from one such reading"), and the two media then keep it alike.
*Alternative zero, no host write path:* write the host's lifecycle commits over bare objects, as
the cleanup already is. Rejected here: the task worktree is checked out on the branch, so every
such commit would leave its index and files behind the branch and need a resync. That is the
unification NG6 of the proposal defers.
*Alternative rejected:* a separate change with a non-goal here. The fault was met in this change,
its fix changes the signature that forces all four callers at once, and the operator's rule is
that a fault met is fixed.

A register that cannot be read at the start of a write keeps the outer failure of that write
(found at task 7.1). Before this decision the restore was passed over and the closing commit
failed, so the callers saw `GitPersistFailedException` or `GitSalvageFailedException`. The
reading now comes first and refuses. Each write wraps that refusal in its own type, with
`BranchTipUnavailableException` as the cause, as `GitTaskRepository` answers
`GitTaskRepositoryException`. The callers already handle those types, so this decision changes no
arm of a failure outside the race it closes. One behaviour does change, and it is intended: a
registered commit whose tree cannot be read refuses the restore, where the restore was skipped
without a word (shown by a red scenario on real git at task 7.1).

One owner takes that reading, `G/WriteReading.java` (`begin`), since task 7.4. Three effects
outside the race follow, each intended. When the ref store of the worktree itself is damaged, the
first command to fail is `git show-ref` with exit code 1 and no words of git, so the operator
sees the command and the code where "No such ref: HEAD" stood; the outer type is the same. When
the task has no branch and the worktree stands on another branch, a round commit fails as a
failed write and not as a boundary violation, and the salvage of a clean worktree fails where it
was silent; this is read from the code and no spec holds it. A register that can be read and
names a commit whose tree the clone does not hold is refused by `EnvelopeRestore`.

One rule covers both readings a write begins with, the pair and the tree of the registered
commit, and its line is how the read ended, which `BranchTipUnavailableException.cutOff()`
answers. A read that was cut off, by a deadline or a shutdown, established nothing: it leaves
the write as the bare exception, as the comment of `WorktreeSalvage.salvage` has required since
`fix-envelope-medium` (NFR-R2), when only a cut-off read could arrive there. A read that git
refused after running to its own exit is a failed step of the write: it leaves as the outer type
of that write, with the refusal as its cause. Neither is ever read as "absent". `WriteReading.begin`
and the wrap of `EnvelopeRestore` both follow it. The salvage reads the pair before it asks whether the worktree holds
leftovers, on purpose: without the restore, a worktree in which the gnome committed an edit of
the factory's files looks clean.

What this decision does not close, found at task 7.3: a worktree that stands behind the tip. After
a refused write the worktree lacks what the other writer added, and the next write stages a
deletion of it. This decision makes the first write fail where it overwrote; the second is NG13.
Without a local branch and without a worktree, `apply` and `confirmTerminalWrite` now throw
`GitTaskRepositoryException` where they threw `WorktreeCreationFailedException`; no caller in
`application` or `bootstrap` catches the old type.

A resume in a box reads the same way, found at task 6.1 (2026-12-24, read in code, not
reproduced). `ContainerResumeRunner` reads `task.json` and then `state.json`
(`readTaskJson()`, `readStateOrInitial()`), and each goes through `ContainerTipReader.registered()`,
which finds the register anew. A closing commit that lands between the two gives a decision made
on documents of two commits. It is the duty of this decision, and the list gate of D6 does not see
it, because no branch is read there. `ContainerTipReader` answers both documents from one reading
of the register, at one registered commit. The host reads of `HostResumeMechanics` are checked
for the same and brought to it when they differ. Which writer can land between the two reads is
not settled by the stable specs: a take holds its claim, and a manual `gnomish run --resume`
beside a `serve` is not shown to be excluded. The fix does not depend on the answer.
As built at task 7.4a: both documents arrive as one value, `RecordedTask`
(`application/.../app/port/git/RecordedTask.java`), through `readRecordedTask` of `TaskStoreGit`
and of `SandboxRunSupport`, which replaced the separate reads. The host had the same fault
(`GitTaskStore.readTaskRecord` and `readRecordedState` each found the register anew) and is
fixed the same way. Two behaviours changed with it. A take in a box that finds `task.json`
without `state.json` at the registered commit starts the task at its first stage, as the host
and the manual resume do; it took such a branch for a delivered one before. A `state.json` that
the commit carries and git did not give is a refusal (`BranchTipUnavailableException` on the
host, `GitObjectsException` in a box) and no longer a missing file. A damaged `task.json` is
still read as missing; that is FR5 of `answer-git-questions-once`, for both media.
`ContainerTipReader.recordedIdentities` is left as it is: it reads the pair and then the task's
history reads the register once more, the two results are joined, and a register that moved can
add records and cannot lose one.

### Sync surfaces

D11 adds one declared pair: `RefLookup` with `GitObjects.ref` and `RefLookup.head` with `GitObjects.head` (the rule itself lives in `gitobjects/.../RefRead.java`, which `GitObjects.ref` and `GitObjects.head` call), the same rule ("absent only when git
reports the ref missing") over two process seams. A shared abstraction was rejected because
`gitobjects` is a leaf module that `adapters/git` depends on, and its process seam carries no git
invocation policy of the adapter. Both ends get the `Kept in sync with` comment, and the pair gets
a row in `docs/sync-pair-registry.md`. The change adds no other parallel implementation. D7 touches the host end of four declared pairs:
`GitTaskRepository` with `GitObjectsTaskRepository`, `GitAttemptPersistence` with
`EnvironmentAttemptPersistence`, `WorktreeSalvage` with `EnvironmentSalvage`, and
`TerminalWriteMarker.clearPending` with `GitObjectsTerminalCommits.clearPending`. The container
ends already take one reading first, so they need no mirrored edit; D7 removes a difference
between the ends. The pairs stay declared pairs, and their `Kept in sync with` comments gain the obligation, as
does each pair's row in `docs/sync-pair-registry.md`. The registry holds a row for the
`GitAttemptPersistence` pair only, so the other three get the row they lack. The obligation is "the write stands on the reading it
began with". The rule itself has one owner on both ends, the reading's type: `PairCommitWrite`
and `WorktreeClosingCommit` both take a `RegisterReading`.
*Alternative rejected:* one shared write path for both media (preference 1 of
`manual-sync-pairs.md`). It is NG6 of the proposal.
D1 to D6 touch no declared pair: both mid-round listeners push through `ClosingPush`.

### Single-owner mechanisms

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `FactoryRegisterRead`: `idsAt` (the two ids, never throws), `at` (the ids and their relation), `observed` (the relation of two given ids), with `G/ShownPair.java` and `G/PairRelation.java` | The local pair, `RegisterReading` | A `.git` on the reftable backend, a clone or a worktree of it. No index, no network, no claim. | `G/RefTipSource.java` (and through it `G/BranchStateReader.java`, `G/GitTaskBranches.java`, `G/TaskBranchLister.java`, `bootstrap/.../app/ContainerTipReader.java`), `G/LifecycleRange.java` (and through it `G/GitOperatorAdmission.java`, `G/GitTaskRepository.java`, `G/GitObjectsTaskRepository.java`), `G/HarvestAdmission.java`, `G/WorktreeClosingCommit.java`, `G/ReplicaPairReconciler.java` (which hands its reading to `G/ForeignRangeRetreat.java`), `G/ClosingPush.java` (new), and by D7 the host writers that now read first: `G/GitTaskRepository.java`, `G/GitAttemptPersistence.java`, `G/WorktreeSnapshot.java`, `G/WorktreeSalvage.java` | The two `rev-parse` calls inside `at`, the reading inside `WorktreeClosingCommit`, and the register read by name in `G/RegisterBase.java` and `G/EnvelopeRestore.java` (D7). Exempt, each a single ref: the register alone through `FactoryRegisterRead.registered`, `G/TaskBranchLocator.java` among its callers (D8); the round token minted from the task head as a round opens (`G/RoundBox.java`, `G/SandboxRoundEnvironmentSource.java`), the presence checks in `G/TaskBranchLocator.java`, `G/ReplicaPairReconciler.java` and `G/TaskWorktreeManager.java`, `G/LocalBranchTip.java` (the tip alone, for the delivery fences), `ContainerTipReader.localTip` in `bootstrap` (the tip alone, through the bare-object reader, for the terminal reconcile whose push goes through D3), and the presence check of the head in `G/GitObjectsTaskRepository.java`. | `PairReadBoundarySpec` (D6). The writers take `RegisterReading` as a parameter type, `WorktreeClosingCommit` among them after D7, and the register's files are read through a `RegisteredCommit`. |
| `TouchpointFetch.fetch` | Origin's pair, `OriginObservation` | The network and a clone on the reftable backend. | `G/TaskBranchLocator.java`, `G/ReplicaPairReconciler.java`, and through `BranchLocation.OriginRead.Observed`: `G/TaskBranchAdoption.java`, `G/GitTaskBranches.java`, `G/BranchStateReader.java`, `G/DeliveredBranchReader.java`, `G/UsageHistoryWalker.java` (D8) | The private `tipOf` read-back of the two tracking refs, and the re-read of the tracking ref for an observed location (D8). Exempt: a location whose fetch did not deliver, shown by a display reader that says so (`G/UnrefreshedTrackingRead.java`); the `list` overview and the janitor's enumeration in `G/TaskBranchLister.java`, display only; and `FactoryRegister.dropFetchedCopy`, which deletes the fetched copy of the register under the value it read. | The parameter types (`FactoryRegister.adopt`, `createHead`), the shape of `BranchLocation`, where an observed location has no ref name (D8), and `OriginObservationBoundarySpec`. |
| `G/WriteReading.java` (`begin`), D7 | The reading a write through the task worktree begins with, `RegisterReading`, taken before anything is read at the register | A task worktree of a clone on the reftable backend. | `G/GitAttemptPersistence.java`, `G/WorktreeSnapshot.java`, `G/WorktreeSalvage.java`, `G/SalvageImport.java` (since task 7.5a), `G/LifecycleRange.java` (`read`, and through it `G/GitTaskRepository.java` and the writes on bare objects) | A reading of the pair inside `WorktreeClosingCommit` after the content was staged. No exemption. | The signature of `WorktreeClosingCommit.commit` and `commitAllowingEmpty`, which take the reading, and one line of `PairReadBoundarySpec` for `WriteReading` in place of its four callers. |
| `ClosingPush.push` | The pushed pair, two object ids | The network and a clone. | `G/BestEffortClosingPush.java`, `G/BestEffortPush.java`, `G/FirstPush.java`, `G/LifecyclePush.java`, `G/HarvestAdmission.java`, `G/OriginDelivery.java`, `G/OriginReconciliation.java`, `G/ParkDeliveryFence.java`, `G/RemoteAttemptDelivery.java` | `GitPush.closing(String, RegisterRef)`, the form that takes names. No exemption. | The signature of `GitPush.closing`, which takes ids, and `GitTransferConstructionBoundarySpec`. |
| `TaskBranchLocator.locate` with `G/UndeliveredFetchClassifier.java`, D13 | Why a touchpoint fetch did not deliver, as a member of `BranchLocation`: origin did not answer (`Unavailable`, the unobserved copy), origin carries the branch (`Undelivered`), origin carries none and the clone holds no copy (`NotFound`) | The network and a clone. One `ls-remote` after a fetch that did not deliver. | `G/GitTaskBranches.java`, `G/TaskBranchAdoption.java`, `G/DeliveredBranchReader.java`, `G/BranchStateReader.java`, `G/UsageHistoryWalker.java`, `A/ClaimlessDeliveredCleanup.java`, `A/serve/RemoteOutageSignalingTaskBranchGit.java` | The answer `Unavailable` for a branch origin carries, and the unobserved copy given without asking origin. Exempt: a fetch that was cut off, and the replica reconcile, which continues the run on the clone's pair. | The sealed types `BranchLocation` and `OriginRead`: a `switch` that names no member does not compile. |
| `A/port/git/BaseRefusalReader.java` with `BaseRefusal` and `BaseRemedy`, D11 | What an operator does about a refused base: the repair (`BaseRemedy`, four kinds) and what to do without that base, by reader (`NEW_TASK`, `PINNED_TASK`, `STARTUP`) | Nothing: values. | `A/ResumeBaseReport`, `ParkedBaseTrailer.of`, `A/ResumeLawBinding.java`, `A/FreshClaimBaseFailures.java`, `A/TrustedTierStartup.java`, `A/take/FreshClaimBaseReport.java` | The general ending `ParkedBaseTrailer.REPOINT_BASE`, a refusal with no remedy, and the advice to correct a pinned base. No exemption. | The type: a refusal has no constructor without a remedy, and a remedy has no text without a reader. |
| `baseref/.../CheckoutName.java`, D11 | The rule "`HEAD` names what is checked out in a clone and never a branch or a tag", a yes or no for a name | Nothing: a comparison of a name. | `G/BaseRefresh.java`, `G/ResumeBaseResolution.java`, `baseref/.../DefaultBranch.java`, the configuration mapper `BaseConfigMapper.checkDefault` | The copy of the rule in `DefaultBranch.violation`, and the base `HEAD` handed to origin. Exempt: `LawSources`, which chooses how the revision of a law is read and does not judge the name of a base. | `bootstrap/.../architecture/CheckoutNameOwnerBoundarySpec`, which compares the list of files where a value is compared with the word `HEAD`. |
| `RefLookup` (`present`, `id`, `commit`, `head`, `headName`), with `HeadRead` and `ShownRef` behind it, D11 | One ref of the clone: its presence, its id or its commit, `boolean` and `Optional<String>`; unavailability is thrown | A `.git` of git 2.43 or later (the floor is 2.56). No index, no network, no claim. | `G/FactoryRegisterRead.java` (`registered`, and the confirmation in `idsAt`), `G/TaskBranchLister.java` (the confirmation of an empty listing, `requireNoneListed`), `G/TaskBranchLocator.java`, `G/UndeliveredFetchClassifier.java`, `G/TaskWorktreeManager.java`, `G/ReplicaPairReconciler.java`, `G/FactoryRegister.java`, `G/LocalBranchTip.java`, `G/TagBaseFetch.java`, `G/RefreshedTip.java`, `G/SalvageImport.java`, `G/HarvestAdmission.java`, `G/RoundTokenMint.java`, `G/HostBranchProbe.java`; and its declared twin `GitObjects.ref` and `GitObjects.head` for `ContainerTipReader.localTip` in `bootstrap`, the head's presence check in `G/GitObjectsTaskRepository.java`, `GitObjects.commit` itself, and `LawSources` in `adapters` (`open` of a `LawBinding.AtRef`, `checkoutOf`) | The `rev-parse` of a ref name in each of those files. Exempt, each named in D11: the two resolvers of an operator's revision, the reads of an object or a path by id, and the listing in `G/TaskBranchLister.java`. | `RefReadBoundarySpec` in `bootstrap` (task 6.3; it stands beside `PairReadBoundarySpec`, and both use `SourceSpelling.groovy`): the files that spell `"--verify"` (11), `"show-ref"` (7) and `"rev-parse"` (20) are compared with three lists. The law's ref travels as `LawBinding.AtRef`, a parameter type. |

Identity: the claim "origin receives the pair of one reading" is asserted on the real medium by
`PushedPairIdentitySpec`, which gains the scenario of a transaction between the reading and the
send.

## Risks / Trade-offs

- A listing of task branches can be cut short by a damaged store without an error, because
  `for-each-ref` discards the iterator's error. → Accepted: git offers no signal for it. The
  listing feeds a report and the janitor, where a missing row means less is done, and every
  decision about one task reads its refs through `RefLookup` or the pair's owner.
- A ref block that is damaged and still parses can give a wrong id or a false "missing". The
  reftable format has a checksum for the footer only. → Accepted: no git command can detect it.
  A wrong id fails the object check, the ancestry question, or the compare-and-swap of the write.
- A clone whose ref store cannot be read now ends a claimed run in the crash arm, where some reads
  took it for an absent ref before. → Accepted for this change: the run aborts with git's own
  words, the abort accounting backs off, and the fuse parks the task for a human, which is the
  outcome `BranchTipUnavailableException` documents. NG8 names what would make it an operator
  precondition. The stop of a revoked task is one such run: `A/take/RevocationHandler.java` and
  `ContainerLeftovers.settleRevocation` in `bootstrap` read the register before the stop note and
  the release, so the note is not posted and the claim is left to its time limit. That is the
  declared behaviour of `RevocationHandler.handle`, because a salvage that cannot read the tip
  does not know what to save, and the earlier "no register" could release a task with its work
  unsaved.
- A store that breaks between the container end's check of the branch and its first commit fails
  the creation as a mistake of the operator, with the advice to change the task id. → Accepted:
  the window is one git process wide, and the message still carries git's own words.
- One pass seeing one state is how git's reftable reader works, and git does not promise it for
  `show-ref` in its documentation. → The admission race spec fails when it stops holding, and NG4
  names the change that must measure again. The writers still compare and swap both refs, so a
  torn reading can cost a wrong decision and never a wrong ref.
- `--verbose` makes the fetch print more on standard error. Over HTTP it adds the line
  `POST git-upload-pack (N bytes)` before git's own error, and that line becomes part of the
  reason of a failed fetch that the operator reads. → Accepted: the reason stays git's own words,
  and the recognition of "couldn't find remote ref" was checked to work with the line present.
- amd64 Linux was not measured. → The CI run of this branch is that measurement, and the specs of
  D1 to D4 run there.
- D7 changes the path this project's own factory runs on. → Each of the four callers gets a spec
  that fails on the old code, and the take lifecycle specs run by name in the group's own check.
- A host write that another writer overtook now fails where it passed. → That is the purpose. A
  gnome process that outlived its round and commits late is such a writer, and the round then
  fails with the step named.
- A read cut off by a shutdown while a task is located now ends the run in the crash arm, where
  the locate answered "unavailable" and the claim was released. → Accepted: every other read of
  a tip already ends that way, and NG8 names the split of the exception by cause.
- An inspection of a task whose fetch failed asks origin once more when the clone holds an earlier
  copy, so `gnomish status` offline waits for one more refused connection. → Accepted: the same
  question is already asked when the clone holds no copy.
- A fetch that fails for a cause on origin's side while origin answers, such as a permission on
  one branch, now spends the task's attempts and parks it, where the claim was released without
  end. → Intended: a person is called, with git's words.
- An adoption may fetch twice. → Only when another process moved the register in the same instant,
  bounded at three passes.
