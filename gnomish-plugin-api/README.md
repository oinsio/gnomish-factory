# gnomish-plugin-api

The contract surface a third-party Gnomish Factory adapter is written against.
Everything in this artifact is an interface or a value type you may implement,
call, or construct. Nothing in it is a factory internal.

Implements FR4, FR5, UX3 of the `split-into-modules` change.

## Depending on it

One declared dependency — that is the contract (UX3):

```groovy
dependencies {
    implementation 'com.github.oinsio:gnomish-plugin-api:0.2.0'
}
```

The `domain` value types the ports are typed in (`TrackerConfig`, `ConfigError`,
`Finding`, `PollStatus`, `VerifyCheck`, …) arrive transitively — the module
exposes `:domain` as an `api` dependency, so you never declare it yourself. The
proof lives in `gnomish-plugin-api/sample`: a stand-in third-party adapter whose
build file declares this artifact and nothing else. If the surface ever stops
being self-sufficient, that module stops compiling and `check` goes red.

A verification check is not written against this artifact: it is a verdict
program speaking the executor contract, with no factory dependency at all. The
sample module ships one, `sample/verdict/sample-verdict.sh`, and a spec runs the
conformance kit against it, as `gnomish executor verify` does (FR8 of
`migrate-verify-to-executor-contract`).

## What is in it

| Surface                 | Type                                                                                                                                                                                                                                                                                                                     |
|-------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Tracker port            | `app.port.tracker.Tracker` plus its DTO family (`TaskRef`, `TrackerTask`, `TaskSnapshot`, `TrackerTaskState`, `ClaimResult`, `ClaimVersion`, `HeartbeatResult`, `RemoveStaleClaimResult`, `ReadyTask`, `OpenTask`, `HumanReply`, `AbortFacts`, `AbortRecord`, `ParkReason`, `InstanceId`, `TrackerUnavailableException`), and the condition-task surface `ConditionTracker` it extends (`ConditionRef`, `ConditionKey`, `ConditionIdentity`, `ConditionRecord`, `ConditionReading`, `ConditionTask`, `ConditionText`) |
| Tracker SPI             | `app.TrackerAdapterFactory` — constructs a live `Tracker` for one `tracker.type`, expands short refs, declares its credential env vars                                                                                                                                                                                   |
| Config-validation SPI   | `app.TrackerSubsectionValidator` — grades your adapter-owned `tracker.<type>` config subsection
| SPI context             | `app.TrackerAdapterContext` — everything the host hands the factory's one `create`: secrets, configuration, instance id, claim epochs and the host's `TimeEquipment`
| Secrets port            | `app.port.secrets.SecretsProvider` — the only way an adapter reaches a credential (NFR-S1)                                                                                                                                                                                                                               |
| Workspace port          | `domain.engine.port.Workspace` — reached transitively through `:domain`

`TrackerHealthTracker` ships alongside the port as a ready-made transparent
decorator; it is not something you implement.

## What is deliberately not in it

- **Implementations.** GitHub, the in-memory reference tracker, the git and
  agent-CLI adapters all live in their own modules.
- **`application` / `bootstrap` internals.** Use cases, the composition root and
  Spring wiring are not contract. A build check
  (`:gnomish-plugin-api:verifyModuleLayering`) fails if this module ever
  reaches a project outside `:domain` (M3).
- **Vendor internals.** The github plugin is built over a private HTTP core —
  client, rate-limit accounting, conditional-request cache, retry configuration
  — and none of it is here. A gate (`PluginApiSurfaceSpec`) fails the build if a
  vendor type ever reaches this module.
- **`@DoNotMutate`.** A build-tooling marker, not contract.

## Discovery and trust posture

Providers are found by `ServiceLoader`, one registry per port, keyed by
`type()` / `provider()`. Ship a `META-INF/services` entry naming your factory and
your provider becomes selectable — no core edit, no `plugins/` folder, no
registration call. The bundled github plugin travels that exact path: it is a jar
with the same two entries any third party would ship, and removing it disables
the github providers without touching a line of core source.

