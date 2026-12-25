# Tasks: model-task-coordination

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D18 from `design.md`.
This change starts after `answer-git-questions-once`, `own-sandbox-box`,
`answer-tracker-calls-once`, `unify-run-ending`, `single-entry-task-run`,
`model-branch-register-pair` and `refuse-task-with-gone-branch` are archived. Task 0.1 checks
what they left. If a signature differs from the design, stop and correct the design through
`/opsx:update` first.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario
of the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises
it. Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 9.
No task makes a request to a remote service. The tracker is the in-memory tracker or the
GitHub adapter over its stand-in (`FixtureGithubTransformer`). Time comes from the virtual
clock. No task edits a file of `gittransfer`, `gitobjects` or `adapters/git`.

Path prefixes: `D`, `DC`, `A`, `AB`, `PA`, `GH`, `IM`, `SD`, `BT`, `TF` as in `design.md`, and
`DT` = `domain/src/test/groovy/com/github/oinsio/gnomish/domain`,
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`ABT` = `application/src/test/groovy/com/github/oinsio/gnomish/board`,
`GHT` = `adapters/github/src/test/groovy/com/github/oinsio/gnomish/adapter/tracker/github`,
`IMT` = `adapters/src/test/groovy/com/github/oinsio/gnomish/adapter/tracker/inmemory`,
`OE` = `operatorevent/src/main/java/com/github/oinsio/gnomish/operatorevent`.
`BA` and `BAT` are the tests of `bootstrap` (`design.md`). A spec that needs both tracker
adapters, or the GitHub adapter beside `application`, lives there, because no other test
classpath sees them together (design D13).

The compatibility gate of the plugin API (`japicmpApiGate`) is red on purpose from task 2.2
until task 8.1. No per-task verification before 8.1 runs it.

Every task leaves every module compiling and its named specs green. A task that deletes a
class comes after the task that moves the last caller of that class.

Two stops. Task 2.6 does not start before the owner has answered Q1 of the proposal; tasks
0.1 to 2.5 do not depend on the answer. If the answer is option (b), `/opsx:update` changes
FR4, design D5, the scenario "A park does not reset the count", task 2.6 and task 8.3 first.

## 0. What the siblings left

- [ ] 0.1 Read the code as the seven siblings left it and write the findings into this task as
  a short list: the signature of `TerminalWriteRetry.guarded` (design D8 expects `(Tracker,
  TaskRef, InstanceId, Runnable)`), of `GH/GithubComments.list` (D6 expects
  `GithubAnswer<List<GithubComment>>`), the entries of `A/ClaimOutageRelease` (D10 expects
  `release`, `refused`, `held` and the code `CLAIM_RELEASE_FAILED`), the package of `ParkReason`
  (D1 expects `domain`), the record `A/sandboxlifecycle/BoxOwner` (D9), and the existence of
  `BT/ParkOwnerSpec`. Also record three facts the later tasks read. The commit this change
  starts on (`git rev-parse HEAD`), for task 9.1. The newest row of the table "Versioning" in
  `gnomish-plugin-api/README.md` and the version in `gnomish-plugin-api/build.gradle`, for
  task 8.1. Whether `PA/ReadyTask` carries a component `dependencyBlocked` and `FeedPolicy` a
  step that drops such tasks, which means `add-tracker-task-hierarchy` landed first: the
  component then goes to `ListedTask` in task 4.5 and the step becomes a refusal of `Intake`
  in task 6.2, and the design is corrected through `/opsx:update` before those tasks. Verify:
  the list names each of the six with its file and line and the three facts, and a
  difference from the design stops the work for `/opsx:update`.

## 1. The consequences before the fix (M1, D13)

Each spec of this group is committed red, with `@PendingFeature` naming the task that turns it
green. A spec that passes on the code as it stands refutes its consequence: the task then
records what was measured, and the fix task that depends on it is closed with that record.
Task 1.8 is the exception, for the reason it gives.

- [ ] 1.1 `GHT/ThreadAbortCountDisagreementSpec`: over the stand-in, a thread reads claim by
  instance A, abort by A, claim by B, abort by B, with no progress marker. Assert that
  `fetchTask` and `listReady` report the same abort count. Expected today: 1 against 2 (FR4).
  Verify: the spec is red for that reason, and the failure message shows both numbers.
- [ ] 1.2 `BA/AbortFuseAcrossInstancesSpec`: three `take` runs with three instance ids on
  the GitHub adapter over the stand-in, threshold 3, a task that aborts before its first
  durable round each time. Assert that the third run parks the task. Expected today: three
  abort records and no park (FR4, G3, U1). Verify: red, and the thread printed by the failure
  shows three abort markers.
- [ ] 1.3 `GHT/ThreadHolderDisagreementSpec`: two claim markers after the last boundary, the
  one with the higher comment id stamped with the later time. Assert that `fetchTask` and
  `listOpen` name the same holder, and that `ClaimBoundaryCheck.afterWrite` of the instance
  with the lower id does not report a revocation. Expected today: two names, and a revocation
  (FR3, U2). Verify: red on the first assertion.
