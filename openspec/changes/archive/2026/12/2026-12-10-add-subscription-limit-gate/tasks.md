# Tasks: add-subscription-limit-gate

Builds on `add-decision-arbiter`: groups 2 and 4 build on its `InfrastructureReason` and its
consult round. Per-task verification follows `.claude/rules/verification-scope.md`: the named
specs and a scoped PIT run for the classes a task changed; the root `check` runs once, in
group 12. Each scenario of the deltas gets its `// Scenario:` marker with the test that
exercises it.

## 1. Reference streams and the fake agent

- [x] 1.1 Add fake-agent scenarios under `test-fixtures/.../fake-agent/scenarios/`:
  `quota-all-models` (a rejected `rate_limit_event` with `resetsAt` and `five_hour`, the
  synthetic assistant line, a result line `subtype: success`, `is_error: true` with a `result`
  text), `quota-no-result-text` (the same, the result line without a `result` key),
  `quota-family` (`seven_day_opus`), `quota-no-reset`, `credit-billing` (top-level error
  category `billing_error`, no rate-limit event), `error-flagged-success` (`is_error: true`, no
  hold), and `quota-then-plain` chained by `next-scenario`. Verified by
  `FakeAgentScenarioLibrarySpec` listing them (FR1, FR2)
- [x] 1.2 Measure the CLI's stream for an API key with an exhausted balance and record the
  typed error category in `design.md` D1 with the CLI version; if it is not `billing_error`,
  correct the `credit-billing` scenario and the mapping of 3.2 before 3.2 starts. If no such
  key can be exhausted, record the mapping as taken from the vendor's declared error list, with
  the URL. Delivered artifact: the paragraph in D1 (FR1; proposal "Open Questions")
- [x] 1.3 Confirm against the committed reference transcripts
  (`adapters/agent/src/test/resources/stream-json-reference/`) which lines carry `is_error` and
  `rate_limit_event` today, and that every round they record still completes under FR2; report
  the lines found. Verified by the reference replay specs staying green after 3.1 (FR2)

## 2. Executor contract

- [x] 2.1 `InfrastructureReason` gains `QUOTA("quota")` and `CREDIT("credit")`;
  `ResultReading.executorReason` keeps both from an executor's own file and still drops
  `environment`. Verified by `WireVocabularyRoundTripSpec` over `values()` (scenario "Reason
  tokens round-trip"), `InfrastructureReasonReadSpec` extended to `quota` and `credit` (scenario
  "A reason an executor may name survives its result file") and the scenario "An executor's own
  quota claim is kept" (FR3, D2)
- [x] 2.2 `ExecutorResult` gains the optional `resumeAt` (epoch seconds) and `modelScope`, read
  only beside `quota` and `credit`; an unusable `resumeAt` reads as absent. Verified by the five
  scenarios of "A provider hold carries its time and its scope" (FR3, D2)
- [x] 2.3 `ModelScope` in `:domain`: the one owner of "does this scope cover this model id"
  (equality or a `-`-delimited segment; empty covers all). Verified by its data-driven spec and
  the scenario "A scope entry covers a model by its family segment" (FR3, D2, single-owner row
  "The model-scope match")
- [x] 2.4 Conformance kit: one case for a result carrying `quota`, `resumeAt` and a scope —
  `KitCase` and the case list of `stand-in/steps/executor-run.sh` change together (declared
  pair). Verified by `KitCaseScriptIdentitySpec` (FR3)

## 3. Claude dialect

- [x] 3.1 `StreamJsonLine` binds `is_error`, the top-level `error` category and
  `rate_limit_info` (`status`, `resetsAt`, `rateLimitType`); `StreamJsonEventMapper` keeps a
  rejected rate-limit event as an event of its own and still skips the others at DEBUG; a result
  line keeps its error flag. Verified by the mapper's specs over the scenarios of 1.1 (FR1, FR2,
  D1)
