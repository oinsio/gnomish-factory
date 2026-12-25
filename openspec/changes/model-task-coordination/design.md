# Design: model-task-coordination

Path prefixes used below:
`D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`DC` = `D/coordination` (a new package),
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AB` = `application/src/main/java/com/github/oinsio/gnomish/board`,
`PA` = `gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/port/tracker`,
`GH` = `adapters/github/src/main/java/com/github/oinsio/gnomish/adapter/tracker/github`,
`IM` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter/tracker/inmemory`,
`SD` = `sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture`,
`BA` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish/app`,
`BAT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish/adapter/tracker`,
`TF` = `test-fixtures/src/main/groovy/com/github/oinsio/gnomish`.

Line numbers are those of the working copy on 2026-12-24, before the sibling changes land.

## Context

See `proposal.md`, "Why", for the motivation and the evidence. This section holds only what
shapes the approach.

The state this change builds on. It starts after the seven siblings named at the head of
`tasks.md` are archived. Three of them changed what this design touches:

- `answer-tracker-calls-once` gives every reader of the GitHub adapter the whole thread of an
  issue as one list of one comment type (`GH/GithubComments.list`, its design D6), and made the
  guard read and the final write one operation, `TerminalWriteRetry.guarded(Tracker, TaskRef,
  InstanceId, Runnable)` (its design D12).
- `unify-run-ending` moved `ParkReason` to `domain` (its D4), made `GuardedPark` the one park
  (D6), and made `ClaimOutageRelease` the owner of the line of a failed release, with the code
  `CLAIM_RELEASE_FAILED` (D12). It kept the abort record written once and left three releases
  bare (its NG3). Its guarded park also covers the park of a tripped abort fuse, which
  therefore already waits for a dead tracker up to the bound of a final write.
- `own-sandbox-box` introduced `A/sandboxlifecycle/BoxOwner`, the instance and the optional
  claim epoch of a stamp (its D6).

Standing decisions of archived changes that this design keeps, and one it reverses:

| Decision | Owner | Fate here |
|---|---|---|
| The tenure record has one owner, served to the tracker and to the git writers alike | `fix-claim-epoch-fence`, FR4 to FR6 | Kept. The book stays the one record and gains the task as a typed key (D7). |
| A claim-loss record and a beat belong to one tenure, identified by its epoch | `harden-verification-integrity`, D16 | Kept. The pair becomes the one value `Tenure` (D7). |
| Adapters report facts and the core classifies them | `harden-task-branch-contract`, D16 | Kept and carried further: the adapter reports the thread, and every fact is the core's (D4). |
| Without a progress marker the abort count is the "claim-streak" | `fix-abort-progress-reset`, D3, the fallback | Reversed, by name, in D5. Its reason ("a new claim starts fresh") contradicts the stable scenario "Aborts on different instances share one count". |
| The board answers as the feed would, through shared inputs | `add-board-command`, FR2 | Kept, and made true by construction (D11). |
| The abort comment is best effort, and a dead tracker never blocks the abort | `add-tracker-port`, NFR-R2; `add-claim-heartbeat`, D10 ("the abort path is deliberately not wrapped") | Reversed, by name, in D10. Its reason was that the caller needs a result back. The caller still gets one, after a bound. What the rule cost is the abort the fuse counts. |
| The feed never claims a task that occupies a slot of its own instance | `fix-reaper-idle-liveness`, FR2 | Kept. The guard by claim epoch is a second line behind it (D8). |
| The condition task in the tracker is the provider condition's record | `add-subscription-limit-gate` | Not touched. Intake reads a condition in force through one interface (D11). |

## Goals / Non-Goals

**Goals:** the goals G1 to G6 of the proposal. At the level of the design: no rule of
coordination outside `DC`, and no second carrier of a value `DC` owns.

**Non-Goals:** those of the proposal. One more at the level of the design: no class of
`gittransfer`, `gitobjects` or `adapters/git` is edited. `adapters/git/GitTaskBackend` names the
type `ClaimEpochBook`, so the book keeps its class name and its package (D7).

## Domain model

The bounded context is "Task coordination" of the glossary. Its model lives in `DC`.

| Concept | Pattern | Why |
|---|---|---|
| `TaskThread` | Value object | Two threads with the same labels and entries are the same thread. It is read whole and never changed in place: a write goes to the tracker and the thread is read again. |
| `Marker` (sealed, one record for each of the ten kinds) | Value object | A marker is what the factory wrote. Its properties are all there is to it. |
| `MarkerKind` | Value object (enum) | The closed vocabulary. It answers whether a kind ends a tenure. |
| `ClaimFacts`, `BoundaryKind`, `AbortFacts`, `StateLabels`, `ClaimVersion`, `TrackerTaskState` | Value objects | Answers of a thread. They move from `PA` unchanged in shape. |
| `TrackerShape`, `TrackerRecoveryOwner` | Value objects | The classification of a thread. They move from `A/lease`. |
| `ThreadTransition` | Domain service (a table) | "Which labels follow this write" belongs to the domain and to no single thread. |
| `Tenure` | Value object | The task, the instance and the claim epoch are enough for two tenures to be the same holding. |
| `TaskRef`, `InstanceId` | Value objects | Identities of the context. They move from `PA`. |
| The closure reason | A property of `TaskThread` | Why the tracker says a task was closed. It is the tracker's own word, kept as text the core does not interpret. |
| `Intake` | Domain service | "May this task be taken now" needs a thread, the inputs of the invocation and the conditions in force, so it belongs to no single object. |
| `IntakeAnswer`, `IntakeRefusal`, `IntakeSelection` | Value objects | The answer for one task, its reason, and the answers of one queue. |
| `Backoff` | Value object | A base and a cap. It answers the delay after a count. |
| The tracker port | Repository | It loads the thread of a task and stores a write, without the core knowing the storage. |
| The tenure book (`A/lease/ClaimEpochBook`) | Not in `domain` | It is the mutable record of one process. It holds `Tenure` values and decides no rule. |

No aggregate is introduced. A thread is changed by many processes through the tracker, so no
object in one process can guard its invariants. What the model guards is the reading.

**Events and commands.** The commands are the writes of the port: claim, record progress,
record an abort, park, finish, acknowledge a decision, mark held, remove a stale claim, repair
the index, release. The events are the markers: "the task was claimed", "the tenure was
aborted", "the task was parked", "the task was finished", "the stale claim was removed". A
release writes no marker on GitHub, which is why it is a command of the tenure book and not an
event of the thread.

**The state table of a thread.** The state is the tracker shape. "Labels after" is the
content of `ThreadTransition`.

| From | Event | Condition | Marker written | Labels after | To |
|---|---|---|---|---|---|
| Ready, Returned | claim | the claimant's marker has the lowest claim epoch after the last boundary | claim | working | Claimed |
| Ready, Returned | claim | another claim marker has a lower epoch | none kept | working | Claimed by the other |
| Returned | decline | the thread is finished | note | delivered | Finished |
| Claimed | abort | the claim is the writer's tenure | abort | ready | Ready or Returned |
| Claimed | park | the claim is the writer's tenure | park | needs-human | Parked |
| Claimed | finish | the claim is the writer's tenure | finish | delivered | Finished |
| Claimed | stale claim removed | the reaper observed the claim unchanged for the time to live | stale claim removed | ready | Returned |
| Claimed | progress, acknowledgement, held, note | none | that marker | unchanged | Claimed |
| Parked | a human returns the task | none | none | ready | Returned |
| Finished | a human reopens the task | none | none | ready | Returned |
| any | a human closes the task | none | none | closed, with the tracker's closure reason when it gives one | Revoked |
| ClaimPending | index repair | observed unchanged for the grace | index repair | ready | Ready or Returned |
| IndexLagging | index repair | observed unchanged for the grace | index repair | the labels of the open boundary | the shape those labels give |
| ClaimAbandoned | stale claim removed | observed unchanged for the grace or the time to live | stale claim removed | ready | Returned |

The window shapes are entered by a kill, not by an event of the table: a process that dies
between the label and the marker of one write leaves ClaimPending (working label, no claim) or
IndexLagging (a boundary marker, the old labels). ClaimAbandoned is entered when a claim marker
is live on a task that wears the ready label. `Foreign` is entered by labels no rule expects
and is left only by a human.

The three checks of the rule `domain-driven-design.md`. Every shape but Ready has a row or a
kill window that enters it. Every shape but Finished, Revoked and Foreign has a row that leaves
it, and Finished is left by a human's reopening. The pairs with no row: a claim from Parked,
Finished, Claimed, Revoked or a window shape is forbidden, and `ThreadTransition.claimable`
answers so. An abort, a park or a finish from a shape other than Claimed is forbidden, and the
guard of D8 is what refuses it. A human's label edit from any shape is possible and is read as
whatever shape the labels and markers then give.

## Decisions

**D1. The model of coordination lives in `domain`, in the package `coordination`.**

*Context:* driven by FR1, G2, U7. The rule `domain-driven-design.md` says that a rule of the
domain is decided in `:domain`, and for this context `domain` has no place to decide it in.