- [ ] 1.4 `GHT/ThreadClockSkewSpec`: claim by A stamped five minutes ahead, park, the ready
  label restored, claim by B stamped by a correct clock one minute after the real time of A's
  claim. Assert that `fetchTask` names B. Expected today: A (FR2, NFR-R1). Verify: red.
- [ ] 1.5 `BA/BoardAndReaperDisagreementSpec`: on the in-memory tracker and on the GitHub
  adapter, a task with the working label whose thread reads claim, park. Assert that the row
  the board builds and the shape the reaper's observation holds name the same thing. Expected
  today: "working, held by A" against index lagging (FR5, U4). Verify: red on both adapters.
- [ ] 1.6 `GHT/NeedsHumanWithoutParkMarkerSpec`: one issue with the needs-human label and no
  park marker beside two ordinary open issues. Assert that `listOpen` returns three tasks.
  Expected today: an exception (FR6, U3). Verify: red, and the failure names
  `GithubParkReason`.
- [ ] 1.7 `BAT/AdapterRuleDifferenceSpec`: one spec that holds both adapters, the in-memory
  tracker and the GitHub adapter over its stand-in. The same port calls on each, then five
  comparisons. A released first tenure: the claim fact. A held marker followed by a removed
  claim of a newer tenure: the held fact. Two replies around an acknowledgement, the later
  one stamped earlier: the collected replies. A beat after the beater's claim was removed and
  another instance claimed the task: the result of the beat. A claim of a task that wears the
  working label and has no live claim: the result of the claim. Assert equal answers on both
  adapters. Expected today: at least the first, the third and the fourth differ (FR9).
  Verify: red, and the task records which of the five differ.
- [ ] 1.8 `AT/take/FormerTenureGuardSpec`: drive the guard directly, with no feed and no
  slot. On the in-memory tracker one instance claims a task, the claim is removed as stale,
  the same instance claims the task again, and the guard of a park is asked with the first
  tenure. Assert that the guard answers "claim lost" and that no park is written. Expected
  today: the park is written, because the guard compares the instance name (FR12, NFR-R2).
  This cannot happen in operation today: `A/serve/FeedCycle.java:170-185` never claims a task
  that occupies a slot of its own instance. The fix is a second line of defence (design D8).
  So the rule of this group does not apply here: a green result on today's code means the
  spec went through the feed, and it is rewritten until it asks the guard directly. Task 5.4
  is never closed by this task's record. Verify: red on the assertion about the guard.
- [ ] 1.9 A measurement, not a red spec. `GHT/DeadClaimReachabilityMeasurement`, a property
  run over 10 000 generated marker sequences and label sets through `GithubTrackerFacts` and
  `TrackerShapeClassifier` as they stand: count the threads that classify as an abandoned claim
  over a dead claim. Verify: the count and three example threads, or "none", are written into
  this task and into Q2 of the proposal through `/opsx:update`.
- [ ] 1.10 `AT/take/BackoffOverflowSpec`: `BackoffPolicy.delay` for the counts 57, 58, 63 and
  64 with a base of two minutes and a cap of one hour. Assert the cap for each. Expected
  today: an `ArithmeticException` or a negative delay from 58 on, at
  `A/take/BackoffPolicy.java:59` (FR18). The count is reachable: a task that a human returns
  keeps its aborts until a round is persisted (design D12). Verify: red, and the task
  records the first count that fails.
- [ ] 1.11 `AT/take/RevocationReleaseFailureSpec`: a revoked run on the in-memory tracker
  wrapped in `DelegatingTracker` whose `release` throws. Assert that the run returns the
  revoked result, that the exit code is 14 and that no abort record is written. Expected
  today: the failure escapes `RevocationHandler` into the crash arm, and the exit code is 12,
  or 13 at the fuse (FR14). This is the one exit code the proposal declares as changed.
  Verify: red, and the task records where the failure ends and the exit code it measured. If
  the measured code is neither 12 nor 13, stop and correct the proposal through
  `/opsx:update`.

## 2. The model in the core (FR1 to FR7, FR10, FR18, FR20, D1, D2, D3, D5, D6, D9, D12, D17)

- [ ] 2.1 Write the ADR of D1 under `docs/adr/` with the next free number: `domain` models the
  factory, a glossary context gets a package with its first rule, the alternatives of D1.
  Verify: the file exists, and `docs/adr/README.md` or the index the directory uses lists it.
- [ ] 2.2 Move `TaskRef` and `InstanceId` from `PA` to `DC`, with the IDE's move refactoring,
  imports alone. Verify: `compileJava compileTestGroovy` of every module, and
  `grep -rn "port.tracker.TaskRef\|port.tracker.InstanceId" --include=*.java --include=*.groovy .`
  is empty outside build directories.
- [ ] 2.3 Move `ClaimVersion`, `ClaimFacts`, `BoundaryKind`, `AbortFacts`, `RecoveryCause`,
  `StateLabels`, `TrackerTaskState`, `ConditionIdentity`, `ConditionKey` and `HumanReply` from
  `PA` to `DC`, and `TrackerShape` and `TrackerRecoveryOwner` from `A/lease` to `DC`, imports
  alone. Their specs move with them. Verify: the compile of every module, and the same grep for
  each moved name is empty.
