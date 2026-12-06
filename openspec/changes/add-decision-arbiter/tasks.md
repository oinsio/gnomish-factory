# Tasks: add-decision-arbiter

Sequencing: after `extract-agent-round-runner` and `harden-verification-integrity`
(both archived) — the `decision` role, the one runner, the answer file and the
fresh check box are theirs. TDD throughout (`.claude/rules/testing.md`).

## 1. Vocabulary and law

- [x] 1.1 Glossary entries: **arbiter** (the tier that decides forks before
      work continues; contrast with judge, which grades results — a render
      label of role `decision`, never itself a record value), **decision
      scope**, **advisory decision**; the **Decision** entry states that the
      arbiter tier authors decisions whose author value is the consult
      executor's registry name (`claude@built-in`), never the word "arbiter"; ban "referee"/"resolver" as synonyms (D4, D7, FR9)
- [x] 1.2 `decisions:` section in the stage manifest: DTO, mapper,
      validation (rulesFile confined to `.gnomish/`, positive cap),
      pipeline-validator rule; fixtures. The arbiter is declared by the
      stage's `executor:` block through the one block mapper and its rules
      (`StageMechanismRule`, `ExecutorReferenceRule`,
      `AgentSettingsValidator`, the role rule for `decision`) — no `model`
      or `settings` key of the section's own, and `ExecutorBlockOwnerSpec`
      of `extract-agent-round-runner` stays green; a block whose executor
      lacks the `decision` role is a located load error (FR1)
- [x] 1.3 Decision-rules file joins the pipeline law freeze set + reader;
      spec: gnome edits invisible, resume re-freezes; the consult's prompt
      builder joins `LawContentBoundarySpec`'s list of frozen-law readers
      (FR2, D5)

## 2. Consult eligibility

- [x] 2.1 Only a `DecisionNeeded` stop built from a valid `decision-request`
      reaches the consult; an invalid answer stays FR20's `failed/quality`
      result with one finding — no consult, no park; specs for the
      `agent-executor` scenarios "Well-formed request qualifies for consult" and
      "Malformed request is a quality failure, never a consult or a park" (FR3, D6)

## 3. The consult as a `decision` request

- [x] 3.1 Engine-side decision-round port in `EnginePorts` (Local Default:
      no arbiter, every existing construction site unchanged) and its result
      mapping: `completed` + `select` with `chosen` among the option texts →
      decided (chosen text, rationale); every other non-infrastructure result
      → cannot-decide with its reason (FR4, D2, D4)
- [x] 3.2 Application-side round wrapper over the registry-resolved executor's
      check half, in the `CheckRound` shape: `RoleInputs.decision(question,
      options)`, `Policy.ReadOnly`, prompt = frozen rules as instruction +
      request and file content delimited as untrusted data, through the one
      `AgentRoundRunner` path (FR7, NFR-S2, D2)
- [x] 3.3 Environment: in container mode one box per consult from the
      `FreshBoxSource` at the round's snapshot commit, `judge` role stamp,
      disposed when the consult ends; on the host the host environment a
      judge reads — no new environment source (D3; `manual-sync-pairs.md`,
      preference 1)

## 4. Engine integration

- [x] 4.1 Consult at the single NeedsDecision transition: decided →
      durable decision commit → continue loop; cannot-decide / cap / none →
      today's escalation with consult history attached. The consult's usage
      joins the round's participant list under role `decision` through the
      one fold; no renderer change (`UsageMarkdownRenderer` already labels it)
      (FR4, FR5, FR6, NFR-O1, D1, D10)
- [x] 4.2 `maxDecisions` engine wall with per-stage consult accounting in
      the persisted state (additive field); exhaustion parks with history
      (FR6, NFR-C1)