`DC` is a new package. `gnomish-plugin-api` exposes `:domain` as `api`, so a type that moves
there stays visible to a plugin under a new package name. Moved, with their simple names kept:
`TaskRef`, `InstanceId`, `ClaimVersion`, `ClaimFacts`, `BoundaryKind`, `AbortFacts`,
`RecoveryCause`, `StateLabels`, `TrackerTaskState`, `ConditionIdentity`, `ConditionKey` and
`HumanReply` from `PA`; `TrackerShape` and `TrackerRecoveryOwner` from `A/lease`. `ParkReason`
is already in `domain` (design D4 of `unify-run-ending`). `ClaimEpoch` stays in `D/branch`,
because the git writers stamp it. What stays in `PA`: the `Tracker` and `ConditionTracker`
interfaces, the results of their operations, the condition task types, `TaskSnapshot`, the
designators, and `ClaimEpochSource`.

A new ADR, with the next free number under `docs/adr/`, records the decision that the
audit asked for: `domain` is the model of the factory and not of the pipeline engine alone, and
a bounded context of the glossary gets a package there when it gets its first rule.

*Rationale:* the value types are what the rules are written over. A rule in `domain` over a
type in the plugin API cannot compile, since the API depends on the domain.

*Alternatives rejected:* (0) No model: keep the rules where they are and make the copies call
each other. `GithubAbortFactsReader` already calls `GithubCommentBoundary` for the progress
anchor, and the two still differ in the fallback. A shared helper does not stop a second rule
beside it. (1) The model in a new leaf module `coordination` beside `domain`. It is the
strongest alternative: it keeps `domain` small and gives the context its own build unit. It is
rejected because the plugin API would need a second exposed module, `ParkReason` and
`ClaimEpoch` are in `domain` already, and intake reads `ModelScope` of `D/engine`. A split of
`domain` into modules is a decision for the whole core, not for one context. (2) The model in
`application`, where the rules are today: an adapter cannot depend on `application`, so each
adapter keeps its copy. (3) Keep the types in `PA` and put only the functions in `domain`: the
functions would take and return types the domain cannot see.

**D2. The thread is one value, built by two named factory methods, and it answers by
position.**

*Context:* driven by FR1, FR2, FR3, FR20, NFR-R1, NFR-P2.

```
TaskThread.of(StateLabels labels, List<ThreadEntry> entries)
TaskThread.gone(@Nullable String closureReason)
ThreadEntry = Marker | Reply(HumanReply)
```

`of` is the thread of a task that exists and is open. `gone` is the thread of a task that is
closed or that the tracker does not hold: its labels say "closed", it has no entries, and it
carries the closure reason when the tracker gave one. `of` refuses labels that say "closed",
so a closed task has one spelling. Today the port has a place for this fact, and the first
draft of this design had none: `TrackerTaskState.Gone(closureReason)` is filled by
`GH/GithubTaskFetcher.java:105-108` from the issue's `state_reason` and read by
`A/take/RevocationReason.java:21-23`. The reason stays a `String` that no rule reads, as it is
today, so the vocabulary of one tracker does not enter the core.

Every other component the port returns today was read against the thread
(`PA/TrackerTask.java`, `PA/ReadyTask.java`, `PA/OpenTask.java`, `PA/TrackerFacts.java`,
`PA/TrackerTaskState.java`). The snapshot and the designators stay beside the thread. The
abort facts, the finished and returned facts, the tenure boundary, the claim with its version,
the held fact and the labels are answers of the thread. The holder of a working task with no
live claim is today the instance of the last claim marker
(`GH/GithubTaskFetcher.java:129-137`), which is the dead claim of `claim()`. The closure reason
was the one fact with no place.

`Marker` is sealed. Every record carries the instance that wrote it, the writer's time and the
claim epoch it was stamped with, when it has one. The kinds add: `Claim` its `ClaimVersion`;
`Abort` its `RecoveryCause`; `Park` its `ParkReason`; `StaleClaimRemoved` the claim epoch of the
tenure it removed, when it names one; `Held` its `ConditionIdentity`; `Finish`, `Progress`,
`Acknowledgement`, `Note` and `IndexRepair` nothing more. The text of a marker and of a reply
stays `UntrustedText` with the provenance the adapter gave it (NFR-S1).

The questions: `claim()`, `openBoundary()`, `tenureBoundary()`, `returned()`, `finished()`,
`heldBy()`, `abortFacts()`, `parkReason()`, `closureReason()`,
`repliesSinceAcknowledgement()`, `shape()`, `state()`, `heldUnder(Tenure)`. Each is one pass
or less, and the value computes the positions
of the last boundary, the last claim and the last progress marker once, at construction.

The order is the order of the list, which is the posting order of the tracker. The writer's
time is read in two places only: it is shown to a human, and `abortFacts()` reports the time of
the last abort for the backoff deadline.

*Rationale:* the two holder rules of the GitHub adapter differ in exactly this. One orders by
position and the other by the writer's clock.

*Alternatives rejected:* (0) No value: one static function for each question over a list of
markers. The questions share three positions, and a caller that holds a list can still write
its own loop over it. (1) A thread that carries only markers, with the replies read by a
second call. `collectDecisions` would then keep its own rule in each adapter, which is one of
the twelve copies. (2) A thread built by a public constructor that an adapter may subclass or
wrap: the two factory methods are the only entrances, so no adapter can hand in a thread that
answers differently. (3) The closure reason as a sixth component of `StateLabels`: the labels
are the index of the markers, and a reason is no label. (4) The closure reason beside the
thread, as a component of `TrackerTask`: `state()` could then not answer "gone, and why" by
itself, and a second carrier of a coordination fact would exist.

**D3. Where each copied rule goes.**

*Context:* driven by FR1, FR3, FR4, FR8, FR9, G2. This is the take-up of NG1 of
`answer-tracker-calls-once`.

| Rule | GitHub copy today | In-memory copy today | The one rule, in `DC` | Whose behaviour changes |
|---|---|---|---|---|
| The marker kinds | `GH/GithubMarkerKind.java:46-56` | `IM/CorrespondenceEntry.java:78-90`, with `HEARTBEAT` | `MarkerKind`, ten kinds. A beat is no marker: it changes the version of the claim marker. | The in-memory log entry `HEARTBEAT` is deleted. |
| Which kinds end a tenure | `GH/GithubClaimComment.java:158-162` | `IM/TrackedTaskFacts.java:148-152` | `MarkerKind.endsTenure()` | none |
| Kind to boundary | `GH/GithubTrackerFacts.java:114-121` | `IM/TrackedTaskFacts.java:82-89` | `MarkerKind.boundary()` | none |
| The latest boundary unless a claim follows | `GH/GithubTrackerFacts.java:76-90` | `IM/TrackedTaskFacts.java:62-67` | `TaskThread.openBoundary()` | none |
| The boundary of the last tenure | `GH/GithubHistoryFactReader.java:70-77` | `IM/TrackedTaskFacts.java:76-78` | `TaskThread.tenureBoundary()` | none |
| Returned | `GH/GithubHistoryFactReader.java:56-57` | `IM/TrackedTaskFacts.java:173-177` | `TaskThread.returned()` | none |
| Finished | `GH/GithubHistoryFactReader.java:61-62` | `IM/TrackedTaskFacts.java:187-190` | `TaskThread.finished()` | none |
| The claim: live, dead, none | `GH/GithubTrackerFacts.java:57-66`, `GH/GithubClaimComment.java:100-112` | `IM/TrackedTaskFacts.java:49-58` | `TaskThread.claim()`, the GitHub rule (FR3) | The in-memory adapter. A claim marker it removed is gone from its thread, so a released task reads "no claim" or an older dead claim, as on GitHub. |
| The holder for `fetchTask` | `GH/GithubCommentBoundary.java:46-73`, by the writer's time | none | deleted. `state()` names the instance of `claim()`. | `fetchTask` on GitHub. It names the holder the listing names. |
| The winner of a claim race | `GH/GithubClaimWindow.java:57-68`: the lowest comment id after the last boundary | `IM/InMemoryWriteOps.java:33-35`: refused whenever the state is working | `TaskThread.claim()`: the claimant won when its marker is the live claim | The in-memory adapter. A task that wears the working label and has no live claim is claimed there, as on GitHub. |
| A beat is taken only for the beater's own claim | `GH/GithubHeartbeat.java:86-88`: the live claim names the adapter's configured instance | `IM/ClaimLeases.java:62-71`: any live claim is beaten, because `heartbeat(TaskRef, String)` does not say who beats | `TaskThread.heldUnder(Tenure)`, the question of D8. The operation becomes `heartbeat(Tenure, String)` (D4). | The in-memory adapter: a beat for a claim another instance took answers "claim gone". GitHub compares the claim epoch too, which no reachable thread tells apart from today (D8). |
| One held marker for each tenure | `GH/GithubMarkerWriter.java:111` (`writeHeld`): the marker identity scoped by the tenure makes a second mark an update of the first comment | `IM/TrackedTaskFacts.java:112` (`heldOfLiveClaim`), called at `IM/InMemoryWriteOps.java:128`: a walk over the entries | none in `DC`. No question of a thread depends on how many held markers one tenure left: `heldBy()` reads the latest. It is the idempotency of the write, which belongs to the medium (D6). | The in-memory adapter keeps the position of the held entry with its stored claim and walks nothing. The contract suite pins the result on both adapters (D13). |
| Held, unless a claim followed | `GH/GithubHeldFact.java:40-75`, by tenure | `IM/TrackedTaskFacts.java:97-102`, by position | `TaskThread.heldBy()`: a claim marker follows, or a later marker names a tenure newer than the held marker's own | The in-memory adapter, which gains the tenure half. |
| The labels after a boundary | `GH/GithubIndexRepair.java:146-153` and five write sites | `IM/ClaimLeases.java:133-142` and `IM/InMemoryWriteOps.java` | `ThreadTransition` (D6) | none |
| Replies since the acknowledgement | `GH/GithubDecisions.java:44-56`, by position | `IM/TrackedTask.java:166-172`, by time | `TaskThread.repliesSinceAcknowledgement()`, by position | The in-memory adapter. |
| The abort count | `GH/GithubCommentBoundary.java:101-114` and `GH/GithubAbortFactsReader.java:100-102`. Both choose the latest progress marker by the writer's time (`GH/GithubCommentBoundary.java:131-145`). | `IM/TrackedTask.java:141-158`, a counter | `TaskThread.abortFacts()` (D5), with the latest progress marker by position | `fetchTask` on GitHub. Both GitHub readers for a thread whose progress markers were stamped out of order. |
| The park reason of an awaiting task | `GH/GithubParkReason.java:40-50`, throws when none | `IM/TrackedTask.java:49`, a field | `TaskThread.parkReason()`, optional (FR6) | Both: no read fails for a missing park marker. |
| The phrase of the observed shape in a repair marker | `GH/GithubIndexRepair.java:123-128` | `IM/ClaimLeases.java:120-125` | `TrackerShape.repairPhrase()` | none. The declared pair is dissolved (D14). |