**A provider jar runs inside the factory process, with credential access.** There
is no classloader or OS isolation, so the posture is explicit: *only trusted —
first-party or operator-vetted — jars go on the classpath.* That is an operator
responsibility, not something the factory can enforce for you. What it does give
you in return is visibility: at startup it logs the discovered provider set of
every port, each entry with the artifact it came from, so an unexpected provider
is visible before any task runs. Signed jars and a managed marketplace are
non-goals for now. The sandbox port is deliberately not pluginized — a
self-declared capability passport from an untrusted jar would be a trust hole.

## Versioning

Semver, versioned independently of the rest of the build (FR5). The promise
covers this module **plus the `:domain` types it exposes transitively** — an
incompatible change to either is an api-level break. `application` internals and
`domain` types the api does not expose may change without a version bump.

Breaking releases so far — pre-1.0, a break is a MINOR bump:

| Version | Break                                                                                                                                                                                                                                                                                                                              |
|---------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| 0.2.0   | `AttemptRecord` and both `ExecutionResult` variants gained a `denials` component, replacing their old canonical constructors (fix-denial-report-attachment).                                                                                                                                                                       |
| 0.3.0   | `ClaimResult.Acquired` and `ClaimVersion` gained the claim epoch, replacing their old canonical constructors (harden-task-branch-contract, FR13).                                                                                                                                                                                  |
| 0.4.0   | `Tracker` gained `repairIndex`; `removeStaleClaim` takes the observed `ClaimFacts`; `OpenTask` and `ReadyTask` gained their raw facts (harden-task-branch-contract, FR19).                                                                                                                                                         |
| 0.5.0   | `EscalationReport.CannotExecute` gained a `denials` component (fix-denial-attribution-durability).                                                                                                                                                                                                                                 |
| 0.6.0   | `BranchShape.StaleEpoch`, `RecoveryDisposition.DISCARD` and the epoch components of `BranchTipFacts` were removed; `ClaimEpoch` is no longer `Comparable` (fix-claim-epoch-fence).                                                                                                                                                 |
| 0.8.0   | Tracker- and check-controlled free text is carried as `UntrustedText` rather than `String` (`TaskSnapshot`, `AbortRecord`, `Verdict.CannotVerify` and the records carrying the same text) (type-untrusted-text).                                                                                                                   |
| 0.9.0   | `PipelineValidator.validate` takes the configured check providers beside the model (remove-interactive-console).                                                                                                                                                                                                                   |
| 0.10.0  | `AttemptRecord` gained `stop`, `RoundOutcome.NeedsDecision` lost its question and options, `BranchTipFacts` gained the recorded position, and `Position` gained `AwaitingApproval` (make-checkpoint-gate-durable).                                                                                                                 |
| 0.11.0  | `TrackerAdapterFactory` and `CheckClientFactory` each have one `create`, taking a host-built `TrackerAdapterContext` / `CheckClientContext`; the overload chains are gone. The `:domain` `Clock` port gave way to `java.time.InstantSource` and real time travels as `TimeEquipment`; `OperatorEvent` loses `WORKTREE_JANITOR_TICK_FAILED`, `SNAPSHOT_TICK_FAILED` and `SANDBOX_LIFECYCLE_TICK_FAILED` (GF073, GF077, GF105), retired by the supervised loop (supervise-daemon-loops-and-embed-dashboard). |
| 0.12.0  | `BranchTipFacts` reads the registered commit: `cleanupCommitInHistory` gave way to `registeredCleanup` and the new `TipRelation` (tighten-spec-contract, design D13).                                                                                                                                                              |
| 0.13.0  | `OperatorEvent` loses `FACTORY_CLONE_REF_FORMAT_REFUSED` and `BOX_GIT_VERSION_REFUSED` (GF162, GF163): the checks no longer log their refusals, and the deciding layer's new codes are additive (add-sandbox-base-image, design D19).                                                                                              |
| 0.14.0  | `ExecutionResult` became one closed shape (completed, failed with a failure class, pending with a key): `DecisionNeeded`, the `RoundOutcome` variants `CannotExecute`, `NeedsDecision` and `Verified`, `ExecutorFailure` and `JudgeUsage` are gone; usage is one `ExecutorUsage` per invocation keyed by the contract role; `TaskState` pins `ExecutorVersions` and `EscalationReport.PipelineMismatch` names the executor and both versions (define-executor-contract, D4, D11, D13, D14).
| 0.15.0  | `TrackerConfig` carries the tracker's admitted HTTP endpoint (`Optional<AdmittedEndpoint> endpoint`), so its canonical constructor gained a component; `TrackerAdapterFactory.endpoint()` and `ConnectionProfiles.endpoint` name and mint the endpoint with the medium its URL came from (migrate-verify-to-executor-contract, design D16). The pending key of `ExecutionResult.Pending` and `PendingTurn` is the `PendingKey` of the new JDK-only `pendingkey` leaf rather than a `String`, so both canonical constructors changed, and the leaf entered the published jar graph (same change, design D20). `TaskState` carries the open round's pending polls of verdict checks (`List<PendingPollRecord> pendingPolls`, entries of the new `domain.engine.PendingPollRecord(CheckRef check, int attempt, @Nullable RoundToken token, PendingKey key, Instant since)`, the token naming the round and null only in the in-place run), so its canonical constructor gained a component; the five-component constructor stays and builds an empty list, and `AttemptRecord` is unchanged (same change, design D21, task 4.1r). The check SPI left the contract: `CheckClientFactory`, `CheckClientContext`, `CheckParamsValidator`, `CheckSubsectionValidator`, `CheckRunContext`, `ExternalCheckClient` and `ExternalCheckPinContributor` are removed — a verdict check is an executor program authored against the executor contract — and `AttemptCommitWorkspace` moved to `:domain` (`domain.engine.port`), where the SCM built-ins read it (same change, task 6.1, D16, D18, D20). `VerdictAnswer.Sarif` lost its one-argument constructor: the canonical `Sarif(List<Result> results, @Nullable String runUrl)` is the only one, so every producer states the run URL a pass records (same change, design D23, task 4.0d). |
| 0.16.0  | The judge left the engine's port set: `JudgeVoter` and `JudgeVoter.Vote` are removed and `EnginePorts` lost the voter component and its accessor; `VerifyCheck.Judge` lost `model`, `settings` and `votes`, since a judge check declares the stage's `executor:` block and is one verdict request (extract-agent-round-runner, D2, D12, D13). The poll is its own operation: `StageExecutor.Request` lost its pending turn (`pending()`), `EngineEvent.CheckPolled` and `CheckTimedOut` are removed, and `PendingPollRecord` names a `PendingSubject` (a check or the round itself) rather than a `CheckRef` (same change, D11, D14). A record names its executor by the registry entry: `CheckOutcome` takes a `RoundExecutor` rather than a `String`, `DescribedExecutors` lost its public two-argument constructor, and `Participants.typeWord` and `JUDGE_EXECUTOR` are removed (same change, D12, task 7.1a). `MechanismFieldErrors` lost its `command`-stage helpers, and `OperatorEvent` loses `JUDGE_VERDICT_UNEXTRACTABLE`, `JUDGE_CANNOT_VERIFY_BY_THROWABLE`, `JUDGE_CRITERIA_UNREADABLE`, `DECISION_FILE_EMPTY` and `DECISION_FILE_NOT_JSON` with the readers that logged them (same change, D3, D15). |
| 0.17.0  | A check carries its `severity`: `VerifyCheck.Executor` and `VerifyCheck.Judge` gained a `Severity` component and the recorded `CheckResult` carries it, so their old canonical constructors are gone (harden-verification-integrity, FR6, D5). A box serves one attempt and the checks get their own: `Sandbox.requiresFresh` and the `VerifyCheck.VerifyIn` enum with `VerifyCheck.Executor.verifyIn` are removed (same change, FR10, D11). `TipRelation.AboveRegister` names the register and the tip it read, replacing its no-argument constructor (same change, D28). `AttemptAccounting.Escalate` records whether the round failed, the fact the failed-round free-space probe asks on (same change, FR15, D17). `OperatorEvent` loses `SALVAGE_PROBE_UNREACHABLE` and `DISCARD_SKIPPED_ENVIRONMENT_LOST` (GF017, GF019) with the sandboxed salvage probe and in-box discard that logged them (same change, D21, task 4.3). |
| 0.18.0  | A decision record carries its scope and what it overrules: `Decision` gained `scope` (`DecisionScope`) and `supersedes`, so its four- and five-argument constructors are gone, and `DecisionBuilder.answering` takes the decisions recorded so far and returns an `Answer` rather than a `Decision` (add-decision-arbiter, D7, D8). `TaskState` counts the stage's answered arbiter consults (`consultsUsed`), so its six-component constructor is gone (same change, FR6, NFR-C1, D12). Every `TaskOutcome` variant and `StageResult.Passed` carry the run's final `TaskContext` beside the state, replacing their old canonical constructors (same change, D15). |
| 0.19.0  | A tracker keeps the record of a provider hold as condition tasks: `Tracker` extends the new `ConditionTracker`, so an adapter implements five more operations — `listConditions`, `recordCondition`, `closeCondition`, `callHumanOnCondition`, `markHeld` — over the new `ConditionRef`, `ConditionKey`, `ConditionIdentity`, `ConditionRecord`, `ConditionReading`, `ConditionTask` and `ConditionText` (add-subscription-limit-gate, FR15, FR16, D5, D10). `ReadyTask` carries the held fact, `heldBy`, so its six-component canonical constructor is gone (same change, FR9, D7); the held fact and `markHeld` name a `ConditionIdentity` — the key and the model scope of one limit (D20). |
| 0.20.0  | A check's and a consult's egress denials ride their records: `CheckResult`, `PendingPollRecord`, `RecordedConsult` and the three `ConsultOutcome` variants gained a `denials` component, so their old canonical constructors are gone (fix-egress-denial-channel, D14, D20). `DenialIdentity` names a denial by its guard start and record sequence, so `eventAt()` gave way to `event()` (same change, D4). `OperatorEvent` loses `GUARD_DENIAL_LOG_TRUNCATED`, `GUARD_DENIAL_TAIL_WINDOW_FULL` and `ESCALATION_DENIAL_POSITION_UNREADABLE` (GF118, GF122, GF131) with the log cap, the tail window and the durable read position that raised them (same change, D5, D7, D10). |
| 0.21.0  | `EngineEvent.RunStarted` carries the task's totals at the run's start: it gained a `UsageSnapshot totals` component, so its three-argument constructor is gone (fix-untruthful-operator-reports, D2, task 3.2). |
| 0.22.0  | A task's run is one aggregate, `TaskRun`, and its state changes only through the aggregate: `TaskState` lost `advanceTo`, `approveGate`, `atStageStart`, `recordPassAndAdvance`, `resetAttempts` and its two constructors without a stage visit. The six `BranchShape` variants `Created`, `InProgress`, `Answered`, `AwaitingApproval`, `Parked` and `CompletedUncleaned` gave way to `BranchShape.Run`, which carries the `RunState`. `BranchTipFacts` carries the task run in place of `recordedOutcome`, `recordedPosition`, `roundsRecorded` and `decisionsRecorded`, so its eight-argument constructor is gone, and `RecordedTerminal` is removed. `VisitOpening` lost `UNRECORDED`, which no visit carried. `DecisionRound.record` no longer takes the `TaskState`, and it returns the `TaskRun` the decision was applied to (model-task-run-aggregate, D12, D17, D19, D23, D24). |
| 0.23.0  | A task may leave a stage by a signal, so the model, the task's state and the round carry transition rules, signals and what a signal found. Pipeline model: `ArtifactGraphRule.validate` takes the whole `PipelineDefinition` rather than the list of its stages. `PipelineDefinition.stages()` stays the main line, and the side stages are read from `sideStages()`, so a plugin that means every stage reads both. Task state: the public constructor of `TaskState` takes `transitions`, `pendingSignal` and `refusedTransition` after the consult count, so the eight-argument one is no longer public. `TaskState.recordPassAndAdvance` takes the round's findings after the round, and the form without them is no longer public. Both constructors of `AttemptRecord` take the round's `signal` as their last argument, so the ten- and eleven-argument ones are gone. Stage visit: `VisitOpening` gained `SIGNALLED`. A `StageVisit` also says why the task stands at the stage (`reason`), which decision sent it there (`decision`) and what the round found (`findings`); its two-argument constructor stays and refuses `SIGNALLED`, which needs a reason. Decisions and consults: the options of a question are one `ConsultOptions` rather than a `List<UntrustedText>` in `EscalationReport.DecisionNeeded` and `Stop.DecisionNeeded`, so all their constructors and `options()` changed. `ConsultOutcome.Decided` and `RecordedConsult.Decided` name what was chosen by a `ConsultOption` rather than an `UntrustedText`. `DecisionBuilder.answering` takes the `PipelineDefinition` first, and `DecisionBuilder.Answer` lost `mistypedLine()` for `unhonoured()`, an `Optional<UnhonouredLine>`, in its constructor too. `DecisionRound.record` takes the `PipelineDefinition` after the decision. Run commands: `RunCommand.ArbiterDecided` and `RunCommand.ReturnWithReply` also carry the `PipelineDefinition`, and `ReturnWithReply` holds the `DecisionBuilder.Answer`, so `decision()` gave way to `answer()`. Escalations: `RunChange.StillAsked` holds any `EscalationReport` that asks a human, so `question()` gave way to `asking()`. Executor request: both constructors of `StageExecutor.Request` take the `EntryExplanation` after the feedback, and `ExecutorOutcomeClassifier.verifiable` takes the `StageDefinition` after the result. Findings: `VerdictAnswer.Result` gained `fingerprint`, an `Optional<FindingFingerprint>`, so its two-argument constructor is gone. A `switch` that lists every case and has no `default` must handle the new ones: `VisitOpening.SIGNALLED`, `EscalationReport.TransitionStopped`, `MismatchCause.RuleGone`, `RunChange.Mismatched`, `ExecutionResult.SignalReply`, `EngineEvent.TransitionTaken` and `EngineEvent.TransitionRefused`. One behaviour changed with no signature: `Tracker.collectDecisions` returns the human replies posted after the first `park` that follows the last `acknowledgeDecision`, or after the task's first `park` when there is no acknowledgement, so an adapter that returned every comment after the acknowledgement must change (the port's javadoc holds the rule). The rest is additive: `PipelineDefinition`, `StageDefinition`, `ArtifactInput.Internal` and `Decision` gained components and keep their old constructors, so only a record pattern over one of them must change, and the other new types and members need no change in a plugin (add-signal-transitions, D20). |

0.7.0 was a non-breaking bump: no signature changed, but the `untrustedtext` and `operatorevent`
leaves entered the published jar graph (split-logtext-leaves).

`japicmp` guards the surface as a **failing gate**, wired into `check`: a
binary-incompatible change to this module — or to a `:domain` type it re-exposes
— breaks the build rather than landing in a report (FR14).

The baseline is **committed**, in `compat-baseline/`, because nothing is
published yet and a check that skips whenever its baseline is missing is not a
gate. Five jars live there: this module's, the `:domain` one it re-exposes
through its `api` dependency, and the three JDK-only leaves on that graph —
`untrustedtext`, `operatorevent` and `pendingkey`. Third-party libraries are not
compared — they are not our contract, and their releases must not be able to fail
our gate.

An **intended** surface change is accepted deliberately, the way an `apiDump`
workflow works:

```bash
./gradlew :gnomish-plugin-api:updateApiCompatibilityBaseline
```

The regenerated jars are committed alongside the version bump that justifies
them, so a reviewer sees both in one diff. Compatible additions need no
re-baselining — only the breaking subset fails. Once the api is published to a
repository, `-PapiBaselineVersion=<semver>` compares against that release
instead of the committed jars.

## Writing an adapter

Implement `TrackerAdapterFactory` (and `TrackerSubsectionValidator` if your
adapter owns config keys) and return your `Tracker` from its one
`create(TrackerAdapterContext)`. The context carries everything the host hands
you: the `SecretsProvider` for credentials, your validated config, the instance
id, the claim-epoch record, and the host's `TimeEquipment` — stamp and wait on
that, never on a clock of your own. When the host gains a
collaborator to hand you, it becomes a new accessor on the context, never a
second `create`. `gnomish-plugin-api/sample/src/main/java/...` is a complete,
compiling skeleton of exactly that.
