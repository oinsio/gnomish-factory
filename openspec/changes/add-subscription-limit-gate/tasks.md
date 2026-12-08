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
- [ ] 1.2 Measure the CLI's stream for an API key with an exhausted balance and record the
  typed error category in `design.md` D1 with the CLI version; if it is not `billing_error`,
  correct the `credit-billing` scenario and the mapping of 3.2 before 3.2 starts. If no such
  key can be exhausted, record the mapping as taken from the vendor's declared error list, with
  the URL. Delivered artifact: the paragraph in D1 (FR1; proposal "Open Questions")
- [ ] 1.3 Confirm against the committed reference transcripts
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

- [ ] 3.1 `StreamJsonLine` binds `is_error`, the top-level `error` category and
  `rate_limit_info` (`status`, `resetsAt`, `rateLimitType`); `StreamJsonEventMapper` keeps a
  rejected rate-limit event as an event of its own and still skips the others at DEBUG; a result
  line keeps its error flag. Verified by the mapper's specs over the scenarios of 1.1 (FR1, FR2,
  D1)
- [ ] 3.2 `RoundStatus` gains the provider-hold variant; `ClaudeDialect.status` returns it for
  a rejected event (reason `quota`, reset instant, scope from `rateLimitType`) and for the
  billing category (`credit`), and `Broken` for an error-flagged result no hold explains.
  `RoundJudgement` maps the variant to `failed/infrastructure` with the reason, `resumeAt` and
  `modelScope`. Consumer: `AgentRound` through `RoundJudgement` — the sealed type fails
  compilation at any reader that misses the variant. Old way removed: the subtype-only status.
  Verified by `ClaudeHoldReadingSpec` (all scenarios of the two `claude-dialect` requirements)
  and a scoped PIT run of `ClaudeDialect`, `RoundJudgement` (FR1, FR2, single-owner row "The
  dialect's hold reading")

## 4. A hold leaves the round as a typed refusal

- [ ] 4.1 `RunEndingRefusal` (abstract, `:domain`): `RuntimeDiskRefusedException` extends it;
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
- [ ] 4.2 `ProviderHoldRefusal extends RunEndingRefusal` (executor name, reason, optional reset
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
- [ ] 4.3 Resume after a hold: kill-point spec in the matrix — a stage round, a judge check and
  a consult each end on a hold; the next pickup starts the same round under the same attempt
  number, on the host and in a box; a second pickup under a hold is a no-op on the branch.
  Verified by `ProviderHoldResumeSpec` (NFR-R3, D3; `crash-consistency.md` item 10)

## 5. The run's result

- [ ] 5.1 `TakeResult.ProviderHeld`; `ClaimedRunFailureDispatch` classifies
  `ProviderHoldRefusal` into it, releasing the claim through `ClaimOutageRelease`; the five
  exhaustive switches (`TakeExitCodeMapper` → 17, `TakeResultDescription`, `TaskSummaryAssembler`
  → no summary, `SlotOutcomeLog`, `RunSummaryAccumulator`) gain their arm;
  `TaskOutcomeLineAssembler`'s javadoc lists `ProviderHeld` among the variants that map to no
  line; `SummaryAccumulatorListener` is unchanged (it carries no `TakeResult`).
  Verified by each sink's spec and the three scenarios of "A provider hold ends a take with exit
  17" (FR14, D4)
- [ ] 5.2 `run`: `RunExceptionReporting` and `RunExitCodeMapper` report a `ProviderHoldRefusal`
  with the executor, the reason and the reset time (operator's zone and UTC) and exit 17; no
  condition is recorded. Verified by the scenarios "A provider hold in run exits 17" and
  "Retired code is never returned" (FR14, UX4)

## 6. Tracker port and the in-memory adapter

- [ ] 6.1 `gnomish-plugin-api`: the types of a condition task (reference, record as written, the
  called-human fact) and the operations `listConditions`, `recordCondition`, `closeCondition`,
  `callHumanOnCondition`, `markHeld`; `ReadyTask` gains the held fact. MINOR version bump, the
  japicmp baseline regenerated and the break named in the module's build script. Verified by
  the module's API-compatibility task (FR16)
- [ ] 6.2 Contract suite: `TrackerConditionContract` as the new last link of the chain in
  `test-fixtures/.../tracker/contract/`, with its seeding seams; it covers every scenario of the
  four `tracker-port` requirements. Verified by the suite compiling against both adapter specs
  (red until 6.3 and 7.x) (FR15, FR16)
- [ ] 6.3 In-memory adapter: condition tasks as their own collection, never in the task map; the
  held entry in a task's thread and the fact in `TrackedTaskFacts`. Verified by
  `InMemoryTrackerContractSpec` green on the new link and a scoped PIT run (FR15, FR16)

## 7. GitHub adapter

- [ ] 7.1 Issue writes: create an issue with a label and a body, rewrite an issue's title and
  body, close an issue, list open issues by the condition label — one owner class for the
  issue-level calls, which the hierarchy change (`add-tracker-task-hierarchy`) reuses if it lands
  later. Verified by WireMock specs of each call, the unknown-status arms included (FR16)
- [ ] 7.2 The fifth label: `condition` joins `GithubLabelsValidator.KNOWN_KEYS`, the defaults,
  the provisioning list and the doctor's read probe. Verified by the scenarios "The label is
  provisioned with the others", "The label name is configurable" (FR16)
- [ ] 7.3 The condition record: the structural first line of the issue body, rendered and parsed
  by one class, tolerant of unknown fields; an unreadable record is reported to the caller as
  such. Verified by a round-trip spec and the scenarios of "A condition task is an issue with
  the condition label" (FR5, NFR-S1)
- [ ] 7.4 Exclusion: `GithubFeedQuery`, `GithubOpenQuery` and `GithubTaskFetcher` treat an issue
  wearing the condition label as no task. Verified by the scenarios of "Issues with the
  condition label are outside every task query" and "A condition task is never a task"
  (FR15, D9)
- [ ] 7.5 The held marker: a new `GithubMarkerKind`, its JSON fields (executor, account), its
  writer under the claim's tenure, and the held fact in the ready listing's history read.
  Verified by `GithubTrackerContractSpec` green on the new link and a scoped PIT run (FR9,
  FR16)

## 8. Provider conditions

- [ ] 8.1 Configuration: the optional map `factory.provider-accounts.<executor name>` with its
  config level, graded at startup; an unknown executor name is a located configuration error.
  Verified by the configuration specs and the scenarios of "An account is named by the operator
  or is default" (FR12)
- [ ] 8.2 `ProviderConditions` (application): the fold of the open conditions of one key and the
  in-force rule (the pipeline's declared executors, the factory's accounts, the clock with its
  60 s margin). Consumers arrive in 8.3, 8.4 and group 9. Gate `ProviderConditionOwnerSpec` in
  `:bootstrap`: the port's condition operations are called from this owner's files only.
  Verified by its specs on virtual time over every scenario of "A condition is in force by its
  time or by a human" and "Open conditions of one account are read as one" (FR6, NFR-R2,
  NFR-R4, D6, D10)
- [ ] 8.3 Recording: on `ProviderHeld`, in this order — record or update the condition, mark the
  task as held with the note, release the claim; the strike rule (a strike only when the
  replaced time has come) and the call to a human at three. Kill-point specs for the three
  windows of the design's table, each followed by a second recovery pass that changes nothing.
  Verified by `ProviderHoldRecordingSpec`, the kill-point specs and the scenarios of "A provider
  hold is recorded as a condition task", "Repeated holds call a human", "The hold is recorded
  before the task is given back" (FR5, FR11, NFR-R1, NFR-O2)
- [ ] 8.4 Closing: after a round completes, close every open condition of the key that covers
  it; nothing else closes one. Verified by the five scenarios of "A condition is closed by
  success or by a human" (FR10, D6)
- [ ] 8.5 Race spec `ConditionRecordRaceSpec`: two recorders of one key on real threads, against
  the in-memory adapter and against the GitHub stand-in; one folded view, one close ends both.
  Verified by the spec, 20 runs green (NFR-R2, D10; `lock-scope.md`, "Writers from different
  processes")

## 9. Holding claims and rounds

- [ ] 9.1 The feed's one hold question: one method composing `DaemonConditions.anyOpen` and "an
  all-model provider condition is in force"; `FeedCycle.held` and `FeedCycle.claimOrAbandon`
  call it; the conditions are listed once per cycle. Gate `FeedHoldOwnerSpec`: `anyOpen` is
  called from that method only. Verified by the gate and the scenarios of "The feed claims
  nothing under an all-model provider condition" (FR7, NFR-P1, D7, D11)
- [ ] 9.2 The held-task predicate, written once: `FeedPolicy.selectClaimCandidates` (through
  `FeedSelection` and `BareTakeClaimWalk`) and the board's `EligibilityPolicy` with a new
  `EligibilityReason` both call it. Verified by `HeldTaskEligibilitySpec` driving both over one
  table and the scenarios of "A held task is skipped by the daemons its condition holds" and
  "Bare take waits under a condition" (FR9, D7)
- [ ] 9.3 The round gate: a domain port asked before a stage round (`StageAttemptLoop`), before
  an executor check (`CheckRounds`) and before the consult of `add-decision-arbiter`, raising
  `ProviderHoldRefusal` when a condition in force covers the round's executor, account and
  configured model; the refusal names the condition, and 8.3 marks the task. `run` and an
  explicit `take <ref>` are wired with the gate that admits everything. Identity spec
  `RoundGateFlowSpec`: under a condition covering the stage's model the fake agent's launch log
  is empty; under one covering another model the round runs. Verified by that spec and the
  scenarios of "A round a condition covers is not started" and "Explicit take consults no
  condition" (FR8, FR13, NFR-C1, D7, D8)

## 10. Operator's view

- [ ] 10.1 Operator events: one WARN "held by a provider condition" and one for an unreadable
  condition record, each with its catalog code, and one INFO "no provider condition holds"; the
  held line goes through the repeat suppressor. Verified by `LogContractGateSpec`,
  `LogExpectationGateSpec` and the scenarios of "A hold is reported once per instance" and "An
  unreadable record holds nothing" (NFR-O1, NFR-S1; `logging.md`)
- [ ] 10.2 The texts a human reads, each rendered by one owner: the condition task's title and
  body (how to end the hold, the setting that names an account), the note on a stopped task,
  the lines of `take` and `run`. Verified by their render specs and UX1–UX4 (UX1–UX4, NFR-O2)

## 11. Documentation

- [ ] 11.1 `docs/glossary.md`: **provider hold**, **condition task**, **provider condition**;
  the entry of **daemon condition** gains the sentence that tells the two apart. Verified by
  `checkSpecContract` and the glossary's own gate
- [ ] 11.2 `docs/adr/`: one ADR — a fact that belongs to an account is recorded once in the
  tracker, held without a probe and closed by time or a human; its relation to ADR 0019
  (decision 5: the level follows the owner of the truth). `design.md` D5–D7 reference it
- [ ] 11.3 Operator guides: the label dictionary and the return paths in `operator-guide.md`
  (the fifth label, exit 17, the condition task and how to end it), the feed's holds in
  `operator-guide-serve.md`, `factory.provider-accounts` in the configuration table; the adapter
  author guide's operation list and count. Verified by the guides' link and key gates
- [ ] 11.4 `.claude/rules/crash-consistency.md` gains nothing new; `.claude/rules/lock-scope.md`
  cites `ConditionRecordRaceSpec` as a second model of a step with no winner. Verified by review

## 12. End to end and the gate

- [ ] 12.1 Flow spec on the in-memory tracker with the fake agent: M1 (attempt limit 3, a quota
  on every round: 0 attempts, 0 escalations), M2 (two factories on one account, ten ready
  tasks: 0 claims on the second, 0 launches on either), M3 (after the close the interrupted
  task is first and keeps its attempt number), M5 (0 launches while in force). Verified by
  `ProviderConditionFlowSpec` (M1, M2, M3, M5)
- [ ] 12.2 Flow spec with two accounts: the second factory claims the interrupted task on its
  first cycle after the claim TTL (virtual time) and finishes it. Verified by
  `ProviderConditionTwoAccountsSpec` (M4, G4)
- [ ] 12.3 `openspec validate add-subscription-limit-gate --strict`,
  `scripts/check-merged-specs.sh add-subscription-limit-gate` and
  `./gradlew checkSpecContract` green; every FR, NFR and UX of the proposal has an implementing
  entity (`grep`, `traceability.md`)
- [ ] 12.4 The root `./gradlew check`, once, with every survivor fixed; then the commit message
  recommended to the human (the agent does not commit)

## Workflow follow-up

- After the archive: the change that commits and pushes a broken host round (proposal NG1), as
  the operator queued it.