The held rule is stated over tenures, not over comment ids. On GitHub a claim epoch is the id
of the claim comment, and "a later marker names a tenure with an epoch above the held
comment's id" (`GH/GithubHeldFact.java:54`) is the same test as "newer than the tenure the held
marker was written under" for every thread a holder writes while it holds the claim. They
differ for a held marker that a lapsed holder wrote after another instance had claimed. The
rule of `DC` then reads the task as not held, which is right, since the claim of the other
instance followed.

Every row of the table was read against both copies on 2026-12-24. Three rows were added or
corrected by that reading: the beat, the held marker of a tenure, and the refusal of a claim.
The progress marker chosen by time was added to the row of the abort count.

*Alternatives rejected:* (0) No change of place: declare the two adapters a pair and place the
marker `Kept in sync with` at both ends. The rule `manual-sync-pairs.md` allows a declared pair
only when the ends share no classpath by design. Both adapters see `domain`. (1) Keep the
in-memory rule for a dead claim and change GitHub. The in-memory rule reads a log that keeps a
claim entry after the claim was removed. No tracker has such a log, so the rule describes the
test double and not a medium.

**D4. The port delivers the thread, and the adapter concludes nothing.**

*Context:* driven by FR8, FR19, G2, U6.

| Operation | Today | After |
|---|---|---|
| `fetchTask` | `TrackerTask(ref, snapshot, state, abortFacts, finished, designators, tenureBoundary)` | `TrackerTask(ref, snapshot, designators, thread)` |
| `listReady` | `List<ReadyTask>`: `(ref, abortFacts, returned, finished, title, claim, heldBy)` | `List<ListedTask>`: `(ref, title, thread)` |
| `listOpen` | `List<OpenTask>`: `(ref, state, claimVersion, title, facts)` | `List<ListedTask>` |
| `repairIndex` | `(TaskRef, TrackerFacts observedFacts)`, returning `RepairIndexResult.Repaired(TrackerFacts facts)` or `Unchanged(TrackerFacts facts)` | `(TaskRef, TaskThread observed)`, returning `Repaired(TaskThread thread)` or `Unchanged(TaskThread thread)`. The accessor `facts()` of the result becomes `thread()`. |
| `heartbeat` | `(TaskRef ref, String progressPayload)` | `(Tenure tenure, String progressPayload)`. The adapter reads the thread and beats only when `thread.heldUnder(tenure)`. |
| `removeStaleClaim` | `(TaskRef, ClaimFacts observedClaim)` | unchanged in shape. `ClaimFacts` is the moved type. |
| `collectDecisions` | `List<HumanReply>` | unchanged in shape. Each adapter returns `thread.repliesSinceAcknowledgement()`. |

`ReadyTask`, `OpenTask` and `TrackerFacts` are deleted, with their delegating constructors and
the converter `OpenTask.derivedFacts` (`PA/OpenTask.java:87-95`). The readers of the repair's
result are `A/lease/Reaper.java:249` and the record `A/lease/TrackerRepair.java:22`, which
carries a `TaskThread` in place of its `TrackerFacts`. A task that is closed or does not exist
is delivered with `TaskThread.gone(reason)` (D2). On GitHub the reason is the `state_reason` of
a closed issue, and none for an issue that does not exist or that wears the condition label
(`GH/GithubTaskFetcher.java:101-108`).

Why `heartbeat` changes. The in-memory tracker is one object shared by every instance of a
spec and knows no instance of its own, so it cannot hold the rule "only the beater's claim"
under the present signature. The GitHub adapter can, because it is built with one instance.
With the tenure in the call, both adapters ask the same question the guard asks (D8), and the
caller already holds the tenure (`A/lease/HeartbeatBeater.java:67`, fed by `HeldClaims`,
D7). The operation changes in task 5.7, after the tenure and `heldUnder` exist.

The two repairs are planned by the core. `TaskThread.staleClaimRemoval(ClaimFacts observed)`
answers "nothing to do, the claim moved" or a plan: the claim marker to remove, the marker to
write, the labels after. `TaskThread.indexRepair(TaskThread observed)` answers the same way. An
adapter reads the thread again, asks, and carries the plan out in the order its medium needs.
The order stays the adapter's, because it is the crash consistency of that medium, which
`tracker/github-tracker` specifies ("Stale-claim removal physics").

*Rationale:* a type with no field for a holder cannot carry a wrong holder. The contract suite
(D13) then checks the mapping, which is the one thing an adapter can still get wrong.

*Alternatives rejected:* (0) Keep the record types and fill their fields from the thread
inside each adapter. Every adapter author would call the right function by convention, and the
GitHub adapter shows how that ends. (1) Deliver the thread beside the old fields for one
version. It is the strongest alternative, because a plugin author could move in two steps. It
is rejected because the plugin API takes a breaking version in this series in any case, and
for as long as both are delivered a reader can pick the old field. (2) A port method that
returns raw comments and labels of the medium: the core would then parse the GitHub marker
format. (3) Keep `heartbeat(TaskRef, String)` and give the in-memory tracker an instance: it
would be a second tracker object for each instance of a spec over one shared store, built to
keep one signature, and the beat would still compare the name alone.

**D5. The abort count has one rule, and the "claim-streak" is removed.**

*Context:* driven by FR4, G3, U1, UX3, NFR-O3. This reverses the fallback of design D3 of
`fix-abort-progress-reset`.

`abortFacts()` counts the abort markers after the latest progress marker by position, and all
of them when there is none. The recovery share and the time of the last abort are folded in
the same pass.

Why the streak is wrong, in one story. The fuse threshold defaults to 3
(`D/pipeline/TrackerConfig.java:39`). `AbortHandler` parks when `count + 1` reaches it, and it
reads the count from `fetchTask`. The streak rule scans back from the newest claim and stops at
the first marker of another instance. `InstanceId.generate` runs once per process. So under a
cron-driven `take` every run reads zero, and the fuse cannot trip. The listing meanwhile counts
every abort, so the backoff of the same task grows to its cap.

What changes for an operator: on GitHub a task reaches the fuse after the configured number of
aborts by any instances. The release notes say so (NFR-O3). The in-memory adapter and the
listing already count this way, so no spec on them changes its number.

A park marker does not reset the count. Q1 of the proposal puts that to the owner with the
story of a task returned after a fuse trip.

*Alternatives rejected:* (0) No count in the thread: the fuse counts in the process. A fuse
must survive the process, which is why it is in the tracker (NFR-R3 of `add-tracker-port`).
(1) Make the listing use the streak rule too, so that both agree on the smaller number. It is
the strongest alternative, because it changes no behaviour of `fetchTask`. It is rejected
because the stable scenario "Aborts on different instances share one count" then stays false,
and because the streak cannot be read for a ready task at all: it is defined from the newest
claim of a working task. (2) Count by the instance name without its suffix: two machines with
one configured name would share a streak, and the name is diagnostic by its own definition.

**D6. One transition table, one marker codec for each medium, and the identity of a marker
has one owner.**

*Context:* driven by FR7, FR10. This is the take-up of NG2 of `answer-tracker-calls-once`.

`DC/ThreadTransition` is the table of the domain model above: for a marker kind it answers
the `StateLabels` that follow, or "no label moves". `claimable(TrackerShape)` answers whether a
claim is possible. Its readers are the writes of both adapters and the plan of the index
repair.