- [ ] 2.4 Add `DC/MarkerKind` (ten kinds, `endsTenure()`, `boundary()`) and the sealed
  `DC/Marker` with one record for each kind (D2). `DT/coordination/MarkerKindSpec`: a data
  table over the ten kinds. Verify: the spec is green, and a switch over `Marker` with a
  missing kind does not compile (shown by a compile-fail fixture or by the sealed type's
  exhaustive switch in `MarkerKind`).
- [ ] 2.5 Add `DC/TaskThread` with its two entrances `of(StateLabels, List<ThreadEntry>)` and
  `gone(@Nullable String closureReason)`, and the questions `claim()`, `openBoundary()`,
  `tenureBoundary()`, `returned()`, `finished()`, `heldBy()`, `parkReason()`,
  `closureReason()`, `repliesSinceAcknowledgement()` (D2, D3, FR20). `of` refuses labels that
  say closed.
  `DT/coordination/TaskThreadSpec` carries the markers of the scenarios of
  `lifecycle/task-coordination` for the claim, the boundaries, the returned, finished and held
  facts and the replies, including the three scenarios moved from `tracker/github-tracker`
  with their titles kept. Each question is one pass over the entries or less (NFR-P2), and the
  text of an entry stays `UntrustedText` (NFR-S1). Verify: the spec is green, the constructor
  is private, and no accessor of `Marker` or `Reply` returns a `String` of tracker text.
- [ ] 2.6 Starts only after the owner answered Q1 of the proposal. Add
  `TaskThread.abortFacts()` by the rule of D5, with the latest progress marker chosen by
  position. `DT/coordination/ThreadAbortCountSpec`
  carries the four scenarios of "The abort count of a thread has one rule". Verify: green, and
  the scenario "A park does not reset the count" asserts three.
- [ ] 2.7 Add `TaskThread.shape()` and `state()` (D9): the classification moved from
  `A/lease/TrackerShapeClassifier.java:44-86` with the returned rule of D9, and the projection
  with an optional instance and an optional park reason. `TrackerTaskState.Working.holder` and
  `AwaitingHuman.reason` become optional. Move `TrackerShapeClassifierSpec` to
  `DT/coordination/ThreadShapeSpec` and keep its totality property. Verify: the spec is green,
  the property generates at least 1000 threads, and the two scenarios of "The logical state of
  a task is one projection of its thread" are marked. `state()` of `TaskThread.gone(reason)`
  is `Gone` with that reason, and of `gone(null)` it is `Gone` with none: the two scenarios of
  "The thread of a closed task carries its closure reason" are marked.
- [ ] 2.8 Add `DC/ThreadTransition` with the table of the domain model and
  `claimable(TrackerShape)`, `TaskThread.staleClaimRemoval(ClaimFacts)`,
  `TaskThread.indexRepair(TaskThread)` and `TrackerShape.repairPhrase()` (D4, D6).
  `DT/coordination/ThreadTransitionSpec`: one row of the state table for each feature, the
  forbidden pairs included. Verify: green, and the four scenarios of "State writes follow one
  transition table" are marked.
- [ ] 2.9 Add `DC/Backoff` (D12) with `DT/coordination/BackoffSpec`, which carries the two
  scenarios of "A backoff delay cannot overflow" and M6. Verify: green for the counts 0, 1, 2,
  3, 57, 58, 63, 64 and `Integer.MAX_VALUE`.
- [ ] 2.10 A property spec `DT/coordination/ThreadReferenceSpec`: generate threads, and compare
  every question of `TaskThread` with a reference written as the table of D3 (a list of rows,
  each a predicate over positions), not as a second implementation. Verify: green over at
  least 1000 threads (M5, the domain half).
- [ ] 2.11 Write the glossary entries of D17 into `docs/glossary.md`, section "Task
  coordination". Verify: each of the ten entries is present, "Claim tenure" and "Eligibility
  inputs" survive only as *Legacy* parts until tasks 5.3 and 6.2 rename the types, and
  `grep -n "Claim tenure\|Eligibility inputs" docs/glossary.md` shows no other use.

## 3. The adapters deliver the thread (FR8, FR9, FR10, FR19, NFR-P1, NFR-R3, D3, D4, D6, D14)

- [ ] 3.1 `PA`: `TrackerTask`, `ReadyTask` and `OpenTask` gain a component `TaskThread thread`,
  beside their fields, as a step that keeps every module compiling. Both adapters pass a thread
  built from what they hold. Verify: the compile of every module, and
  `TrackerContract` asserts that the delivered thread is not null on both adapters.
- [ ] 3.2 Add `GH/GithubThreadReader`: `List<GithubComment>` and the label names to a
  `TaskThread`, a comment with no marker to a `Reply`, an unmappable marker left out with
  `MARKER_COMMENT_DROPPED` (FR10, D6). `GHT/GithubThreadReaderSpec`: one feature for each
  marker kind, one for an unknown park reason word, one for a thread written by version 0.1.0
  taken from a committed fixture (NFR-R3). Verify: green, and the scenario "A park marker with
  an unknown reason word does not fail the listing" is marked.