Task 4.3 (consult infrastructure failures, NFR-R2) is tasks 4.3a–4.3e, as
D13 and D14 decide. Both decisions were added on 2026-12-06 on this task's
escalation and reviewed against the code the same day by a scoped,
read-only review (`design-decisions.md`, "A decision added during
implementation is reviewed before its task runs"); its findings are folded
into D13, D14, the deltas and the tasks below.

- [ ] 4.3a Contract: `InfrastructureReason` in `:executor-contract`
      (`environment`, `no-result`, `deadline`, `refused`; wire tokens; an
      unknown token reads as absent), the optional `infrastructureReason`
      component of `ExecutorResult` and the same field in
      `executor-result.schema.json`. `ResultReading` ignores the field on a
      result that is not `failed/infrastructure` and reads `environment`
      from an executor's file as no reason. `Usage.plus` beside `Usage`:
      per-model tokens and wall time added, tools appended, `absent` the
      identity, otherwise the weaker provenance kept.
      `WireVocabularyRoundTripSpec` iterates `values()` and pins the unknown
      token; specs for the `wire-contract` scenarios "Every reason survives
      the wire", "Unknown reason token reads as no reason", "An executor's
      own environment claim reads as no reason". The reason is no field of
      `:domain` (FR11, D13)
- [ ] 4.3b Every producer names its reason, by D13's table.
      `ProgramFailures.infrastructure` and `.discarded` gain a required
      `InfrastructureReason` parameter; every other construction of a
      `failed/infrastructure` `ExecutorResult` passes one. Sites, by module:
      `adapters/agent` — `GuardedExecutor` (before; after: `environment`,
      or `no-result` when the discarded answer carries a `pendingKey`),
      `AgentCheckBinding.refused` (wrong workspace and law seal `refused`;
      box not created `environment`; failed self-check `refused`),
      `ProgramCheckBinding` (the same split), `RoundJudgement.failure` with
      its callers in `AgentRound` (expired bound and post-exit bound
      `deadline`, the rest `no-result`),
      `ProgramResultRead.FailureContext.failure` with its callers in
      `ProgramSpawn` (expired bound `deadline`, refused start and
      interrupted `no-result`), `AnswerOutcome.refused`,
      `ProgramExecutor.refused`, `AgentRoundRunner.poll`,
      `IsolationArgv.refusal`, `RecordedKeyAdoption`, `WorkingCopyRefusal`
      (`before` and `unverified` `no-result`, `changed` `refused`),
      `JudgeCriteriaPreflight`, `CommandRoundReport` (five arms);
      `adapters` (`adapter.check`) — `ShellExecutor` with `ShellOutcome`
      (`Unanswerable` carries which of "no box" and "process did not start"
      it is: the first follows the binding split above, the second is
      `no-result`), `FilesExistExecutor`, `DiffScopeExecutor`,
      `PinCheck.unverifiable`, `HttpResults`; `adapters/scm` —
      `ScmStatusResults`, `GithubActionsResults`; `:bootstrap` —
      `VerdictInput`. `SandboxCheckEnvironmentSource.materialized` wraps a
      failed self-check, a runtime refusal and a failed law seal in one
      exception: make the three tellable apart (a typed cause), since only
      the runtime refusal is `environment`; `RuntimeDiskRefusedException`
      keeps propagating. A site in doubt takes a reason other than
      `environment`; a site the table missed is added to D13's table. The
      mapped reason text opens with the token in `ProgramResultMapping` and
      `ConsultResultMapping`. Old-way sweep: `grep -rn
      "FailureClass.INFRASTRUCTURE" --include='*.java'` over every
      `src/main`, each hit shown to pass a reason or listed as the stated
      exception of `InfrastructureReasonOwnerSpec` (`:bootstrap`, allowlist
      asserted reached; `InfrastructureReason.ENVIRONMENT` spelled only in
      the files D13 names). Specs for the remaining `wire-contract`
      scenarios, each beside its producer's spec (FR11, D13)
- [ ] 4.3c The retry owner. `InfrastructureRetry` in `:bootstrap`'s `app`,
      built with the `TimeEquipment`, over its role interface
      `IssuedRequest` (one call binds a box, issues `start`, releases in
      `finally`; it names its executor and role): again only for
      `failed/infrastructure` with `environment`, at most two retries,
      waits 2 s then 10 s; usage (`Usage.plus`) and denials of every try on
      the returned result; after a retry the returned failure's reason
      reads "<token>, after <n> tries: <last reason>", composed as factory
      text; a result issued once is returned unchanged. A throw from a try
      propagates and is not retried; an interrupt during a wait restores
      the flag and returns the last result. One operator line per retry at
      INFO through a new `OperatorEvent` (next free GF id; executor, role,
      reason, try, wait as arguments; task and stage from the MDC) — the
      `factory-logging` requirement on a recovered transient holds.
      Consumers, each checked off: the start path of `CheckRound` (the
      six-argument constructor takes, in place of `bound`, `adoption` and
      `release`, the unit that binds them per try, built in
      `CheckDispatch.bind`; a round with a pending turn binds once and is
      issued outside the owner; the three-argument spec constructor stays
      and issues once; `ExecutorRegistryOwnerSpec` keeps `new CheckRound(`
      in `CheckDispatch`) and `ConsultRound.consult`. `ExecutorDispatch`
      (stage rounds) is unchanged. Old-way sweep: `grep -rniE
      "resilience4j|retry"` over `adapters/agent/src/main`,
      `adapters/src/main`, `bootstrap/src/main`, `application/src/main`,
      each hit shown not to issue an executor request. Specs on
      `VirtualTimeEquipment` for every scenario of
      `executor/infrastructure-retry`; `ExecutorReissueOwnerSpec`
      (`:bootstrap`: the files spelling `.start(` on an `Executor` are an
      allowlist asserted reached, `IssuedRequest` invoked in the owner
      only) for "No second retry loop exists"; identity spec
      `InfrastructureRetryFlowSpec` — a check in a real box whose guard is
      killed once passes in the second box. The MODIFIED scenarios keep
      their titles and markers; what each linked spec asserts of the new
      THEN: `StageAttemptLoopSpec`, `JudgeCheckRoundSpec` (`:domain`) —
      cannot-verify, one request, attempts unchanged; `ClaudeJudgeCheckSpec`
      — the reason `no-result`; `SelfCheckedEnvironmentSpec`,
      `ContainerEnvironmentsSpec` (`sandbox/docker`) — the box rejected and
      kept, nothing executed in it, with a new feature beside the check
      binding's spec for the reason `refused` and one request;
      `SandboxRoundOutageSpec`, `ExecutorRoundGuardProbeSpec` — the stage
      round issued once and escalated; `EgressGuardRecoverySpec` — the
      stopped guard restarted at the box's next use;
      `ProgramCheckGuardProbeSpec`, `GuardedExecutorSpec` — the reason of a
      dead guard, `pending` included; the specs of
      `ExecutorOutcomeClassifier` and of the verify chain — no engine
      retry (FR12, NFR-O2, D14)
- [ ] 4.3d A consult that could not be consulted spends no budget:
      `DecisionTransition.route` records a `CannotConsult` outcome with
      `recordUnburnedRound`, its participant entry still attached, and
      parks with the "cannot consult" report; every other outcome keeps
      `recordConsultedRound`. This changes behaviour built in 4.2: the
      javadoc of `TaskState` (`consultsUsed`, `recordConsultedRound`) and
      of `DecisionTransition` no longer says a consult counts whatever it
      answered. Specs for the `decision-arbiter` scenarios "Persistent
      consult failure falls back to human", "A consult failure outside the
      environment is not retried" and "A consult that could not be
      consulted spends no budget" (NFR-R2, D14)
- [ ] 4.3e Durable record: `docs/adr/0022-infrastructure-reason-and-retry.md`
      (the observer names the reason; one retry owner above the binding;
      one layer of retries above the agent CLI's own); the sentence
      "escalates after retries" of `docs/adr/0020-executor-contract.md` and
      the javadoc of `FailureClass`, `ExecutorOutcomeClassifier` and
      `DockerUnavailableException` corrected; glossary: a **Retry** entry
      (the uncounted repeat of a `verdict` or `decision` request whose box
      the factory saw fail) and an **Infrastructure reason** entry, the
      **Attempt** entry's parenthesis pointing at the former.
      `.claude/rules/stage-description.md` (item 7) is corrected by the
      operator after the merge: say so in the stage's `implement.md`
      report and change nothing under `.claude/` (FR11, FR12, D13, D14)
- [ ] 4.4 Crash consistency per D12: the decision, the stage's attempt-counter
      reset and the consult count in one commit, so the decision commit
      classifies as `Answered`; the resume of an `InProgress` tip with a pending
      decision request consults first when the stage has an arbiter and budget
      (the MODIFIED `agent-executor` scenario "Pending decision survives factory
      death"); kill-point specs after steps 1, 3 and 4 of D12's table join the
      harness — re-consult, no consult, note re-posted — and a second recovery
      pass is asserted a no-op (NFR-R1, M2)

## 5. Decision records: owner, scope, injection

- [ ] 5.1 `DecisionBuilder` gains the arbiter's authoring (author = the
      consult executor's registry name through `DescribedExecutors`, scope,
      supersedes) and the consult's entry point; consumers checked off:
      `ResumeDecisionCommit`, `EscalationResume`, the consult; the append
      stays `TaskRepository.appendDecision` (callers `TakeResumeRunner`,
      `TakeContainerResumeRunner`, `EscalationResume`, the consult path);
      `DecisionOwnerSpec` extended (FR10, D7)
- [ ] 5.2 Wire DTOs gain scope + supersedes additively (state and
      bare-objects media identical); extend the existing `Kept in sync with`
      sentence of `GitTaskRepository` ↔ `GitObjectsTaskRepository`; correct
      the decision-file row of `manual-sync-pairs.md` (its host end
      `DecisionFileTransport` has no source) (FR9, D8, D11)
- [ ] 5.3 Scope-filtered, supersede-aware decision rendering in executor
      and judge prompt builders — verbatim, uninterpreted, delimited (FR9)

## 6. Advisory notify

- [ ] 6.1 Every decided consult posts one attributed note through
      `Tracker.postNote` (decision, author, scope, rationale, decision
      commit); text is display data; veto documented as park-and-supersede
      through the existing flow (FR8, D9, UX3)

## 7. Observability and operator surfaces

- [ ] 7.1 Structured consult log line; escalation report renders consult
      history and distinguishes "arbiter could not decide" from "no
      arbiter configured" (NFR-O1, UX2)
- [ ] 7.2 Operator guide section: configuring the arbiter, writing
      decision rules, the veto flow, cost expectations (UX1)

## 8. Verification and closure

- [ ] 8.1 Adversarial spec: planted instruction in a working-copy file
      cannot move the verdict outside the enumerated options (M3, NFR-S1)
- [ ] 8.2 Paid-smoke scenario: rules-covered fork resolves without a park;
      no-arbiter control parks as before (M1)
- [ ] 8.3 Full `./gradlew check` green including mutation gates in touched
      modules; kill-point matrix green twice (M2)
- [ ] 8.4 Traceability grep per `.claude/rules/traceability.md`; recommend
      a Conventional Commits message referencing add-decision-arbiter