In the GitHub adapter:

- A new `GH/GithubThreadReader` turns `List<GithubComment>` and the label names of an issue
  into a `TaskThread`. It is the only class that maps a `ParsedMarker` to a `Marker` and a
  comment with no marker to a `Reply`. A marker it cannot map (an unknown kind, an unknown park
  reason word, an unknown recovery cause) is left out with the existing warning
  `MARKER_COMMENT_DROPPED`. `GH/GithubMarker.parse` already does this for a kind it does not
  know (`GH/GithubMarker.java:166-173`); the park reason joins it and `ParkReason.valueOf` at
  `GH/GithubParkReason.java:44` goes. The reader also builds the thread of a closed or absent
  issue, `TaskThread.gone(stateReason)`, so `GH/GithubTaskFetcher` builds no thread itself.
- A new `GH/GithubMarkerIdentity` owns the scope of a marker and the identity `kind@scope`. It
  replaces the five spellings: `GH/GithubMarkerWriter.java:121-122` and `:139-140`,
  `GH/GithubDecisions.java:71-73`, `GH/GithubStateWrites.java:121-122`,
  `GH/GithubStaleClaimRemoval.java:202-204`, `GH/GithubIndexRepair.java:131-136`, and the
  reading at `GH/GithubMarkerWriter.java:165-172`. The fallbacks stay different for each kind
  on purpose, and they are now the arms of one function. The identity is the key of the upsert
  of a comment. That makes it a fact of the GitHub medium, so it stays in the adapter.
- `GH/GithubStateLabels` maps `StateLabels` to label names and back. `GH/GithubStateWrites`,
  `GH/GithubStaleClaimRemoval`, `GH/GithubClaimLease` and `GH/GithubIndexRepair` ask
  `ThreadTransition` for the labels and `GithubStateLabels` for their names. The bare label
  strings of `GH/GithubStateWrites.java:67-81`, `GH/GithubStaleClaimRemoval.java:83-95` and
  `GH/GithubOpenQuery.java:73-74` go.

Deleted classes of `GH`, with their callers (from a grep over production sources) and the
carrier of each duty:

| Class | Callers today | Duty | Carrier |
|---|---|---|---|
| `GithubCommentBoundary` | `GithubTaskFetcher`, `GithubAbortFactsReader` | the holder and the abort count for `fetchTask`; the progress anchor | `TaskThread.claim()`, `abortFacts()` |
| `GithubTrackerFacts` | `GithubOpenQuery`, `GithubFeedQuery`, `GithubIndexRepair`, `GithubStaleClaimRemoval`, `GithubHistoryFactReader`, `GithubTaskFetcher` | claim, open boundary, kind to boundary, the placeholder holder `unknown` | `TaskThread`, `MarkerKind.boundary()`. The placeholder is deleted: a working state names an optional instance (D9). |
| `GithubAbortFactsReader` | `GithubFeedQuery`, `GithubTaskFetcher` | the abort fold for the listing. Its fetch went to `GithubComments` in the sibling. | `TaskThread.abortFacts()` |
| `GithubHistoryFactReader` | `GithubFeedQuery`, `GithubTaskFetcher` | returned, finished, tenure boundary | `TaskThread` |
| `GithubHeldFact` | `GithubFeedQuery` | the held fact | `TaskThread.heldBy()` |
| `GithubParkReason` | `GithubTaskFetcher`, `GithubOpenQuery` | the latest park reason, and a throw when there is none | `TaskThread.parkReason()`; the throw is deleted with its reason (FR6) |
| `GithubClaimWindow` | `GithubClaimLease` | the winner of a race; the duplicates of this attempt's own identity | `TaskThread.claim()` for the winner. The duplicates are found by `GithubMarkerIdentity` over the comment list, inside `GithubClaimLease`. |
| `GithubClaimComment` | `GithubClaimWindow`, `GithubHeartbeat`, `GithubOpenQuery`, `GithubFeedQuery`, `GithubIndexRepair`, `GithubStaleClaimRemoval`, `GithubHeldFact`, `GithubTrackerFacts` | parse to candidates; resolve the live claim; the last claim; the boundary set; `versionOf` | `GithubThreadReader` for the parse and for `versionOf`, which stays the one place that mints a `ClaimVersion` from a comment id. The other three are `TaskThread`'s. The heartbeat and the removal find the comment to edit or delete by the marker id of the live claim's version. |
| `GithubCommentParser` | `GithubFeedQuery`, `GithubAbortFactsReader` | comments to parsed markers | `GithubThreadReader` |

*Alternatives rejected:* (0) No table: each write keeps its label. Seven write sites and the
repair then name a label each, as today. (1) The identity of a marker in `domain`. It would put
the idempotency key of one medium into the model. The in-memory adapter needs no key, since its
writes are atomic.

**D7. A tenure is one value, the book is the one record, and it is keyed by the task.**

*Context:* driven by FR11, G4, NFR-R2. This is the take-up of NG11 of `own-sandbox-box`.

`DC/Tenure` is `(TaskRef task, InstanceId holder, ClaimEpoch epoch)`.

The book keeps its class name and package, `A/lease/ClaimEpochBook`, because
`adapters/git/GitTaskBackend.java:47` and `:74` name the type and this change edits no git
code. Its map becomes `Map<TaskRef, Tenure>`. Its writers pass a tenure: `issued(Tenure)`,
`ended(Tenure)`. It answers `held(TaskRef)` with an optional tenure, and it still implements
`ClaimEpochSource.epochFor(String)` for the adapters that stamp an epoch, by the task id of the
ref. `liveTenures()` returns the tenures as they are.

The second map and the three private pairs go:

| Today | After |
|---|---|
| `A/lease/HeldClaims.java:31`, a map from `TaskRef` to `ClaimEpoch` | a set of `Tenure` in insertion order. It answers "which tenures are beaten", which is another question than the book's. It is given each tenure by the claim choke point, which read it from the book. |
| `A/lease/HeldClaim.java` | deleted. Its two callers, `HeldClaims` and `InstanceHeartbeat`, hold `Tenure`. |
| `ClaimBeat.epochOf(TaskRef)`, `InstanceHeartbeat.java:209-211`, `HeldClaims.java:82-86` | deleted. Their one reader, `A/serve/ServeShutdown.java:130-132`, asks `book.held(ref)`. |
| `A/lease/ClaimLossFlag.java:173`, a private pair | the flag is keyed by `Tenure` |
| `A/lease/LiveTenures.java:72`, a private pair keyed by the sanitized task key | a set of `Tenure`. `holds` takes the box's task key and a `BoxOwner` and asks the mapping of D9. |
| `ClaimBoundaryCheck` reads `epochs.epochFor(ref.id())` (`A/take/ClaimBoundaryCheck.java:79`) | it is handed the `Tenure` of the run |

Why the shutdown may ask the book alone. The beat is registered after `fetchTask`, later than
the claim, and it is unregistered in the same `finally` that ends the tenure in the book
(`A/TakeClaimAndWork.java:163-173`). So whenever the beat knows a tenure, the book knows it
too, except between a release and that `finally`, where the book has ended the tenure and the
beat still lists it. In that window the shutdown today marks a released tenure as lost, which
nothing reads. After this change it marks nothing.

The existing type `A/ClaimTenure` (the beat and the loss flag as one value) is renamed
`ClaimLiveness`. It is the liveness view of a tenure and does not carry one, and the glossary
may not have two meanings for "tenure" (D17).

*Alternatives rejected:* (0) No second holder of tenures at all: the heartbeat beats what the
book holds. It is the strongest alternative, because it leaves one collection. It is rejected
because the book ends a tenure at a release while the run goes on, and the heartbeat must also
answer "which claims are beaten live" as an empty set once its thread died
(`A/lease/LiveClaims.java`). The two sets differ on purpose. What must not differ is the value
they hold, and that is now one type. (1) Rename the book to `TenureBook`: one git file would
change for a name. (2) Key the book by the sanitized task key, as the sweep reads it: the
sanitizing is a rule of box names, and a task id that does not sanitize would have no tenure.

**D8. "Still ours" is a question to the thread, asked with the tenure.**

*Context:* driven by FR12, NFR-R2. It judges NG3 of `fix-claim-epoch-fence`.

`TaskThread.heldUnder(Tenure)` is true when `claim()` is live, names the tenure's instance and
carries the tenure's claim epoch.

- `A/take/TerminalWriteRetry.guarded` takes `(Tracker, Tenure, Runnable)` in place of
  `(Tracker, TaskRef, InstanceId, Runnable)`. Its private guard reads `fetchTask` and asks
  `heldUnder`. Its results do not change.
- `A/take/ClaimBoundaryCheck.ours` (`:126-128`) asks the same question of the thread it
  fetched.
- Both adapters ask it before they take a beat (`heartbeat(Tenure, String)`, D3 and D4).

The read is the one request of today. Only the comparison changes, from the name to the name
and the epoch.