- [ ] 3.3 `GH/GithubTaskFetcher`, `GH/GithubFeedQuery` and `GH/GithubOpenQuery` deliver the
  thread of `GithubThreadReader` and fill their old fields from it. `GH/GithubDecisions`
  returns `thread.repliesSinceAcknowledgement()`. A closed or absent issue is delivered as
  `TaskThread.gone(stateReason)`, built by `GithubThreadReader`. Delete `GithubCommentBoundary`,
  `GithubAbortFactsReader`, `GithubHistoryFactReader`, `GithubHeldFact`, `GithubParkReason` and
  `GithubCommentParser` with their specs; the duties and carriers are the table of D6. These
  six have no caller left after this task: their callers are the three classes rewritten
  here and each other. `GithubTrackerFacts` stays until task 3.5, because
  `GithubIndexRepair` and `GithubStaleClaimRemoval` still call it. Verify: specs 1.1, 1.3, 1.4
  and 1.6 are green with `@PendingFeature` removed; the spec that carries the stable scenario
  "A closed issue is a revocation carrying its state reason" of `tracker/github-tracker` is
  green with no edit of its expectations (M8);
  `grep -rn "GithubCommentBoundary\|GithubAbortFactsReader\|GithubHistoryFactReader\|GithubHeldFact\|GithubParkReason\|GithubCommentParser" adapters/github/src`
  is empty; the module compiles; the request count of `listReady` and `listOpen` in `GithubRequestCountSpec` (or the
  spec that pins NFR-P1 of the sibling) is unchanged.
- [ ] 3.4 Add `GH/GithubMarkerIdentity` (D6) and give `GithubMarkerWrite` that type in place
  of its scope text. Consumers to wire: `GithubMarkerWriter`, `GithubDecisions`,
  `GithubStateWrites`, `GithubStaleClaimRemoval`, `GithubIndexRepair`, `GithubClaimLease`,
  `GithubThreadReader`. Old-way sweep: `grep -n '"@"' GH/*.java` matches
  `GithubMarkerIdentity.java` alone. `GHT/GithubMarkerIdentitySpec`: a data table of the kind,
  the tenure and the fallback, which pins that every identity written before this task is
  written the same after it. Verify: the spec and the sweep.
- [ ] 3.5 The GitHub writes read the core. `GithubLabelOps.transition` takes `StateLabels` for
  its target, mapped by `GithubStateLabels`; `GithubStateWrites`, `GithubStaleClaimRemoval`,
  `GithubClaimLease` and `GithubIndexRepair` ask `ThreadTransition`. `removeStaleClaim` and
  `repairIndex` read the thread again and carry out the plan of task 2.8, in the order they
  have today. The claim verifies itself by `thread.claim()`. `GithubHeartbeat` reads the
  live claim from `thread.claim()` and keeps its comparison with its own instance until task
  5.7 replaces it. Delete `GithubClaimWindow`, `GithubClaimComment` and `GithubTrackerFacts`,
  whose last callers this task moves; the heartbeat and the removal find their comment by the
  marker id of the live claim's version. Verify: the existing specs of the five write classes
  are green without an edit of their expectations;
  `grep -rn "GithubClaimWindow\|GithubClaimComment\|GithubTrackerFacts" adapters/github/src`
  is empty; `grep -rn "labels\.\(ready\|working\|needsHuman\|delivered\)()" GH`
  matches `GithubStateLabels.java` and the listing queries alone; the scenario "Both adapters
  name the observed shape alike" is marked.
- [ ] 3.6 The in-memory adapter becomes a medium (FR9, D3). `IM/TrackedTask` keeps the
  snapshot, the designators, the labels, the entries and the last report and summary; the
  fields `state`, `abortCount`, `recoveryCount`, `lastAbortAt`, `lastAckAt`, `lastClaimHolder`
  and `lastParkReason` go. `IM/TrackedTaskFacts` is deleted. `IM/ClaimLeases`,
  `IM/InMemoryWriteOps`, `IM/InMemoryLeaseOps` and `IM/TrackedTaskEntries` ask `TaskThread`,
  `ThreadTransition` and the plans. The log kind `HEARTBEAT` goes. A claim is won when the
  claimant's marker is `thread.claim()`, and no longer refused by a working state. The held
  mark of a tenure is replaced through the position stored with the claim, and
  `heldOfLiveClaim` goes with `TrackedTaskFacts`. A closed task is delivered as
  `TaskThread.gone(reason)`, and the harness can seed a closure reason. `InMemoryTrackerSeeding`
  and `InMemoryTrackerHarness` seed labels and markers. Verify: `InMemoryTrackerContractSpec`
  is green; the first three and the fifth comparison of spec 1.7 are green, and the fourth
  (the beat) turns green in task 5.7; `grep -n "abortCount\|lastClaimHolder" IM/*.java` is empty; the
  two scenarios of "The in-memory adapter holds no thread rule" are marked.
- [ ] 3.7 `TF/app/port/tracker/contract/TrackerContract.groovy` gains the properties of FR19:
  after each of the nine writes the delivered thread ends in the marker of the write and wears
  the labels of `ThreadTransition`, and a task marked as held twice under one tenure carries
  one held marker. Verify: green on `InMemoryTrackerContractSpec` and on
  `GithubTrackerContractSpec`, and the three scenarios of "Contract suite covers the thread"
  are marked.