- [x] 3.2 `RoundStatus` gains the provider-hold variant; `ClaudeDialect.status` returns it for
  a rejected event (reason `quota`, reset instant, scope from `rateLimitType`) and for the
  billing category (`credit`), and `Broken` for an error-flagged result no hold explains.
  `RoundJudgement` maps the variant to `failed/infrastructure` with the reason, `resumeAt` and
  `modelScope`. Consumer: `AgentRound` through `RoundJudgement` — the sealed type fails
  compilation at any reader that misses the variant. Old way removed: the subtype-only status.
  Verified by `ClaudeHoldReadingSpec` (all scenarios of the two `claude-dialect` requirements)
  and a scoped PIT run of `ClaudeDialect`, `RoundJudgement` (FR1, FR2, single-owner row "The
  dialect's hold reading")

## 4. A hold leaves the round as a typed refusal

- [x] 4.1 `RunEndingRefusal` (abstract, `:domain`): `RuntimeDiskRefusedException` extends it;
  eight sites pass the supertype through — the `catch` clauses `RoundExecution.java:114`,
  `VerifyOrchestrator.java:168`, `AgentCheckBinding.java:133`, `ProgramCheckBinding.java:107`
  rethrow it; the `instanceof` arm of `SandboxCheckEnvironmentSource.disposed` (`:183`) and the
  multi-catch of `TakeDispositionResume.java:68` name it; the catch-alls
  `ProgramStageExecutor.inRound` (`:145`) and `DecisionTransition.consult` (`:185`) gain its
  rethrow before their `catch (RuntimeException`, so every other throw keeps its classification
  (a consult that throws stays a `CannotConsult`, NFR-R2 of `add-decision-arbiter`). The
  classifier `OperatorPreconditionRefusals.java:46` stays on the concrete type. Old-way sweep,
  reported with its hits: `grep -rn "RuntimeDiskRefusedException" --include='*.java' */src/main
  adapters/*/src/main sandbox/*/src/main` — every hit is a declaration, a javadoc, a raise, the
  classifier, or routed through the supertype. Gate `RunEndingRefusalPassThroughSpec` in `:bootstrap` (scan asserted
  reached). Verified by that gate and by `RuntimeDiskRefusalPassThroughSpec`,
  `RuntimeDiskFlowSpec`, `FailedRoundDiskResumeSpec` staying green (FR4, D3)
- [x] 4.2 `ProviderHoldRefusal extends RunEndingRefusal` (executor name, reason, optional reset
  instant, `ModelScope`), raised at the one mapping of a contract result into an engine result
  when the reason is `quota` or `credit`. Consumers, each shown to go through the owner:
  `ProgramResultMapping.failed` is the one raise; its callers `ProgramStageExecutor.java:128-144`,
  `CheckRound.java:197`, `ResumeVerificationStageExecutor.java:113` and `ConsultResultMapping.java:64,122`
  take the refusal from it. Sweep, reported with its hits:
  `grep -rn "failureClass()" --include='*.java' */src/main adapters/*/src/main` — every reader
  of a contract result's class is the mapping, or is listed with its reason. Gate
  `ProviderHoldOwnerSpec` in `:bootstrap`: `InfrastructureReason.QUOTA` and `.CREDIT` are spelled
  only in the dialect, the result reading, the mapping and the wire spec. Verified by the gate
  and the six scenarios of "A provider hold is not a verdict" (FR4, D3)
- [x] 4.3a The round's answer file from the factory's side (D13, FR17). Before this task
  starts, `/review-artifacts add-subscription-limit-gate D13` runs scoped to that decision
  (`design-decisions.md`, "A decision added during implementation is reviewed before its task
  runs"). One owner in `:adapters:agent` puts an answer document at a round's answer path through
  `TaskExecutionEnvironment.putFile(String path, byte[] content)`. Consumers, each shown to go
  through it: (1) `ProgramStageExecutor.inRound(Request, ExecutorRequest,
  RoundEnvironmentSource.Round, @Nullable PendingTurn)` — for a terminal result that is
  `completed` and whose answer reads as a decision request (`ProgramCompletedAnswer.readingOf`),
  the request is written at `round.answerFilePath()` before `round.closeRound(…)`, on the start
  and on the terminal poll alike; a round that goes pending, a discarded round and a result with
  no answer or another answer write nothing; a refused write throws before the close and takes
  the existing `catch (RuntimeException` (the round is discarded, `failed/infrastructure`);
  (2) `RoundJudgement.replied(DialectAnswer, String answerFile, Usage)` — its direct
  `environment.putFile(answerFile, …)` (`RoundJudgement.java:172`) goes through the owner.
  `ProgramResultMapping.closeOf`, `SnapshotTipCheck`, `ResumeVerificationStageExecutor` and
  `AdmissionRule` do not change. Old-way sweep, reported with its hits:
  `grep -rn "putFile(" --include='*.java' adapters/agent/src/main` — the owner, and
  `IsolationArgv.java` (the isolation settings file, listed in the gate with that reason). Gate
  `RoundAnswerOwnerSpec` in `:bootstrap` (scan asserted reached). Verified by the gate; by a spec
  of the round's close over a scripted program on the host round source and in a box
  (`LocalBoxEnvironment`) covering the scenarios "A request stated in a result reaches the
  snapshot", "A program round's question survives a kill before its record" and "A round with no
  question leaves no answer file" of `git/git-task-persistence`; by `RoundJudgement`'s specs and
  the heirs of `PendingRoundResumeSpecBase` staying green; and by a scoped PIT run of the owner,
  `ProgramStageExecutor` and `RoundJudgement` (FR17, NFR-R3, single-owner row "The round's
  answer file, from the factory's side")
- [x] 4.3 Resume after a hold: kill-point spec in the matrix — a stage round, a judge check and
  a consult each end on a hold; the next pickup starts the same round under the same attempt
  number, on the host and in a box; a second pickup under a hold records nothing: the state
  file at the register is unchanged (no attempt, no stop, no consult). What the branch does
  under that second pickup follows the medium (D14): on the host the branch and its register do
  not move; in a box a held stage round adds exactly one local unverified-snapshot commit for
  its round, whose parent is the previous registered commit, and moves the register to it,
  while a held judge check and a held consult move nothing. The two `@PendingFeature`
  annotations of `ProviderHoldResumeSpec` are removed in this task: the stage feature (finding
  H1) asserts the box behaviour just stated, with the marker of "A held stage round closes
  unverifiable and records nothing"; the consult feature (finding H2) passes on 4.3a and
  asserts, in a box, that the pickups after the first run no program for the question — the
  resume raises it from the snapshot — that the question and options the consult receives equal
  the live round's, and that the decision count is unchanged until the consult decides, with
  the marker of "A consult hold keeps the question it was asked"; on the host the asking round
  is run again at each pickup, as the feature asserts today. Verified by
  `ProviderHoldResumeSpec` with no pending feature (NFR-R3, D3, D13, D14;
  `crash-consistency.md` item 10)

## 5. The run's result

- [x] 5.1 `TakeResult.ProviderHeld`; `ClaimedRunFailureDispatch` classifies
  `ProviderHoldRefusal` into it, releasing the claim through `ClaimOutageRelease`; the five
  exhaustive switches (`TakeExitCodeMapper` → 17, `TakeResultDescription`, `TaskSummaryAssembler`
  → no summary, `SlotOutcomeLog`, `RunSummaryAccumulator`) gain their arm;
  `TaskOutcomeLineAssembler`'s javadoc lists `ProviderHeld` among the variants that map to no
  line; `SummaryAccumulatorListener` is unchanged (it carries no `TakeResult`).
  Verified by each sink's spec and the three scenarios of "A provider hold ends a take with exit
  17" (FR14, D4)
- [x] 5.2 `run`: `RunExceptionReporting` and `RunExitCodeMapper` report a `ProviderHoldRefusal`
  with the executor, the reason and the reset time (operator's zone and UTC) and exit 17; no
  condition is recorded. Verified by the scenarios "A provider hold in run exits 17" and
  "Retired code is never returned" (FR14, UX4)
- [x] 5.3 Test only, no production code: the feature "the retired code 4 is never returned" of
  `RunExitCodeMapperSpec` asserts membership instead — every exception of the mapping table
  above it, and an unrecognised `RuntimeException`, maps through
  `RunExitCodeMapper.getExitCode(Throwable)` into the scenario's list (0, 1, 2, 3, 5, 6, 7, 8, 9, 10,
  11, 12, 15, 16, 17), spelled once in the spec. Show it
  red with one code removed from the list. Add the marker `cli/manual-run / A stopped admission
  exits with the codes of take` above the mapping table, whose two `AdmissionStoppedException`
  rows already cover it. Verified by `RunExitCodeMapperSpec` and the scenarios "Retired code is
  never returned", "Each tool failure has its exit code below 10" (code 9) and "A stopped
  admission exits with the codes of take" (FR18, D15). Before it: `/review-artifacts
  add-subscription-limit-gate D15`

## 6. Tracker port and the in-memory adapter

- [x] 6.1 `gnomish-plugin-api`: the types of a condition task (reference, record as written, the
  called-human fact) and the operations `listConditions`, `recordCondition`, `closeCondition`,
  `callHumanOnCondition`, `markHeld`; `ReadyTask` gains the held fact. MINOR version bump, the
  japicmp baseline regenerated and the break named in the module's build script. Verified by
  the module's API-compatibility task (FR16)
- [x] 6.2 Contract suite: `TrackerConditionContract` as the new last link of the chain in
  `test-fixtures/.../tracker/contract/`, with its seeding seams; it covers every scenario of the
  four `tracker-port` requirements. Verified by the suite compiling against both adapter specs
  (red until 6.3 and 7.x) (FR15, FR16)
- [x] 6.3 In-memory adapter: condition tasks as their own collection, never in the task map; the
  held entry in a task's thread and the fact in `TrackedTaskFacts`. Verified by
  `InMemoryTrackerContractSpec` green on the new link and a scoped PIT run (FR15, FR16)
- [x] 6.4 The not-open reference (D16): `ConditionTracker.recordCondition(@Nullable ConditionRef
  open, ConditionRecord record, ConditionText text)` — its javadoc states that a closed or
  unknown `open` creates a new condition task and returns its reference; the contract suite gains
  the two features of "A record aimed at a condition that is not open creates one" (a seam closes
  a condition as a human does; an unknown reference is one the adapter never minted), with their
  markers, and the marker of "A claim never acquires a condition task" on its existing feature.
  `InMemoryConditions.record` already behaves so: show each new feature red with that branch
  removed. Verified by `InMemoryTrackerContractSpec` (FR5, FR16, NFR-R2). Before it:
  `/review-artifacts add-subscription-limit-gate D16`

## 7. GitHub adapter

- [x] 7.1 Issue writes: create an issue with a label and a body, rewrite an issue's title and
  body, close an issue, list open issues by the condition label — one owner class for the
  issue-level calls, which the hierarchy change (`add-tracker-task-hierarchy`) reuses if it lands
  later. The rewrite reports the issue's state from its own response, and a 404 or 410 as "no
  such issue", so its caller can decide without a second read (D16). Verified by WireMock specs
  of each call, the unknown-status arms included (FR16)
- [x] 7.2 The fifth label: `condition` joins `GithubLabelsValidator.KNOWN_KEYS`, the defaults,
  the provisioning list and the doctor's read probe. Verified by the scenarios "The label is
  provisioned with the others", "The label name is configurable" (FR16)
- [x] 7.3 The condition record: the structural first line of the issue body, rendered and parsed
  by one class, tolerant of unknown fields; an unreadable record is reported to the caller as
  such. Verified by a round-trip spec and the scenarios of "A condition task is an issue with
  the condition label" (FR5, NFR-S1)
- [x] 7.4 Exclusion: `GithubFeedQuery`, `GithubOpenQuery` and `GithubTaskFetcher` treat an issue
  wearing the condition label as no task. Verified by the scenarios of "Issues with the
  condition label are outside every task query" and "A condition task is never a task"
  (FR15, D9)
- [x] 7.5 The held marker: a new `GithubMarkerKind`, its JSON fields (executor, account), its
  writer under the claim's tenure, and the held fact in the ready listing's history read.
  Verified by `GithubTrackerContractSpec` green on the new link and a scoped PIT run (FR9,
  FR16)
- [x] 7.5a Markers for the two scenarios D17 adds to "Issues with the condition label are outside
  every task query": `tracker/github-tracker / A later claim clears the held fact after its
  comment is removed` and `tracker/github-tracker / The removal of the marking claim keeps the
  held fact`, on the features of `GithubHeldFactSpec` that already cover them (a feature is
  added only if one is missing). No production code. Verified by `GithubHeldFactSpec` and
  `scripts/check-spec-contract.sh` (FR9, D17)
- [x] 7.6 `recordCondition` on GitHub, the not-open reference (D16): a rewrite whose response
  reports a closed issue, or no such issue, is followed by a create in the same call, and the
  new issue's reference is returned; no read precedes the rewrite. Verified by a WireMock spec
  of the three responses (open, closed, 404), the scenario "A record aimed at a closed issue
  opens a new issue" and the two contract features of task 6.4 green in
  `GithubTrackerContractSpec` (FR5, FR16, NFR-R2)

## 8. Provider conditions

- [x] 8.1 Configuration: the optional map `factory.provider-accounts.<executor name>` with its
  config level, graded at startup; an unknown executor name is a located configuration error.
  Verified by the configuration specs and the scenarios of "An account is named by the operator
  or is default" (FR12)
- [x] 8.2 `ProviderConditions` (application): the fold of the open conditions of one key and the
  in-force rule (the pipeline's declared executors, the factory's accounts, the clock with its
  60 s margin). Consumers arrive in 8.3, 8.4 and group 9. Gate `ProviderConditionOwnerSpec` in
  `:bootstrap`: the port's condition operations are called from this owner's files only.
  Verified by its specs on virtual time over every scenario of "A condition is in force by its
  time or by a human" and "Open conditions of one account are read as one" (FR6, NFR-R2,
  NFR-R4, D6, D10)
- [x] 8.2a The marker `lifecycle/provider-conditions / A task without a reset instant outlasts
  one with it` on the feature of the fold's spec that covers it (added only if none does). No
  production code: `ProviderConditions` already folds so. Verified by that spec (NFR-R2, D10)
- [x] 8.3 Recording: on `ProviderHeld`, in this order — record or update the condition, mark the
  task as held with the note, release the claim; the strike rule (a strike only when the
  replaced time has come) and the call to a human at three. Kill-point specs for the three
  windows of the design's table, each followed by a second recovery pass that changes nothing.
  Verified by `ProviderHoldRecordingSpec`, the kill-point specs and the scenarios of "A provider
  hold is recorded as a condition task", "Repeated holds call a human", "The hold is recorded
  before the task is given back" (FR5, FR11, NFR-R1, NFR-O2)
- [x] 8.3a Before 8.4. Two follow-ups of 9.3 (D3 row, D7, D10): the fold reads a record's reason
  into `InfrastructureReason` once, an unknown token as `quota`, and `ProviderCondition` hands it
  typed; `ProviderRoundGate` takes it from there and spells no reason — its row leaves
  `ProviderHoldOwnerSpec`'s allowlist and the fold's reading joins it; the same spec asserts
  `ProviderHoldRefusal.byCondition(` is called from `ProviderRoundGate` only and the public
  constructor from `ProviderHoldMapping` / `ProgramResultMapping` only. Markers for "A round
  refused by a condition is no strike" (on the `RoundGateFlowSpec` feature that asserts the
  condition is not rewritten) and "A reason this version does not know still holds" (a
  `ConditionFold` spec row). The identity spec of the row "The configured model of a round"
  gains the two cases 9.3 left out — a check and a consult of a program executor whose
  declaration names a model: the port was asked about the block's model and the request the
  stand-in received carries the same `model` key, not the declaration's (FR8, FR11, NFR-S1)
- [x] 8.3b Before 8.4, and before it `/review-artifacts add-subscription-limit-gate D19`. The
  port `StageExecutor` (`execute(Request)`, `poll(Request, PendingTurn)`) gains a default
  method answering whether `execute` for a request would answer from the record without
  starting an executor — no by default; `ResumeVerificationStageExecutor` overrides it with the
  predicate its `execute(Request)` consumes (one private method, read by both, consumed by
  `execute` only). `TransformRound.run(StageExecutor.Request, AttemptKey, TaskState,
  RoundTokenTake)` asks it before `gate.admit`: such a request is executed with no admission
  and told nothing. The engine's port is `CheckRoundRoute` (`ExecutorAdapterSelector.java:196-198`),
  the relay above the decorator: it forwards the question to its stage chain for a stage request
  (`request.check() == null`) and answers no for a check request — a unit row for each
  direction; `SnapshottingStageExecutor`, below the decorator on the host, forwards as
  `DelegatingDecoratorCompletenessSpec` requires. The resumed-verification cases live in
  `RoundGateResumedVerificationSpec` (host and box), not in the host-only `RoundGateFlowSpec`. Consumer list: that one site of the engine; `CheckRounds.answer` and
  `DecisionTransition.consult` are unchanged. `RoundGateFlowSpec`: under a condition covering
  the stage's model an interrupted verification is resumed and verified — in a box and on the
  git-mode host — the launch log is empty and the task carries no held marker; and the stage
  round after a failed resumed verification is refused. Marker for "A resumed verification runs
  under a condition". Verified by that spec and `TransformRound`'s unit spec (FR8, NFR-C1, D19)
- [x] 8.4 Closing — after 9.3, 8.3a and 8.3b (D18, D19), closed after 8.6 (D20): the port's "told after" operation
  closes the conditions of the round's admission that cover its configured model, when the round
  proved the provider answers — a `Completed` result (a decision request included), or a consult
  `Decided` / `CannotDecide`, with `UsageProvenance.REPORTED`. Told from the three sites 9.3
  names, never for a request answered from the record (D19); the explicit-`take <ref>` binding admits everything and still closes; `run` binds the
  no-op. A failed close is logged and left. `ModelScope.covers(String modelId)`: its spec gains
  the blank-id row. Nothing else closes a condition (`ProviderConditionOwnerSpec`). Verified by
  the nine scenarios of "A condition is closed by success or by a human" and the closing half of
  `RoundGateFlowSpec` (FR10, FR13, D6, D18)
- [x] 8.6 Before 8.4 is closed and before 9.2, and before it `/review-artifacts
  add-subscription-limit-gate D20`. One limit, one condition (D20). `gnomish-plugin-api`: one
  value naming a condition — `ConditionIdentity(ConditionKey key, ModelScope scope)` — read off `ConditionRecord` (components unchanged), with a glossary entry;
  `ConditionTracker.markHeld(TaskRef ref, ConditionKey condition, String note)` and
  `ReadyTask.heldBy` (`@Nullable ConditionKey`) take it instead of the key — consumers: the
  in-memory adapter (write and ready listing); on GitHub the write side
  (`GithubCorrespondence.markHeld`, `GithubMarkerWrite`, `GithubMarkerWriter`, `GithubMarker`,
  the marker's fields in `GithubMarkerFields`: `executor`, `account`, plus the scope) and the
  read side (`GithubMarkerJson`, `ParsedMarker`, `GithubHeldFact.of`, and `GithubFeedQuery`,
  which puts the held fact into `ReadyTask.heldBy`); the scope's JSON form has one owner in the
  GitHub adapter — the function `GithubConditionRecord` writes and reads its record's scope
  with — and the marker goes through it; `SampleTracker`,
  `TrackerHealthTracker`, `CommentBudgetTracker`, `EpochRecordingTracker`,
  `ProviderHoldRecorder.markHeld`; the contract features of the held fact assert the scope read back through the ready
  listing's `heldBy`, on both adapters, for an all-model and a family scope.
  `ConditionFold` groups by the value and `ConditionFold.union` is deleted (sweep: `grep -rn
  "union(" application/src/main/java/com/github/oinsio/gnomish/app/condition`, no hit left);
  `ProviderConditionView.open` and `inForce` answer per condition — every caller listed in the
  report; `ProviderHoldRecorder` updates the open condition of the hold's own identity or
  creates one, the due test and the strike being that condition's; `ProviderRoundGate` refuses
  on any in-force condition of the round's key that covers the model. Markers for "A hold of
  another scope records its own condition", "Conditions of different scopes hold separately"
  and "A round with no configured model closes only an all-model condition". Flow case in
  `RoundGateFlowSpec`: under a `fable` condition in force a round on another model meets an
  all-model hold — two condition tasks, the `fable` one unchanged; after the all-model one's
  time a round on the other model runs and closes it alone (FR5, FR8, FR10, FR11, NFR-R2)
- [x] 8.5 Race spec `ConditionRecordRaceSpec`: two recorders of one key on real threads, against
  the in-memory adapter and against the GitHub stand-in; one folded view, one close ends both.
  Verified by the spec, 20 runs green (NFR-R2, D10; `lock-scope.md`, "Writers from different
  processes")

## 9. Holding claims and rounds

- [x] 9.1 The feed's one hold question: one method composing `DaemonConditions.anyOpen` and "an
  all-model provider condition is in force"; `FeedCycle.held` and `FeedCycle.claimOrAbandon`
  call it; the conditions are listed once per cycle. Gate `FeedHoldOwnerSpec`: `anyOpen` is
  called from that method only. Verified by the gate and the scenarios of "The feed claims
  nothing under an all-model provider condition" (FR7, NFR-P1, D7, D11)
- [x] 9.2 After 8.6: the held fact names a condition by key and scope (D20), and a held task is
  skipped while that condition is in force. The held-task predicate, written once: `FeedPolicy.selectClaimCandidates` (through
  `FeedSelection` and `BareTakeClaimWalk`) and the board's `EligibilityPolicy` with a new
  `EligibilityReason` both call it. Verified by `HeldTaskEligibilitySpec` driving both over one
  table and the scenarios of "A held task is skipped by the daemons its condition holds" and
  "Bare take waits under a condition" (FR9, D7). The table has the row D17's risk note rests
  on: a task whose held fact names a key with no open condition is a candidate (NFR-S1)
- [x] 9.3 Before 8.4, and before it `/review-artifacts add-subscription-limit-gate D18`. The
  round port (D18), a twelfth component of the record `EnginePorts` with its own no-op as the
  default of the shorter constructors: asked before an executor is started and told at the
  round's final result, at three sites — `TransformRound.run(StageExecutor.Request, AttemptKey,
  TaskState, RoundTokenTake)` at its `executor.execute(start)` (never on the poll of a round an
  earlier pickup started), `CheckRounds.answer(VerifyCheck.Executor, RoundExecutor, CheckRef,
  PendingRound)` at its `executor.execute`, and `DecisionTransition.consult(StageExecutor.Request,
  Stop.DecisionNeeded)`. The engine hands the port the round's kind, executor name and executor
  block. The configured model's one owner, beside `ExecutorSettings`, two sides: the `model` key
  of a settings map as a `String`, blank when absent or no string (consumer:
  `ClaudeDialect.java:122`); and the settings of a round by kind, through the factory that kind's
  request uses — `ExecutorSettings.of(ExecutorDeclaration, StageDefinition.Executor)` for a
  stage round, `ExecutorSettings.ofCheckHalf(StageDefinition.Executor)` / `check.settings()` for
  a consult and a check, no declaration layered (consumer: the port's implementation); old-way sweep `grep -rn "MODEL_KEY" --include='*.java'` outside
  tests, each hit routed or listed as a writer; gate `RoundModelOwnerSpec`; the identity spec of
  the design's row. The implementation lives with `ProviderConditions`, is built where
  `EnginePorts` is (from `RunOrder.definition()` and the wiring the run assembly carries) and
  reads the open conditions once per round. `ManualRunAssembly`: the optional seams become one
  private value; no eighth constructor parameter, none added to `RunAssembler.assemble`.
  This task builds the asking half: the round gate: a domain port asked before a stage
  round, before an executor check and before the consult of `add-decision-arbiter`, raising
  `ProviderHoldRefusal` when a condition in force covers the round's executor, account and
  configured model; the refusal names the condition, and 8.3 marks the task. `run` and an
  explicit `take <ref>` are wired with the gate that admits everything. Identity spec
  `RoundGateFlowSpec`: under a condition covering the stage's model the fake agent's launch log
  is empty; under one covering another model the round runs. Verified by that spec and the
  scenarios of "A round a condition covers is not started" and "Explicit take consults no
  condition" (FR8, FR13, NFR-C1, D7, D8). The spec has the case D17's risk note rests on: a
  ready task with no held fact, claimed while a condition covers its stage, launches nothing

## 10. Operator's view

- [x] 10.1 Operator events: one WARN "held by a provider condition" and one for an unreadable
  condition record, each with its catalog code, and one INFO "no provider condition holds"; the
  held line goes through the repeat suppressor and names every condition task of the condition
  that holds (a duplicate of the D10 race is closed by the human too); its periodic roll-up is
  a WARN with the count (`logging.md`), marker "A hold that lasts is rolled up". Verified by `LogContractGateSpec`,
  `LogExpectationGateSpec` and the scenarios of "A hold is reported once per instance" and "An
  unreadable record holds nothing" (NFR-O1, NFR-S1; `logging.md`)
- [x] 10.2 The texts a human reads, each rendered by one owner: the condition task's title and
  body (how to end the hold — closing every open condition task of the same account and scope —
  and the setting that names an account), the note on a stopped task,
  the lines of `take` and `run`. Verified by their render specs and UX1–UX4 (UX1–UX4, NFR-O2)

## 11. Documentation

- [x] 11.1 `docs/glossary.md`: **provider hold**, **condition task**, **provider condition**;
  the entry of **daemon condition** gains the sentence that tells the two apart. Verified by
  `checkSpecContract` and the glossary's own gate
- [x] 11.2 `docs/adr/`: one ADR — a fact that belongs to an account is recorded once in the
  tracker, held without a probe and closed by time or a human; its relation to ADR 0019
  (decision 5: the level follows the owner of the truth). `design.md` D5–D7 reference it
- [x] 11.2a The board (delta `observability/tracker-board`, FR9, NFR-P1): markers for "A held
  task is annotated with its condition" and "A task held by a condition no longer in force is
  eligible"; the board's section of the operator guide names the held annotation, the
  `heldCount` and `condition` JSON fields and the third list call. Verified by the board's
  render specs, the reference fixture `board-v1.reference.json` and `checkSpecContract`
- [x] 11.3 Operator guides: the label dictionary and the return paths in `operator-guide.md`
  (the fifth label, exit 17, the condition task and how to end it), the feed's holds in
  `operator-guide-serve.md`, `factory.provider-accounts` in the configuration table; the adapter
  author guide's operation list and count. Verified by the guides' link and key gates
- [x] 11.4 `.claude/rules/crash-consistency.md` gains nothing new; `.claude/rules/lock-scope.md`
  cites `ConditionRecordRaceSpec` as a second model of a step with no winner. Verified by review

## 12. End to end and the gate

- [x] 12.0 Before the M3 half of 12.1 and before 12.2, and before it `/review-artifacts
  add-subscription-limit-gate D21`. The head-zone pick stays inside its group (D21, FR19):
  `FeedPolicy.headZonePick(List<ReadyTask>, Random)` is drawn among the returned candidates when
  any is eligible and among the fresh ones otherwise, called from
  `FeedPolicy.selectClaimCandidates(List<ReadyTask>, FeedSelection, ProviderConditionView,
  Instant, int)` — the one site, shared by the feed and `BareTakeClaimWalk`. The specs draw
  every value: a `Random` that answers each index of the zone in turn, never one fixed 0 and
  never repeated trials of a real one — `FeedPolicySpec` for the three scenarios of "The
  head-zone pick never puts a fresh task before a returned one" (markers), and
  `FeedHeldTaskSpec`'s two features ("Another account's daemon takes the held task first",
  "The interrupted task is first after the hold") re-run over each draw. `@PendingFeature`
  leaves M3 in `ProviderConditionFlowSpec`. Verified by those specs (FR19, FR9, M3, M4)
- [x] 12.1 Flow spec on the in-memory tracker with the fake agent: M1 (attempt limit 3, a quota
  on every round: 0 attempts, 0 escalations), M2 (two factories on one account, ten ready
  tasks: 0 claims on the second, 0 launches on either), M3 (after the close the interrupted
  task is first and keeps its attempt number), M5 (0 launches while in force). Verified by
  `ProviderConditionFlowSpec` (M1, M2, M3, M5)
- [x] 12.2 Flow spec with two accounts: the second factory claims the interrupted task on its
  first cycle after the reaper has returned it (virtual time; on the in-memory adapter that is
  the window grace, NG13) and finishes it. Verified by
  `ProviderConditionTwoAccountsSpec` (M4, G4)
- [x] 12.3 `openspec validate add-subscription-limit-gate --strict`,
  `scripts/check-merged-specs.sh add-subscription-limit-gate` and
  `./gradlew checkSpecContract` green; every FR, NFR and UX of the proposal has an implementing
  entity (`grep`, `traceability.md`)
- [x] 12.3a Found by 12.4: every WireMock server of the specs is built by `LoopbackWireMock`
  (`:githubapi` test fixtures; `127.0.0.1`, dynamic port), all 67 construction sites moved,
  gate `WireMockLoopbackOwnerSpec` in `:bootstrap`; `.claude/rules/testing.md` gains the rule
  in its own short section — the failure (a wildcard bind with `SO_REUSEADDR` shares a port
  with another process's loopback listener on macOS), the owner and the gate — since a rule's
  content lives in one file there and a design archives. Verified by the gate and
  `:adapters:github:pitest` green under load
- [x] 12.4 The root `./gradlew check`, once, with every survivor fixed; then the commit message
  recommended to the human (the agent does not commit)

## Workflow follow-up

- After the archive: the change that commits and pushes a broken host round (proposal NG1), as
  the operator queued it.
- `ServeShutdownWiring.runDrain` stops the daemon loops only in its shutdown hook, so between a
  finished drain and the JVM's exit the janitor still ticks. In production the two are the same
  moment; in a spec that runs a drain in-process the janitor ticks over a removed temporary
  directory and logs GF152 (seen in `ProviderConditionFlowSpec`, harmless to the gate). Pickup
  condition: the next change that touches the drain's shutdown order, or the first spec that
  fails on such a line.