This is a second line of defence, and it is unreachable in operation today. The first line
is the feed: `A/serve/FeedCycle.java:170-185` skips a ready task that still occupies a slot of
its own instance, by the stable requirement "Scheduler runs N slots over the existing take
cycle" of `serve/factory-serve`, and a `take` process runs one task. So no process holds two
tenures of one task at once. The skip stays as it is. The comparison by epoch is kept because
the first line is a rule about the order of the feed's work in another package, and its own
comment says the fence cannot tell the two tenures apart. A guard that is right only while
another component keeps its order is the dependency this change removes. Its spec therefore
drives the guard directly with two tenures of one instance and does not go through the feed
(task 1.8).

*Rationale:* a `serve` process is one instance for all its slots. After a reap and a second
claim of the same task by the same process, the name matches for both tenures and only the
epoch tells them apart.

*Alternatives rejected:* (0) No guard by epoch: rely on the feed's skip and on the loss flag,
which is keyed by the tenure already. It is the strongest alternative, because nothing
reachable differs. It is rejected because the flag is set by the beat, the guard exists for
the case in which the beat has not noticed yet, and the skip is a rule of another component.
(1) Fence the write itself with the epoch. GitHub has no conditional
comment, so the write cannot be refused by the medium (NG9 of the proposal).

**D9. The logical state is one projection, a box owner and a tenure are mapped in one place.**

*Context:* driven by FR5, FR6, FR13, UX4.

`TaskThread.state()` is the one function: gone when the labels say closed, with the closure
reason of the thread (D2, FR20), and otherwise by the labels in the order working,
needs-human, delivered, ready, which is the order of `GH/GithubTaskFetcher.java:139-157`.
`TrackerTaskState.Gone` keeps its component `closureReason`, and
`A/take/RevocationReason.java:21-23` reads it as today. `TrackerTaskState.Working` carries an
optional instance in
place of a non-blank text, and `AwaitingHuman` an optional `ParkReason`. The placeholder
`unknown` and the throw for a missing park marker both go.

`TaskThread.shape()` is the classification that `A/lease/TrackerShapeClassifier.java:44-86`
holds today, moved with one change: a ready thread is `Returned` when the thread is returned or
finished. Today that is worked out by a converter from two booleans
(`A/lease/TrackerObservation.java:63-65`), which is deleted. `TrackerShapeClassifier` is
deleted. Its callers are `A/lease/TrackerObservation.java:55` and
`A/sandboxlifecycle/TenureOwnershipPass.java:86`, and both ask the thread. Its one duty is the
classification, and `TaskThread.shape()` carries it.

The readers after this change:

| Reader | Asks |
|---|---|
| `A/TakeDisposition.java:92-105`, `A/take/RevocationReason.java` | `state()` |
| `A/lease/Reaper.java`, `A/lease/StalenessMemory.java`, `A/lease/TrackerRepair.java` | `shape()`, `claim()` |
| `A/sandboxlifecycle/TenureOwnershipPass.java` | `shape()` of the open tasks it is given |
| `AB/BoardModel.java`, `AB/WorkingRow.java`, `AB/json/BoardJsonMapper.java` | `shape()`, `state()`, `claim()` |
| `A/take/ParkLanding.java`, `A/take/FinishLanding.java` | `tenureBoundary()` |

`A/sandboxlifecycle/BoxOwner` gets the mapping in both directions: `BoxOwner.of(Tenure)` gives
the owner a box of that tenure is stamped with, and `tenureOn(TaskRef)` gives the tenure an
owner with a claim epoch names for a task, and nothing for an owner without one. `SD/RunOwnership.presentOwner()` builds
its owner from the book's tenure through the first. `LiveTenures.holds` uses the second. They
stay two types because they are two facts. A box of a manual run has an owner and no tenure,
and a tenure exists before any box.

*Alternatives rejected:* (0) No state type: every reader asks the shape. The take and the
revocation text need "who works on it" and "why is it parked", which the shape does not carry
for a window shape. (1) One type for the owner of a box and a tenure. It would need an optional
epoch and an optional task, and each reader would test which half it has.

**D10. One owner releases a claim, and the abort record is a guarded final write.**

*Context:* driven by FR14, FR15, NFR-R4, NFR-O2. This is the take-up of the thread and tenure
half of NG3 of `unify-run-ending`.

`A/ClaimOutageRelease` is the owner of a release after `unify-run-ending`. It gets two entries
more, and its private `releasePlain` ends the tenure in the book whether the tracker took the
release or not:

| Bare release today | Policy for a failure today | After |
|---|---|---|
| `A/ClaimedRunFailureDispatch.java:212-219` | added as suppressed to the failure that ends the invocation | `ClaimOutageRelease.afterFailure(...)`: the one ERROR line, and the caller rethrows its failure unchanged |
| `A/take/RevocationHandler.java:87` | escapes into the crash arm: the abort protocol, exit 12, or 13 at the fuse | `ClaimOutageRelease.revoked(...)`: the one ERROR line, and the revoked result is returned, exit 14 |
| `A/TakeContainerEngineExecution.java:157` | escapes | the same entry |

After `drive-task-run-over-medium` the stop of a revoked run has one handler,
`A/take/RevocationHandler`, for both execution modes. The release is one line there, and the
pair with `A/TakeContainerEngineExecution` no longer exists. Whichever of the two changes comes
second starts with `/opsx:update`.

`A/lease/EpochRecordingTracker.release` keeps ending the tenure when the tracker took the
release. The owner ends it also when the tracker did not, because the process will write
nothing more under that claim either way.

The abort record goes through `TerminalWriteRetry.guarded` with the tenure:

| Result of the guarded write | What `AbortHandler` does | Result of the run |
|---|---|---|
| Landed | nothing more | `Aborted`, as today |
| Claim lost | one WARN, the existing skipped-write line with the word "abort record" | `Aborted`, as today |
| Deferred after the bound | the existing ERROR `ABORT_RECORD_FAILED` | `Aborted`, as today |
| Refused | the same ERROR, with the tracker's words | `Aborted`, as today |

The governing rule of the series is that no exit code changes unless a proposal declares it.
This decision changes one, and the proposal declares it under "What Changes": a revoked run
whose release fails ends as revoked (14) and no longer as a crash (12, or 13 at the fuse). The
reason is FR14: the run was revoked before the release was tried, the stop note is already
posted, and the crash arm would record an abort on a task this process no longer holds. The
case is unreachable on GitHub, whose release makes no request
(`adapters/github/.../GithubTracker.java:113-115`). Task 1.11 measures today's ending before
the fix. No other exit code and no arm of design D5 of `unify-run-ending` changes.

**The abort record against a dead tracker.** The stable requirement "Abort protocol with a K
fuse" of `tracker/tracker-take` says that the abort comment is best effort and that a dead
tracker never blocks the abort itself. The retry of this decision contradicts those words, so
one of the two has to give way. What the protocol is for decides it. The protocol must end
with a result even when the tracker is down, so that the slot is freed and the command exits.
It must also leave the record the fuse counts, because the fuse is its other half. "Never
blocks" protected the first purpose by giving up the second after one failed request.

The decision: the retry holds, and the requirement is modified in the delta of
`tracker/tracker-take`, by name. The first purpose is kept by three properties of the guarded
write, none of them new:

- The wait has a bound, the one bound of a final write (`TerminalWriteRetry.DEFAULT_BOUND`,
  ten minutes, `A/take/TerminalWriteRetry.java:37`). No second bound is introduced.
- The result does not depend on the write. All four rows of the table above end as `Aborted`
  with the exit code of today.
- The wait ends early in the cases `answer-tracker-calls-once` D12 names: a refusal is one
  attempt, a rate limit whose wait ends after the bound is deferred at once, and an interrupt
  is thrown as today, so a shutdown is not held.