- [ ] 3.8 Run the specs of `application` and `bootstrap` that use the in-memory tracker.
  For each that changed its result, write into this task the spec, the rule of D3 that changed
  it, and whether the spec asserted a rule of the old test double. Correct the spec only where
  it asserted the old double. Verify: the list is in this task, and the named specs are green.
- [ ] 3.9 The identity spec of the thread row of D15. `BAT/ThreadIdentitySpec`, one spec
  that holds both adapters (the in-memory tracker and the GitHub adapter over its stand-in): the same generated sequence of port calls on each, then
  `fetchTask`, `listReady` and `listOpen`. Assert that the three reads of one adapter agree on
  every question, and that the threads of the two adapters are equal after the adapter's own
  ids and times are normalised. Verify: green over at least 1000 sequences (M5).
- [ ] 3.10 Remove the row of `ClaimLeases` and `GithubIndexRepair` from
  `docs/sync-pair-registry.md`, and note under "dissolved pairs" that
  `TrackerShape.repairPhrase()` owns the phrase (D14). Remove both `Kept in sync with` markers.
  Verify: `grep -rn "Kept in sync with" IM GH` shows neither class.

## 4. The readers ask the thread (FR5, FR6, FR8, NFR-O1, UX1, UX4, D4, D9)

- [ ] 4.1 `A/lease/Reaper`, `A/lease/StalenessMemory`, `A/lease/TrackerRepair` and
  `A/lease/TrackerObservation` read `thread.shape()` and `thread.claim()`. Delete
  `A/lease/TrackerShapeClassifier` and the converter `TrackerObservation.readyFacts`. Verify:
  the specs of the reaper are green, and
  `grep -rn "TrackerShapeClassifier" --include=*.java --include=*.groovy .` is empty.
- [ ] 4.2 `A/sandboxlifecycle/TenureOwnershipPass` reads `thread.shape()` of the open tasks it
  is given (`:86`). Verify: `TenureOwnershipPassSpec` is green with its verdict table unchanged.
- [ ] 4.3 `A/TakeDisposition`, `A/take/RevocationReason`, `A/take/ParkLanding`,
  `A/take/FinishLanding`, `A/TakeOutcomeDispatch`, `A/TakeWorkRouter`, `A/take/TakeCrashAbort`
  and `A/take/TakeQuarantinePark` read `thread.state()`, `thread.tenureBoundary()` and
  `thread.abortFacts()`. A working state with no instance and an awaiting state with no reason
  get their sentence in `RevocationReason` and in the refusal of `TakeDisposition`. Verify:
  the specs of the eight classes are green, and spec 1.2 is green with `@PendingFeature`
  removed.
- [ ] 4.4 The board shows the shape (FR5, NFR-O1, UX1, UX4). `AB/BoardModel`, `AB/WorkingRow`,
  `AB/AwaitingHumanRow` and `AB/json/BoardJsonMapper` read `shape()`, `state()` and `claim()`;
  the text and the JSON gain the shape of an open row, and an awaiting row with no reason
  prints "not recorded". Verify: spec 1.5 is green; the two scenarios of "An open task shows
  the shape of its thread" are marked; the JSON schema spec of the board lists the new field.
- [ ] 4.5 Collapse the port (D4). `PA/ListedTask(ref, title, thread)` replaces `ReadyTask` and
  `OpenTask`; `TrackerTask` loses `state`, `abortFacts`, `finished` and `tenureBoundary`;
  `TrackerFacts` is deleted; `repairIndex` takes a `TaskThread`, and
  `RepairIndexResult.Repaired` and `Unchanged` carry a `TaskThread thread` in place of
  `TrackerFacts facts`, read at `A/lease/Reaper.java:249`; the record `A/lease/TrackerRepair`
  carries the thread too. The decorators follow:
  `A/CommentBudgetTracker`, `A/lease/EpochRecordingTracker`, `PA/TrackerHealthTracker`, the
  fixture `DelegatingTracker`, and the sample plugin under `gnomish-plugin-api/sample`.
  Verify: the compile of every module;
  `grep -rnw "ReadyTask\|OpenTask\|TrackerFacts" --include=*.java --include=*.groovy .` is
  empty outside build directories; the two scenarios of "An adapter delivers the thread and
  concludes nothing" are marked.
- [ ] 4.6 Add `BT/ThreadFactOwnerSpec` (D15, M2): no production class outside `DC` calls
  `kind()` of a `Marker`, matches on a `Marker` record, or calls `entries()` of a `TaskThread`.
  The two codecs (`GH/GithubThreadReader`, `IM/TrackedTask`) build markers and read none.
  Verify: green, and the spec's negative feature is red for a fixture class that switches over
  a marker kind.

## 5. The tenure (FR11, FR12, FR13, NFR-R2, G4, M3, D3, D4, D7, D8, D9)

- [ ] 5.1 Add `DC/Tenure`. `A/lease/ClaimEpochBook` holds `Map<TaskRef, Tenure>` with
  `issued(Tenure)`, `ended(Tenure)`, `held(TaskRef)`, and `epochFor(String)` kept for
  `ClaimEpochSource`. Callers to wire: `A/lease/EpochRecordingTracker`, `A/TakeClaimAndWork`,
  the fixture `GithubTrackerFixtureAdapter`. `ClaimEpochBookSpec` keeps its features, written
  over tenures. Verify: green, and no file under `adapters/git` is in the diff of this task.
- [ ] 5.2 One value in the heartbeat, the flag and the sweep. `A/lease/HeldClaims` holds a set
  of `Tenure`; `A/lease/HeldClaim` is deleted; `ClaimBeat.register` takes a `Tenure` and
  `ClaimBeat.epochOf` is deleted with `InstanceHeartbeat.java:209-211`;
  `A/lease/ClaimLossFlag` and `A/lease/ClaimLostSink` are keyed by `Tenure`;
  `A/lease/LiveTenures` is a set of `Tenure`; `A/serve/ServeShutdown.java:130-132` asks
  `book.held(ref)`. Verify: the specs of the five classes are green; the scenarios "The
  shutdown stops the tenure the book holds" and "A late answer about a former tenure leaves
  the present one alone" are marked; `grep -rn "Map<.*ClaimEpoch>" application/src/main` finds
  no declaration (M3 reads: the book's map is keyed to `Tenure`).
- [ ] 5.3 Rename `A/ClaimTenure` to `ClaimLiveness` in `A/ServeAssembly`, `A/serve/ServeShutdown`,
  `A/SlotWiring` and `A/TakeHeartbeat`, and drop the *Legacy* part of the glossary entry.
  Verify: the compile, and `grep -rnw "ClaimTenure" --include=*.java --include=*.groovy .` is
  empty.
- [ ] 5.4 "Still ours" by the tenure (D8). Add `TaskThread.heldUnder(Tenure)`;
  `TerminalWriteRetry.guarded` takes `(Tracker, Tenure, Runnable)`; its callers
  `A/take/GuardedPark` and `A/take/FinishEffect` pass the run's tenure;
  `A/take/ClaimBoundaryCheck` is handed the tenure and asks `heldUnder`. The skip of
  `A/serve/FeedCycle.java:170-185` is not edited. This task closes on its own spec and
  scenarios, whatever task 1.8 recorded. Verify: spec 1.8 is green; the two scenarios of
  "Still ours is asked of the thread with the tenure" are marked;
  `grep -n "instanceId.value()" A/take/ClaimBoundaryCheck.java A/take/TerminalWriteRetry.java`
  is empty.
- [ ] 5.5 The mapping of D9. `BoxOwner.of(Tenure)` and `BoxOwner.tenureOn(TaskRef)`;
  `SD/RunOwnership.presentOwner()` and `A/lease/LiveTenures.holds(String taskKey, BoxOwner)`
  use them; `A/sandboxlifecycle/TenureOwnershipPass` stops reading an instance and an epoch as
  two values. Verify: `BoxOwnerSpec` covers both directions and the owner with no epoch; the
  two scenarios of "The owner of a box and a tenure are mapped in one place" are marked.
- [ ] 5.6 The identity spec of the book row of D15, and its gate. `AT/lease/TenureIdentitySpec`
  on the in-memory tracker: claim a task, and assert that the tenure the claim issued is the
  same value in the book, in the beat's set, under the loss flag, in the guard of a park and in
  `RunOwnership.presentOwner()` mapped back. Widen `BT/TenureBookWriterBoundarySpec`: no
  production class but the book declares a field whose type maps a `TaskRef` or a `String` to a
  `ClaimEpoch` or to a `Tenure`. Verify: both green, and the scenario "A second map of tasks to
  epochs fails the build" is marked on the gate's negative feature.
- [ ] 5.7 The beat by the tenure (D3, D4, D8). `Tracker.heartbeat` takes `(Tenure, String)`
  in place of `(TaskRef, String)`. `A/lease/HeartbeatBeater.java:67` passes the tenure it
  beats, which `HeldClaims` holds since task 5.2. `GH/GithubHeartbeat` and `IM/ClaimLeases.beat`
  answer "claim gone" unless `thread.heldUnder(tenure)`; the comparison with the adapter's
  own instance at `GH/GithubHeartbeat.java:87` goes. The decorators and the sample plugin
  follow, as in task 4.5. The contract suite gains the property: a beat under a tenure that
  lost the claim answers "claim gone" on both adapters. Widen `BT/ThreadFactOwnerSpec`: no
  production class outside `DC` and the report classes the spec lists, each with its reason,
  calls `holder()` of a `ClaimFacts` or reads the holder of `ClaimFacts.Live`, so "whose
  claim is it" is compared in `heldUnder` alone. Verify: the fourth comparison of spec 1.7 is
  green with `@PendingFeature` removed; the two scenarios of "A beat is taken only for the
  tenure that holds the live claim" are marked; the widened gate is green, and its negative
  feature is red for a fixture class that compares the holder of a claim with an instance.

## 6. Work intake (FR16, FR17, FR18, G5, UX2, D11, D12)

- [ ] 6.1 `A/daemon/RestartBackoff.nextBackoff` computes through `DC/Backoff` and keeps its
  counter and its jitter. Verify: `RestartBackoffSpec` is green without an edit of its
  expectations.
- [ ] 6.2 Add `DC/Intake`, `IntakeAnswer`, `IntakeRefusal`, `IntakeSelection`, `HoldsInForce`
  and `IntakeInputs` (the moved `AB/EligibilityInputs`), by D11. `A/condition/ProviderConditionView`
  implements `HoldsInForce`. `DT/coordination/IntakeSpec`: a data table of the five reasons in
  their order, the two admissions, and `whyEmpty()` for its four answers. Verify: green, and
  the three scenarios of "Work intake gives one answer with its reason" are marked.
- [ ] 6.3 The feed selects through `Intake.select`. Consumers to wire: `A/take/FeedSelection`,
  `A/TakeBareAuto`, `A/serve/FeedCycle`, `A/serve/FeedHold`, `A/serve/FeedTracker`,
  `A/take/OpenFrontGate`. Delete `A/take/FeedPolicy`, `A/take/HeldTaskPolicy` and
  `A/take/BackoffPolicy` with their specs, whose features move to `IntakeSpec`. Verify: the
  specs of the feed are green; spec 1.10 is deleted with `BackoffPolicy` and its counts are
  features of `BackoffSpec`; `grep -rnw "FeedPolicy\|HeldTaskPolicy\|BackoffPolicy" --include=*.java --include=*.groovy .`
  is empty.
- [ ] 6.4 `A/BareTakeClaimWalk.java:141-171` and `A/serve/IdleTiming.java:55-58` build their
  line and their idle state from `IntakeSelection.whyEmpty()`. Verify: the specs of both are
  green with the sentences of today, and the scenario "An empty selection explains itself" is
  marked.
- [ ] 6.5 The board prints the answer. `AB/BoardModel.java:126-127`, `AB/ReadyRow`,
  `AB/ReadySummary`, `AB/BoardLabels` and `AB/json/BoardJsonMapper` take `IntakeAnswer`;
  `AB/EligibilityPolicy` and `AB/EligibilityReason` are deleted; the summary gains the count
  "not in the queue". Verify: the specs of the board are green; the two scenarios of "The
  board prints the intake answer of the core" are marked.
- [ ] 6.6 The identity spec of the intake row of D15, and its gate. `AT/IntakeIdentitySpec`:
  generated queues, one set of inputs and one instant; the answers in the feed's selection and
  the annotations of the board are equal for every task. Retarget
  `BT/HeldTaskPredicateOwnerSpec` to `Intake` and widen it: `abortFacts()`, `heldBy()` and
  `returned()` of a thread are called in `DC` and in the report classes it lists, each with
  its reason, and `multipliedBy(2)` appears in `Backoff` alone. Verify: both green, and the
  two scenarios of "The feed and the board read the same intake answer" are marked.

## 7. The end of a tenure (FR14, FR15, NFR-R4, NFR-O2, M4, D10)

- [ ] 7.1 `A/ClaimOutageRelease` gets the entries `afterFailure` and `revoked`, and its
  release ends the tenure in the book whether the tracker took the release or not. Consumers
  to wire: `A/ClaimedRunFailureDispatch.java:212-219`, `A/take/RevocationHandler.java:87`,
  `A/TakeContainerEngineExecution.java:157`. This is the one declared change of an exit code:
  a revoked run whose release fails exits 14. Verify: spec 1.11 is green, with the exit code
  14; the three scenarios
  of "The release of a claim has one owner" are marked; the `Kept in sync with` markers of
  `RevocationHandler` and `TakeContainerEngineExecution` still name each other and their text
  names the release owner. After `drive-task-run-over-medium` the stop of a revoked run has
  one handler, `A/take/RevocationHandler`, for both execution modes. The release is one line
  there, and the pair with `A/TakeContainerEngineExecution` no longer exists. Whichever of the
  two changes comes second starts with `/opsx:update`.
- [ ] 7.2 Add `BT/ReleaseOwnerSpec`: `Tracker.release` is called in `A/ClaimOutageRelease` and
  in the decorators of the port alone, each listed and asserted reached. Verify: green (M4),
  and its negative feature is red for a bare call.
- [ ] 7.3 The abort record through the guard. `A/take/AbortHandler.java:175-190` writes the
  record with `TerminalWriteRetry.guarded` and maps the four results by the table of D10. Widen
  `BT/ParkOwnerSpec` to `Tracker.recordAbort`. `AT/take/AbortRecordRetrySpec` on the in-memory
  tracker in `DelegatingTracker`: the record lands after one unavailable answer; it is skipped
  for a lost claim; it is given up at the bound with `ABORT_RECORD_FAILED`; the virtual clock
  shows that the abort ends no later than the bound of a final write; an interrupt during
  the wait ends it at once. In each of the first four the run returns the aborted result and
  its exit code. The existing specs of `AbortHandler` that pin an immediate return against a
  dead tracker are rewritten to the modified requirement, and the task lists each of them.
  Correct the class comment of `A/take/TerminalWriteRetry.java:24-25`, which says the abort
  path is not wrapped. Verify: green; the fourth scenario of "Terminal tracker writes retry
  against an outage", the two of "The abort record is a guarded final write" and the
  scenario "A dead tracker delays an abort within the bound and does not change it" are
  marked; the exit code table spec of `unify-run-ending` is green without an edit.

## 8. The plugin API and the documents (UX5, U6, NFR-O3, D16)

- [ ] 8.1 Close the API work (D16). Write the rows of `gnomish-plugin-api/README.md`: every
  moved type with its old and new package, every replaced type with what replaces it
  (`RepairIndexResult` included), the two optional components, and the new first parameter
  of `heartbeat`. Then the one version of the series, by the rule of D16. Read the newest row
  of the table "Versioning" in that README. If it names a change of the series
  (`answer-git-questions-once`, `own-sandbox-box`, `answer-tracker-calls-once`,
  `unify-run-ending`, `single-entry-task-run`, `model-branch-register-pair`, `unify-reports`),
  do not raise the version: append the breaks of this change to that row, with the name
  `model-task-coordination`, and to the comment above the version in
  `gnomish-plugin-api/build.gradle`. If it names no change of the series, raise the version
  by one minor step, write a new row that names `model-task-coordination` and its breaks, and
  name them in that comment. Run `updateApiCompatibilityBaseline`, then `japicmpApiGate`.
  Verify: the gate is green; the README table names all twelve moved types; exactly one row
  of "Versioning" at or above the version task 0.1 recorded names `model-task-coordination`;
  the task records which of the two arms it took.
- [ ] 8.2 `docs/guides/adapter-author-guide.md`: an adapter maps its storage to labels and
  markers and derives nothing; the contract suite and what its thread properties check; the
  list of marker kinds with what each must carry. Verify: the guide names `TaskThread.of` and
  `ThreadTransition`, and no sentence asks an adapter to compute a fact.
- [ ] 8.3 `docs/guides/operator-guide.md` and the release notes of the version in work: the
  abort fuse counts the aborts of every instance (NFR-O3), the board names window shapes and
  "not in the queue", an awaiting task with no recorded reason. Three more for the release
  notes, and the first two for the guide too. A task that a human returns after the fuse
  parked it keeps its count: repair the cause before the return, because one more abort
  before a persisted round parks the task again at once, and a return no longer gives the
  full threshold (the answer (a) to Q1). An abort during a tracker outage holds its slot, or
  the process of a `take` from cron, for up to ten minutes. A revoked run whose release
  failed exits 14 and no longer 12 or 13. Verify: each of the six is in the release notes,
  and the first five are in the guide.
- [ ] 8.4 Check the text of D18 against the code as built (the name of the ADR, the name of
  `ThreadFactOwnerSpec`) and write any correction into the bullet under "Operator follow-up".
  Verify: the bullet names files that exist.

## 9. The final gate

- [ ] 9.1 The old-way sweeps of D15, all at once: the nine deleted classes of `GH`,
  `TrackedTaskFacts`, `TrackerShapeClassifier`, `FeedPolicy`, `EligibilityPolicy`,
  `HeldTaskPolicy`, `BackoffPolicy`, `HeldClaim`, `ReadyTask`, `OpenTask`, `TrackerFacts`,
  `ClaimTenure`; `git diff --stat <the commit task 0.1 recorded> -- gittransfer gitobjects
  adapters/git` is empty. The comparison is with that commit and not with `origin/main`,
  because the branch of the pull request holds the edits of the siblings to those modules,
  and the clone has no local ref `main`. Verify: every grep is empty (M7).
- [ ] 9.2 `./gradlew check` at the root, once. Verify: green, with the mutation gate.
- [ ] 9.3 `./gradlew checkSpecContract --changes`, `openspec validate model-task-coordination
  --strict` and `scripts/check-merged-specs.sh model-task-coordination`. Verify: all three
  green, and every scenario of the five deltas has its marker.

## Operator follow-up

- Apply the rule edit of design D18 to `.claude/rules/domain-driven-design.md` on `main`, in a
  commit of its own after the pull request has merged. Subject: `docs(rules): name task
  coordination in the scope of the domain rule`. Check:
  `grep -n "coordination of tasks" .claude/rules/domain-driven-design.md`.
- Decide Q1 of the proposal (whether a human's return ends the abort streak). Task 2.6 does
  not start before the answer. The task is written for the advised answer (a).
- Decide Q3 of the proposal: the condition for a git version probe that docker refused goes
  to `model-daemon-conditions`, which defers it for the second time.
- Decide Q4 of the proposal: whether tasks 5.3 of `answer-tracker-calls-once`, 9.5 of
  `unify-run-ending` and 9.3 of `single-entry-task-run` are updated to the one-version rule
  of design D16. Add to the proposal of `unify-run-ending`, at its line for
  `tracker/tracker-take`, the sentence that names the sync order of the shared requirement
  "Terminal tracker writes retry against an outage". This change may not edit a sibling.
- Schedule `model-daemon-conditions` (NG1 of the proposal) and its order with
  `add-vault-secrets-provider`.