This agrees with the siblings. After `unify-run-ending` the park of a tripped fuse is a step
of the same abort protocol and already waits under the same bound ("Every park SHALL be
retried, the park of a tripped fuse included"), so the words "never blocks" stopped being
true for the protocol as a whole when that change was written, and it did not modify the
requirement. This change modifies it once for both steps. The guard read and the write are
the one operation of `answer-tracker-calls-once` D12, with its results unchanged.

What changes for an operator is how long an aborting run may hold its slot or its process
while the tracker is down: up to ten minutes, which a park and a finish already take. A
`gnomish take` from cron that aborts during an outage exits after that bound and not at
once.

*Alternatives rejected:* (0) No retry: a lost abort record is found by the reaper as a stale
claim. It is what happens today. The task comes back, and the abort is not counted, so the fuse
is short by one for every abort that met an outage. (1) A retry of its own for the abort
record, with a short bound so that an abort is held for seconds. It is the second strongest
alternative, because it keeps the words of the stable requirement nearly true. It is rejected
because it is a second bound and a second backoff for the same kind of write, an outage
longer than the short bound still loses the abort, and the fuse park of the same protocol
already waits under the long bound. (2) Write the abort
record without the guard, because an abort is urgent. It is the strongest alternative, since
the guard costs a read. It is rejected because an abort record written after the claim was
reaped and taken by another instance puts a boundary into that instance's tenure and returns
its task to the queue under it.

**D11. Work intake is one domain service, and the selection carries its reasons.**

*Context:* driven by FR16, FR17, G5, U5, UX2.

```
Intake.answer(TaskThread thread, IntakeInputs inputs, HoldsInForce holds, Instant now)
    -> IntakeAnswer = Admitted(RETURNED | FRESH) | Refused(IntakeRefusal)
IntakeRefusal = NotInQueue(TrackerShape) | InBackoff(Instant until) | Finished
              | Held(ConditionIdentity, Optional<Instant> until) | OverWipLimit
Intake.select(List<ListedTask> ready, IntakeInputs inputs, HoldsInForce holds, Instant now, Random random)
    -> IntakeSelection(candidates in claim order, the answer of every task)
```

`IntakeInputs` is the moved `AB/EligibilityInputs` (backoff, open-front count, WIP limit).
`HoldsInForce` is a one-method interface of `DC`, implemented by
`A/condition/ProviderConditionView`: it answers whether a condition identity is in force and
until when. Intake decides no rule of a provider condition (NG2).

The order of the checks is the one the stable requirement of the board states, with "not in
the queue" before it: a ready thread whose shape has another recovery owner than the queue. The
order of the candidates is the one of `A/take/FeedPolicy.java:124-134`: the returned tasks
first with one head-zone pick, then the fresh ones.

Deleted, with callers and carriers:

| Class | Callers today | Carrier |
|---|---|---|
| `A/take/FeedPolicy` | `A/take/FeedSelection.java:45`; for the constant `FEED_LIMIT`: `A/TakeBareAuto.java:105`, `A/serve/FeedTracker.java:33` | `Intake.select`. The constants `HEAD_ZONE_K` and `FEED_LIMIT` move to `Intake`. |
| `AB/EligibilityPolicy` | `AB/BoardModel.java:126` | `Intake.answer`. `AB/EligibilityReason` is replaced by `IntakeRefusal`. |
| `A/take/HeldTaskPolicy` | `FeedPolicy`, `EligibilityPolicy`, `A/BareTakeClaimWalk.java:155`, `:162`, `A/take/OpenFrontGate.java:58`, `AB/BoardModel.java:127` | `Intake`. "Given back" is `Admitted(RETURNED)`, and the board row reads it from the answer. |
| `A/take/BackoffPolicy` | `FeedPolicy`, `EligibilityPolicy`, `A/BareTakeClaimWalk.java:143`, `A/serve/IdleTiming.java:56` | `Intake` over `Backoff` (D12). Its default base and cap move to `Backoff`. |

`A/BareTakeClaimWalk.java:141-171` and `A/serve/IdleTiming.java:55-58` stop running the filters
again. `IntakeSelection.whyEmpty()` answers "the queue is empty", "every task is in backoff",
"every task outside backoff is held" or "the WIP limit holds every fresh task", and both build
their line and their idle state from it. `A/take/OpenFrontGate` stays the second look inside
the claim loop and asks `Intake` for the WIP check alone.

*Alternatives rejected:* (0) No shared function: make `EligibilityPolicy` call `FeedPolicy`.
The feed returns a list with no reasons, so the board could not explain it. (1) Intake in
`application`, as a policy both callers use. It is the strongest alternative, because the
callers are both in `application`. It is rejected because "may this task be taken" is a rule of
the domain over the thread, and the rule `domain-driven-design.md` names code in `application`
that decides such a rule a finding. (2) The random pick outside the service: the order of the
candidates is part of the answer, and the random source is passed in.

**D12. One value computes a doubling delay, and it saturates.**

*Context:* driven by FR18, M6.

`DC/Backoff` is `(Duration base, Duration cap)` with `delayAfter(int count)`: zero for a
count of zero or less, the base for one, doubled for each further count, never more than the
cap, and computed with no multiplication that can overflow (it stops doubling at the cap).
`Intake` uses it for the abort backoff. `A/daemon/RestartBackoff.nextBackoff`
(`A/daemon/RestartBackoff.java:69-79`) uses it in place of its own loop and keeps its counter
and its jitter.

The line that overflows is `A/take/BackoffPolicy.java:59`, `base.multipliedBy(1L << (count -
1))`. With the default base of two minutes it throws from a count of 58. The count has no
upper bound: under the rule of D5 a task that a human returns keeps its aborts until a round
is persisted, so every return after a fuse trip adds one. The red spec of task 1.10 pins the
line before task 6.3 replaces it, and FR18 with its two scenarios covers it.

*Alternatives rejected:* (0) No value: clamp the shift in `BackoffPolicy`. The loop of
`RestartBackoff` stays a second copy of the doubling. (1) Take the jitter into the value too:
the two jitters differ in what they do at the cap, and that belongs with the timing of the
daemon (NG3).

**D13. Measurement first, and the contract suite holds the mapping.**

*Context:* driven by M1, M5, FR19.

Task group 1 writes ten specs that are red on the code as the siblings left it. Each uses the
GitHub stand-in (`FixtureGithubTransformer`) or the in-memory tracker and the virtual clock,
and none calls a remote service. A spec lives in a module whose tests see what it needs. The
tests of `application` see `:adapters` and not `:adapters:github`
(`application/build.gradle:120-134`), and `test-fixtures` does not depend on
`:adapters:github` either. Both adapters, the stand-in and `application` are together on the
test classpath of `bootstrap` alone (`bootstrap/build.gradle:89-91`), where
`InMemoryTakeAbortAccountingSpec` already lives. So the specs 2, 5 and 7 below and the
identity spec of the thread (task 3.9) are tests of `bootstrap`. No test dependency is added
to `application`, because that edge would point from the core's tests at an adapter.

1. One thread, two abort counts: claim by A, abort by A, claim by B. `fetchTask` and
   `listReady` after B's abort are compared.
2. The fuse does not trip across instances: three runs of `take` with three instance ids on a
   task that aborts before its first durable round, with the threshold 3.
3. One thread, two holders: two claim markers after the last boundary, the later-stamped one
   with the higher comment id. `fetchTask` and `listOpen` are compared, and the round boundary
   check of the winner is driven.
4. A clock that runs ahead: claim by A stamped five minutes ahead, park, return, claim by B.
5. The board and the reaper about one task: working label, thread claim then park.
6. A needs-human label with no park marker fails `listOpen`.
7. The two adapters differ: the same sequence of port calls on both, compared on the dead
   claim after a release, on the held fact after a removed claim, on replies stamped out of
   order, on a beat for a claim that another instance took, and on a claim of a task that
   wears the working label with no live claim.
8. The former tenure passes the guard: the guard is asked directly with a former tenure of an
   instance while the live claim of the thread carries a newer claim epoch of the same
   instance. The spec does not go through the feed, which keeps this from happening today
   (D8). A green result on today's code would mean that the spec took the feed's path, not
   that the consequence is refuted, so the rule below does not apply to it.
9. The backoff overflows: the delay for the counts 57, 58, 63 and 64.
10. A release that fails after a revocation: the failure leaves `RevocationHandler`, and the
    spec records where it ends.

A consequence that its spec refutes ends that part of the work, and the task records what was
measured. The one exception is spec 8, for the reason given there: its fix task closes on its
own spec and on the two scenarios of "Still ours is asked of the thread with the tenure". One more measurement is no red spec: the property spec of D2 reports whether any
generated thread classifies as an abandoned claim over a dead claim (Q2 of the proposal).

After the fix, `TF/app/port/tracker/contract/TrackerContract.groovy` gains the properties of
FR19 and the two that pin a rule left to the medium (a second held mark under one tenure
leaves one held marker, and a beat under a tenure that lost the claim answers "claim gone"), and a property spec in `DC`'s tests generates threads and compares every question with
a reference that is written as the table of D3, not as a second implementation.

**D14. Sync surfaces.**

- **The two tracker adapters** are an undeclared pair on about twelve rules today. The
  decision is the shared abstraction, by the first preference of `manual-sync-pairs.md`: the
  rules move to `DC`, and both adapters become mappings (D3, D4). No pair is left and no
  marker is placed.
- **`IM/ClaimLeases` and `GH/GithubIndexRepair`** are a declared pair on the phrase of the
  repair marker (`docs/sync-pair-registry.md`). The phrase moves to `TrackerShape.repairPhrase()`
  and the pair is dissolved. A task removes the row and both `Kept in sync with` markers.
- **`A/take/RevocationHandler` and `A/TakeContainerEngineExecution`** carry `Kept in sync with`
  for the stop of a revoked run on the host and in a box. This change edits one line of each
  end, the release, in the same way (D10). The pair itself stays, because the two ends differ
  in the salvage, which belongs to `drive-task-run-over-medium`. After
  `drive-task-run-over-medium` the stop of a revoked run has one handler,
  `A/take/RevocationHandler`, for both execution modes. The release is one line there, and the
  pair with `A/TakeContainerEngineExecution` no longer exists. Whichever of the two changes
  comes second starts with `/opsx:update`.
- **`FeedPolicy` and `EligibilityPolicy`** are an undeclared pair on the intake checks. They
  collapse into `Intake` (D11).
- **`BackoffPolicy` and `RestartBackoff`** are an undeclared pair on the doubling. They share
  `Backoff` (D12).
- **The GitHub stand-in and GitHub** are a test double and a service, not a pair.
- This change adds no parallel implementation.

**D15. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `DC/TaskThread` (D2, D3) | every coordination fact of a task (`ClaimFacts`, `BoundaryKind`, `AbortFacts`, `TrackerShape`, `TrackerTaskState`, `ConditionIdentity`, `ParkReason`, `List<HumanReply>`) | nothing. It is a pure value. | `GH/GithubTaskFetcher.java`, `GH/GithubFeedQuery.java`, `GH/GithubOpenQuery.java`, `GH/GithubClaimLease.java`, `GH/GithubHeartbeat.java`, `GH/GithubStaleClaimRemoval.java`, `GH/GithubIndexRepair.java`, `GH/GithubDecisions.java`, `IM/InMemoryTracker.java`, `IM/InMemoryWriteOps.java`, `IM/InMemoryLeaseOps.java`, `IM/ClaimLeases.java`, `IM/TrackedTaskEntries.java`, and the readers of D9 | the nine classes of D6; `IM/TrackedTaskFacts.java`; the fields `abortCount`, `recoveryCount`, `lastAbortAt`, `lastAckAt`, `lastClaimHolder`, `lastParkReason` and `state` of `IM/TrackedTask.java`; `A/lease/TrackerShapeClassifier.java`; `PA/TrackerFacts.java` | the types of the port: `ListedTask` and `TrackerTask` have no component for a derived fact. A new `BT/ThreadFactOwnerSpec`: no production class outside `DC` reads the kind of a `Marker`, matches on a `Marker` record, or walks the entries of a thread. The two codecs build markers and read none. The identity spec of task 3.9: the same sequence of port calls gives equal threads on both adapters. |
| `TaskThread.of`, `TaskThread.gone` (D2) | a thread (`TaskThread`) | labels and entries in posting order, or the closure reason of a task that is gone | `GH/GithubThreadReader.java`, `IM/TrackedTask.java` | no public constructor exists; `TrackerTaskState.Gone` is built in `TaskThread.state()` alone | the constructor is private, and `of` refuses labels that say closed |
| `DC/ThreadTransition` (D6) | the labels after a write (`StateLabels`) | nothing | `GH/GithubStateWrites.java`, `GH/GithubStaleClaimRemoval.java`, `GH/GithubClaimLease.java`, `GH/GithubIndexRepair.java`, `IM/InMemoryWriteOps.java`, `IM/ClaimLeases.java`, `DC/TaskThread.java` | the label named at each of the seven GitHub write sites, `GH/GithubIndexRepair.java:146-153`, `IM/ClaimLeases.java:133-142` | `GH/GithubLabelOps.transition` takes `StateLabels` for its target, so a write cannot name a label by text. The contract suite property of FR19. |
| `GH/GithubMarkerIdentity` (D6) | the identity of a marker comment (`GithubCommentIdentity`) | the kind, the tenure when one is held, the fallback of the kind | `GH/GithubMarkerWriter.java`, `GH/GithubDecisions.java`, `GH/GithubStateWrites.java`, `GH/GithubStaleClaimRemoval.java`, `GH/GithubIndexRepair.java`, `GH/GithubClaimLease.java`, `GH/GithubThreadReader.java` | the five scope spellings and the two compositions of `kind@scope` listed in D6 | the component type of `GithubMarkerWrite`: it takes a `GithubMarkerIdentity` in place of a scope text |
| `A/lease/ClaimEpochBook` (D7) | the tenure this process holds on a task (`Tenure`) | nothing | `A/lease/EpochRecordingTracker.java`, `A/TakeClaimAndWork.java`, `A/serve/ServeShutdown.java`, `A/take/ClaimBoundaryCheck.java`, `A/take/TerminalWriteRetry.java`, `A/lease/InstanceHeartbeat.java`, `A/lease/HeldClaims.java`, `A/lease/ClaimLossFlag.java`, `A/lease/LiveTenures.java`, `A/sandboxlifecycle/BoxOwnership.java`, `A/sandboxlifecycle/TenureOwnershipPass.java`, `A/ClaimOutageRelease.java`, `SD/RunOwnership.java`, and through `ClaimEpochSource`: the git writers and `GH/GithubMarkerWriter.java`, unchanged | the map of `A/lease/HeldClaims.java:31`; `A/lease/HeldClaim.java`; `ClaimBeat.epochOf`; the private pairs at `A/lease/ClaimLossFlag.java:173` and `A/lease/LiveTenures.java:72`; the fallback of `A/serve/ServeShutdown.java:130-132` | the parameter type `Tenure` of the heartbeat, the loss flag and the guard. `BT/TenureBookWriterBoundarySpec`, which exists, widened: no class but the book declares a collection from a task to a `ClaimEpoch` or to a `Tenure` keyed by task. The identity spec of task 5.6: the tenure the claim issued is the one the beat, the flag, the guard and the box stamp carry. |
| `TaskThread.heldUnder` (D8) | whether the claim is still ours (`boolean` of a question that takes a `Tenure`) | a thread read now | `A/take/TerminalWriteRetry.java`, `A/take/ClaimBoundaryCheck.java`, `GH/GithubHeartbeat.java`, `IM/ClaimLeases.java` | the comparison by name at `A/take/ClaimBoundaryCheck.java:126-128`, in the private guard of `TerminalWriteRetry` and at `GH/GithubHeartbeat.java:87`; the beat of `IM/ClaimLeases.java:62-71` that compares nothing | the parameter type: the guard and `Tracker.heartbeat` take a `Tenure` and have no instance id to compare by itself. `BT/ThreadFactOwnerSpec`, widened in task 5.7, also forbids a read of the holder of a `ClaimFacts` outside `DC` and the reports it lists. |
| `BoxOwner.of`, `BoxOwner.tenureOn` (D9) | an owner from a tenure and back (`BoxOwner`, `Optional<Tenure>`) | nothing | `SD/RunOwnership.java`, `A/lease/LiveTenures.java`, `A/sandboxlifecycle/TenureOwnershipPass.java` | the reads of `owner.instance()` and `owner.epoch()` beside a task key in `TenureOwnershipPass` | `LiveTenures.holds` takes a `BoxOwner`; no other signature takes an instance and an epoch as two values |
| `A/ClaimOutageRelease` (D10) | the release of a claim and its one failure line | the tracker, the book, the tenure | `A/FreshClaimBaseFailures.java`, `A/ResumeLawBinding.java`, `A/TaskBranchLookupOutage.java`, `A/ClaimedRunFailureDispatch.java`, `A/take/RevocationHandler.java`, `A/TakeContainerEngineExecution.java` | the three bare calls of D10 | a new `BT/ReleaseOwnerSpec`: `Tracker.release` is called in `ClaimOutageRelease` and in the decorators of the port alone |
| `TerminalWriteRetry.guarded` (D10) | how a final write ended, for the abort record too | the time equipment, the tracker, the tenure | `A/take/GuardedPark.java`, `A/take/FinishEffect.java`, `A/take/AbortHandler.java` | the single try of `A/take/AbortHandler.java:175-190` | `ParkOwnerSpec` of `unify-run-ending`, widened to `Tracker.recordAbort`: it is called inside a guarded write and in the decorators alone |
| `DC/Intake` (D11) | whether a task may be taken, and why not (`IntakeAnswer`, `IntakeSelection`) | a thread, the inputs, the holds in force, the instant | `A/take/FeedSelection.java`, `A/BareTakeClaimWalk.java`, `A/TakeBareAuto.java`, `A/serve/FeedCycle.java`, `A/serve/FeedHold.java`, `A/serve/IdleTiming.java`, `A/take/OpenFrontGate.java`, `AB/BoardModel.java`, `AB/ReadyRow.java`, `AB/ReadySummary.java` | the four classes of D11; the second run of the filters at `A/BareTakeClaimWalk.java:141-171` and `A/serve/IdleTiming.java:55-58` | the return type: a caller gets answers and holds no fact to test. `BT/HeldTaskPredicateOwnerSpec`, which exists, retargeted to `Intake` and widened: `abortFacts()`, `heldBy()` and `returned()` of a thread are read in `DC` alone outside the reports. The identity spec of task 6.6: the board and the feed give equal answers. |
| `DC/Backoff` (D12) | a delay after a count (`Duration`) | nothing | `DC/Intake.java`, `A/daemon/RestartBackoff.java` | `A/take/BackoffPolicy.java:55-72`; the loop of `A/daemon/RestartBackoff.java:69-79` | the spec of M6; `multipliedBy(2)` and a shift by a count appear in `Backoff` alone, checked by the same architecture spec |

**D16. What this change adds to the one breaking version of the plugin API, and who raises
it.**

*Context:* driven by UX5, U6, and the owner's decision 12 of the series: the published
interface breaks once for the series, and its version is raised once.

This change adds to that break:

| Group | Changed or removed | Added |
|---|---|---|
| Types moved to `domain.coordination` | `TaskRef`, `InstanceId`, `ClaimVersion`, `ClaimFacts`, `BoundaryKind`, `AbortFacts`, `RecoveryCause`, `StateLabels`, `TrackerTaskState`, `ConditionIdentity`, `ConditionKey`, `HumanReply` | the same names in the new package |
| Types replaced | `ReadyTask`, `OpenTask`, `TrackerFacts`; five components of `TrackerTask`; the component `TrackerFacts facts` of `RepairIndexResult.Repaired` and `Unchanged`, with the accessor `facts()` | `ListedTask`; `TrackerTask.thread()`; `RepairIndexResult.thread()`; `TaskThread`, `Marker`, `MarkerKind`, `ThreadTransition`, `Tenure` |
| Operations | the return types of `listReady` and `listOpen`; the second parameter of `repairIndex`; the first parameter of `heartbeat` (`TaskRef` becomes `Tenure`) | none |
| Components changed | `TrackerTaskState.Working.holder` and `AwaitingHuman.reason` become optional. `TrackerTaskState.Gone.closureReason` is unchanged. | none |

No operation is added to or removed from `Tracker`.

**The rule for the one version.** The series is the eight changes `answer-git-questions-once`,
`own-sandbox-box`, `answer-tracker-calls-once`, `unify-run-ending`, `single-entry-task-run`,
`model-branch-register-pair`, `model-task-coordination` and `unify-reports`. Its version is
the first breaking version after the one `model-task-run-aggregate` left, which is 0.23.0 as
the tree stands (`gnomish-plugin-api/build.gradle:40` carries 0.22.0, and the comment above
it names `model-task-run-aggregate`).

- Who raises it: the first change of the series that reaches the task which closes its API
  work. It raises the version by one minor step and writes one row of the table "Versioning"
  in `gnomish-plugin-api/README.md`, which names itself.
- How a later change sees that it was raised: the newest row of that table names a change of
  the series, by one of the eight names above. The signal is a file of the tree. It needs no
  ref, so it works in a clone that has no local `main`, and it does not depend on how many
  commits the pull request holds.
- What a later change does: it does not raise the version. It appends its breaks to that
  row, with its own name, and to the comment of the build script that names the breaks of
  that version, as the stable requirement "Surface growth is additive and re-baselined" asks.
  It regenerates the baseline in the same task.

For this change that is task 8.1. The earlier wording of this decision ("raise only when the
version on the branch equals the one on `main`") never fired: the branch carries 0.22.0,
`origin/main` carries 0.21.0, and the clone has no local ref `main`.

The tasks of `answer-tracker-calls-once` (5.3), `unify-run-ending` (9.5) and
`single-entry-task-run` (9.3) each raise the version as they are written today. This change
may not edit them, and Q4 of the proposal puts that to the owner. The rule above holds for
this change in either case: if a sibling raised the version three times, the newest row
still names a change of the series, and this change appends to it.

*Alternatives rejected:* (0) Keep forwarding types in the old package. A record cannot be
aliased in Java, so each would be a second type with a converter. (1) A breaking version of its
own for this change: the owner decided on one for the series. (2) Compare the version with
`origin/main`: it tells "raised by the series" apart from "raised by `model-task-run-aggregate`"
only by a number that a reader has to know, and a clone without the remote ref cannot ask.

**D17. Glossary text.**

A task adds or changes these entries of `docs/glossary.md`, section "Task coordination":

- **Thread** (new): the coordination record of one task in the tracker: its markers in
  posting order, the state labels that index them, and the replies of humans between them.
  Type: `TaskThread`. *Not:* the comments of a GitHub issue, which are the adapter's storage.
  *Never:* history, timeline.
- **Marker** (new): one record the factory wrote into a thread, of one of ten kinds. Type:
  `Marker`. *Legacy:* `ParsedMarker` and "structural marker" name the GitHub wire form.
- **Closure reason** (new): the tracker's own word for why a task was closed, carried by
  the thread of a task that is gone. The core prints it and reads no meaning from it. *Not:*
  a park reason, which the factory wrote.
- **Boundary** (new): a marker that ends a tenure: abort, park, finish, stale claim removed.
  The **tenure boundary** is the last one on the thread. The **open boundary** is the last one
  when no claim follows it.
- **Tenure** (new): one holding of a claim: the task, the instance and the claim epoch. Type:
  `Tenure`. *Not:* the claim marker, which is its record in the thread.
- **Tenure book** (new): the one record of the tenures a process holds. Type: `ClaimEpochBook`.
  *Legacy:* "epoch book".
- **Claim tenure** (changed): renamed **Claim liveness**, type `ClaimLiveness`. The entry keeps
  its text, with "tenure" as the thing it watches.
- **Work intake** (new): the decision whether a ready task may be taken now. Type: `Intake`.
  **Intake answer**: admitted as returned or fresh, or refused with one **intake refusal**.
  *Never:* eligibility (it survives in the board's column title only).
- **Eligibility inputs** (changed): renamed **Intake inputs**, type `IntakeInputs`.
- **Tracker shape** (changed): its type moves to `domain`, and its definition says that it is
  read from the thread.

**D18. One rule edit is the operator's.**

The rule `.claude/rules/domain-driven-design.md` opens with the scope "the task, its run through
the pipeline, stages, rounds, decisions, escalations, the pipeline law". The edit: in that
sentence, after "escalations,", add "the coordination of tasks through the tracker (the thread,
the tenure, work intake),". In the section "The failure this rule exists for", add one
paragraph: "The logic-scatter audit of 2026-12-23 found a second case. The glossary context
'Task coordination' had no package in `domain`. Its rules lived in two tracker adapters and in
`application`, in about twelve copies, and the GitHub adapter read one thread by two rules, so
the abort fuse counted fewer aborts than the listing (`model-task-coordination`)." What the
branch verifies in the edit's place: the ADR of D1 exists, and `BT/ThreadFactOwnerSpec` is
green.

## Risks / Trade-offs

- [The consequences were read from the code and none was reproduced.] → Task group 1 writes a
  red spec for each before its fix (D13). A refuted consequence ends that part.
- [The fuse trips sooner on GitHub.] An installation that relied on unbounded retries of a
  failing task now gets a park after the threshold. → It is the stable requirement. The release
  notes say it, and the operator guide names the threshold setting.
- [Specs on the in-memory tracker may rely on its old rules.] A released task there read as an
  abandoned claim and came back with a stale-claim-removed marker, so it counted as returned.
  It now reads as a pending claim and comes back by the index repair, as the same sequence does
  on GitHub after its claim comment is gone. → Task 3.8 runs the specs of `application` that
  use the in-memory tracker and lists each that changes, with the rule that changed it.
- [Stable requirements of `tracker/github-tracker` say "the adapter SHALL derive".] After this
  change the adapter's operation still reports the fact, and the core derives it. → The
  observable behaviour holds, so the requirements stand. The one whose behaviour changes is
  removed with the fate of each scenario.
- [The moved types touch many files.] `TaskRef` is imported by about 100 production files and
  `InstanceId` by about 40. → The move is one task for each type, done by the IDE's move
  refactoring, and it changes imports alone. Its verification is the compile of every module.
- [`add-claim-return` adds a marker kind and a verb while this change is planned.] → It starts
  with `/opsx:update` over this model (NG10). In the model a new kind is one record of
  `Marker`, one member of `MarkerKind` and one row of `ThreadTransition`.
- [An abort holds its slot, or the process of a `take` from cron, for up to ten minutes
  during a tracker outage.] It returned at once before. → A park and a finish already wait,
  and so does the park of a tripped fuse after `unify-run-ending`. The remote outage gate
  holds the feed meanwhile. The stable requirement is modified by name (D10), and the
  existing specs of `AbortHandler` that pin an immediate return change with that delta.
- [`add-tracker-task-hierarchy` builds on `ReadyTask` and `FeedPolicy`, which this change
  deletes.] Its design D5 puts a filter into `FeedPolicy.selectClaimCandidates`, and its task
  1.2 adds the fact `dependencyBlocked` to `ReadyTask`. → Whichever of the two changes is
  implemented second starts with `/opsx:update`. After this change the fact is a component
  of `ListedTask`, because it is no fact of the thread, and "blocked by a dependency" is one
  more refusal of `Intake`, which the board then prints with no further edit. If
  `add-tracker-task-hierarchy` lands first, task 0.1 of this change finds the field and the
  step, and this change carries both over in tasks 4.5 and 6.2.
- [`add-vault-secrets-provider` adds a kind of daemon condition in the nine places.] → This
  change touches none of them. The order is between that change and
  `model-daemon-conditions`, and NG1 of the proposal states it.
- [The one version of the plugin API depends on tasks of three siblings that this change
  may not edit.] → The rule of D16 gives this change the same action whatever they did.
- [Other active changes edit `tracker/tracker-port` and `tracker/tracker-take`.] They add
  requirements. The one modified requirement this change shares is layered on
  `unify-run-ending`, and its note says what must survive. The requirement "Abort protocol with a K
  fuse" is modified by this change alone: no other active change names it.

## Migration Plan

No stored format changes. A thread written by version 0.1.0 reads as before, except for the
abort count of `fetchTask` on GitHub (NFR-R3). A plugin moves by the README table of D16. The
change is rolled back by reverting its commits: no marker and no label it writes differs from
those of today.

## Open Questions

- Q1 to Q4 of the proposal. Q1 is the owner's, and task 2.6 waits for the answer. Under its
  other answer the breakdown stays: it is one kind more in `abortFacts()`. Q2 is answered by
  the measurement of task 1.9 and acted on by a later change. Q3 and Q4 change no task of
  this change.
