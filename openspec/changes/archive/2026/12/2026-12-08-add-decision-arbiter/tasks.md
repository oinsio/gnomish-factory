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
- [x] 4.2a `DecisionTransition` holds no logger (`DomainLoggerAllowlistSpec`,
      ADR 0004, accepted deviation 1, is red on the fifth one). Its one
      line, a failed `arbiter.record`, is a port failure, and the engine's
      port-failure lines already have an owner on the allowlist: a new
      `RoundFailures.decisionRecordFailed(AttemptKey, RuntimeException)`
      writes the `DECISION_RECORD_FAILED` line, text and arguments
      unchanged, and `DecisionTransition` calls it. No allowlist entry and
      no ADR change. The spec that asserts the line reads it under
      `RoundFailures`' logger; `DomainLoggerAllowlistSpec` green (FR5,
      NFR-R1)
Task 4.3 (consult infrastructure failures, NFR-R2) is tasks 4.3a–4.3e, as
D13 and D14 decide. Both decisions were added on 2026-12-06 on this task's
escalation and reviewed against the code the same day by a scoped,
read-only review (`design-decisions.md`, "A decision added during
implementation is reviewed before its task runs"); its findings are folded
into D13, D14, the deltas and the tasks below.

- [x] 4.3a Contract: `InfrastructureReason` in `:executor-contract`
      (`environment`, `no-result`, `deadline`, `refused`; wire tokens; an
      unknown token reads as absent), the optional `infrastructureReason`
      component of `ExecutorResult` and the same field in
      `executor-result.schema.json`. `ResultReading` ignores the field on a
      result that is not `failed/infrastructure` and reads `environment`
      from an executor's file as no reason. (`Usage.plus`, first built
      here, is deleted in 4.3c: D14 as amended 2026-12-07.)
      `WireVocabularyRoundTripSpec` iterates `values()` and pins the unknown
      token, and carries the marker of the `wire-contract` scenario "Reason
      tokens round-trip"; specs for the scenarios "A reason an executor may
      name survives its result file" (`no-result`, `deadline`, `refused`
      through a result file), "Unknown reason token reads as no reason",
      "An executor's own environment claim reads as no reason" (D13 as
      amended 2026-12-06: the token round-trip covers all four constants,
      the file read keeps three). The reason is no field of `:domain`
      (FR11, D13)
- [x] 4.3b Every producer names its reason, by D13's table.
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
      the files D13 names and in `InfrastructureRetry`). Specs for the remaining `wire-contract`
      scenarios, each beside its producer's spec (FR11, D13)
- [x] 4.3b1 One refusal, one reason across the built-in checks: the
      wrong-role and poll arms of `FilesExistExecutor` and of
      `DiffScopeExecutor` name `refused`, as `ShellExecutor`'s do; their
      unanswerable arm keeps `no-result` (D13's table, as corrected
      2026-12-07). Their specs assert the reason per arm (FR11, D13)
- [x] 4.3c0 The sum of a retried request's usage, in its owner (D14 as
      amended 2026-12-07; `UsageFoldOwnerBoundarySpec` is red on
      `UsageSum`). Delete `Usage.plus`, `UsageSum` and `UsagePlusSpec` from
      `:executor-contract`. Add `UsageFold.sameRequest(ExecutorUsage,
      ExecutorUsage)` in `:domain`: `ExecutorUsage.none()` the identity,
      wall time added where both report one and kept where one does, tools
      appended, models merged by id through `sameModel` (a cost absent in
      either try is absent in the sum), `REPORTED` only when both are and
      no model on an `ABSENT` sum. `ProgramResultMapping.toEngine` and
      `ConsultResultMapping.toConsult` gain a `List<Usage> earlierUsage`
      parameter, mapped and reduced in `ProgramUsage.toEngine`; every
      caller that issues once passes `List.of()`. Old-way sweep: `grep -rn
      "\.plus(\|UsageSum" executor-contract/src` finds nothing on a usage.
      Specs: `sameRequest` beside `UsageFold`'s (each rule above, the cost
      rule with one priced and one unpriced try), the two mappings with a
      non-empty list; `UsageFoldOwnerBoundarySpec` green with no new row
      (FR12, D14)
- [x] 4.3c1 Never ran is a reported zero, not an identity (D14 as
      corrected 2026-12-07). `ProgramFailures.notIssued(subject, executor,
      why, cause)` builds a `failed/infrastructure` result with
      `Usage.knownZero()`; consumers, each checked off:
      `GuardedExecutor.refusedBefore`, the materialize arms of
      `AgentCheckBinding.inBox` and `ProgramCheckBinding.inBox`; the
      `CheckEnvironmentUnavailableException` arm of
      `ShellCommandCheckRunner` spells the reported zero itself.
      `ProgramFailures.discarded` keeps the discarded answer's usage, as
      today. `UsageFold.sameRequest` loses both `none()` branches: the
      general rule alone. Sweep: every production site that builds
      `environment` (the allowlist of `InfrastructureReasonOwnerSpec`) is
      shown to be `notIssued`, the shell arm or `discarded`. Specs:
      `sameRequest` — reported zero with reported is the reported one,
      absent with reported is absent with no model; each producer's spec
      asserts the reported zero (FR12, D14)
- [x] 4.3c The retry owner. `InfrastructureRetry` in `:bootstrap`'s `app`,
      built with the `TimeEquipment`, over its role interface
      `IssuedRequest` (one call binds a box, issues `start`, releases in
      `finally`; it names its executor and role): again only for
      `failed/infrastructure` with `environment`, at most two retries,
      waits 2 s then 10 s; it returns `RetriedResult(ExecutorResult result,
      List<Usage> earlierUsage)` — the last result with the earlier tries'
      denials before its own, and the earlier tries' usage unsummed, which
      `CheckRound` and `ConsultRound` hand to the mapping of 4.3c0 (the
      scenarios "Usage of a discarded try is kept" and "A try without a
      cost leaves the summed cost absent", and through 4.3c1 "A try that
      never reached its executor costs nothing" and "A try that ran
      unreported leaves the usage unreported"); after a retry the returned failure's reason
      reads "after <n> tries: <last reason>", composed as factory
      text (the token comes from the mapping's prefix, never twice); a result issued once is returned unchanged. A throw from a try
      propagates and is not retried; an interrupt during a wait restores
      the flag and returns the last result. One operator line per retry at
      INFO with no catalog code and no new `OperatorEvent` (executor, role,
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
- [x] 4.3d A consult that could not be consulted spends no budget:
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
- [x] 4.3e Durable record: `docs/adr/0022-infrastructure-reason-and-retry.md`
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
- [x] 4.4a The consult's outcome rides the round record (D12 as amended
      2026-12-07). `Stop.DecisionNeeded` gains an optional recorded
      consult — author, instant, and the kind with its texts (decided:
      chosen, rationale; could not decide: reason; could not be consulted:
      reason); no usage there, the participant entry stays its one carrier.
      Additive in the state file: absent reads as absent, the writer and the
      reader of the round entry both extended, the round-trip spec of the
      state file covering every kind and the absent form. `DecisionTransition
      .route` puts the outcome on the asking round before `journal.commit`,
      and builds the decision (`DecisionBuilder.consulted`) and the
      escalation report (`StopEscalation`) from that record, not from the
      in-memory outcome. Consumers of `Stop.DecisionNeeded`, each checked
      off (grep `Stop.DecisionNeeded` over every `src/main`): the
      constructors keep building it without a consult; `StopEscalation.of`
      carries the recorded outcome into the report's consult history
      (FR5, NFR-R1, D12)
- [x] 4.4 Crash consistency per D12 as amended: `DecisionTransition.resumed`
      is the precheck's owner of a recorded `DecisionNeeded` stop —
      `Engine.atStage` calls it where it called `StopEscalation.recorded` for
      that stop. A recorded decided outcome is rolled forward: the decision
      built from the record, `DecisionRound.record` with the reset state
      (the consult count unchanged), the stage continues, no consult; any
      other recorded outcome, and a stop with none, re-raises the report the
      live path raised (the cap's from the recorded count and the law). The
      decision commit classifies as `Answered`. The resume from a snapshot
      with a pending request stays the live transition's (the MODIFIED
      `agent-executor` scenario "Pending decision survives factory death").
      Kill-point specs join the harness after steps 1, 3 and 4 of D12's
      table — re-consult; decision recorded with no consult and the count
      as recorded; no consult — each with a second recovery pass asserted a
      no-op. The step-1 row is a container row (the host writes no snapshot
      of an asking round, D12): no agent round, one consult, the decision
      recorded, with a second case of no arbiter or a spent cap that
      escalates; it carries the marker of "Pending decision survives factory
      death". The host's row for the window before step 3 starts from the
      created task. Also one for a lost park after an undecided consult (the three
      `decision-arbiter` scenarios under "Verdicts are durable before they
      act" and "Kill after commit"). The `TaskState.recordConsultedRound`
      javadoc holds as written. The kill-point spec of the note (step 5) is
      task 6.1's. Glossary: an entry for **recorded consult** (the outcome of
      a consult as the asking round's record carries it — author, instant,
      kind with its texts, no usage — and what recovery and the report read)
      beside the consult's own entry, naming `RecordedConsult`
      (NFR-R1, NFR-C1, M2)

## 5. Decision records: owner, scope, injection

- [x] 5.0 The scope's producer (D8 as amended 2026-12-07). The stage
      manifest's `decisions:` section gains the optional key `scope`
      (`task` default, `stage`), parsed and validated by the section's one
      owner (any other value a located error), carried on the stage
      definition's arbiter configuration. `DecisionScope` in `:domain`
      (`TASK`, `STAGE`). `DecisionTransition` puts the scope on the recorded
      consult beside the author when the consult is issued; the state file's
      recorded consult gains it additively (absent reads as `task`), its
      round-trip spec extended. Glossary: the **Decision scope** entry loses
      `item` and names the producer. The three `pipeline-config` scenarios
      of "The arbiter's section names the scope of its decisions"
      (FR1, FR9, D8)
- [x] 5.1 `DecisionBuilder` gains the arbiter's authoring (author = the
      consult executor's registry name through `DescribedExecutors`, scope
      from the recorded consult) and the consult's entry point; `Decision`
      gains `DecisionScope scope` and an optional `supersedes` number,
      `answering` stamping `TASK` (the supersede's producer is 5.4); consumers checked off:
      `ResumeDecisionCommit`, `EscalationResume`, the consult; the append
      stays `TaskRepository.appendDecision` (callers `TakeResumeRunner`,
      `TakeContainerResumeRunner`, `EscalationResume`, the consult path);
      `DecisionOwnerSpec` extended (FR10, D7)
- [x] 5.2 Wire DTOs gain scope + supersedes additively (state and
      bare-objects media identical); extend the existing `Kept in sync with`
      sentence of `GitTaskRepository` ↔ `GitObjectsTaskRepository`. The
      stale decision-file row of `manual-sync-pairs.md` is not edited here:
      nothing under `.claude/` is changed by the factory; the correction is
      written out in D11 for the operator, and the task's report repeats it
      (FR9, D8, D11)
- [x] 5.3 Scope-filtered, supersede-aware decision rendering in executor
      and judge prompt builders — verbatim, uninterpreted, delimited (FR9)

- [x] 5.4 The supersede's producer (D8 as amended 2026-12-07).
      `DecisionBuilder.answering` takes the decisions recorded so far and
      reads the reply's first line: exactly `Supersedes: #<n>` with `n`
      naming an earlier record sets `supersedes`; the body stays the whole
      reply. A line naming no earlier record sets none and is reported by
      the caller's layer as one WARN through a new `OperatorEvent` (next
      free GF id; task and number as arguments). Consumers, each checked
      off: `ResumeDecisionCommit.decisionFor`, `EscalationResume
      .appendDecision`. Sweep: no other reader of a reply's text decides
      anything (`grep -rn "HumanReply" --include='*.java'` over every
      `src/main`). Glossary: the **Decision** and **Advisory decision**
      entries name the number and the line. The operator guide's section on
      answering a parked task gains the line. The three `decision-arbiter`
      scenarios of "A human reply names the decision it supersedes" and the
      `stage-engine` scenario "Superseded decision excluded" end to end
      (FR8, FR9, D8)
- [x] 5.3a A stage scope without a stage (D8 as amended 2026-12-07, task
      5.3). `Decision` refuses scope `STAGE` with no stage at construction;
      `TaskDecisionMapper` reads that pair as `TASK` beside its
      unknown-token arm; `DecisionsInScope` loses its branch for it (the
      record is rendered everywhere, not nowhere). The
      `git-task-persistence` scenario "A stage scope without a stage reads
      as task", on both media's readers (FR9, D8)
- [x] 5.4a The mistyped line and the printed number (D8 as amended
      2026-12-07, task 5.4). `DecisionBuilder.answering` reads the first
      line with trailing whitespace dropped; a first line beginning with
      `supersedes` (any letter case) that is not the line naming an earlier
      record is reported by the one warning, whose arguments become the
      task and the line as untrusted text (bounded as other tracker text
      is) — `#0`, `#01`, `Supersedes:#1`, trailing text and `#7` of three
      all warn; a first line not beginning with the word does not. The
      superseded set becomes one function both `DecisionsInScope` and the
      status render call. `StatusLineFormatter.decisionLine` opens with
      `#<n>` and marks a superseded record `superseded by #<m>`; the JSON
      render is unchanged. The two new `decision-arbiter` scenarios ("A
      mistyped line is reported", "Trailing whitespace does not hide the
      line"), the reworded "A line naming no earlier record is reported",
      and the two `status-report` scenarios. The operator guide's sentence
      on `gnomish status` follows (FR8, FR9, D8)
- [x] 5.4b Whitespace, the earliest superseder, and the decision text's
      exit (D8 as amended 2026-12-07, task 5.4a). The supersede line is
      the reply's first non-blank line, whitespace around it dropped
      (new scenario "Leading whitespace does not hide the line").
      `supersededBy` keeps the earliest later record, as built; the
      `status-report` scenario "The earliest superseding record is named"
      pins it. `DecisionLines` takes the render's `ReportPlane` and the
      decision's body leaves through it, on both
      lines (`listed`, `last`); sweep: `grep -rn "\.body()"
      --include='*.java'` over `application/src/main` and the tracker
      adapters — every hit that reaches a terminal, a log or the tracker
      goes through a plane or a carrier's exit, or is listed in the task
      report with its reason (the briefing renders it delimited, by D8).
      The `status-report` scenario "A decision's text is neutralized in the
      tracker report" (FR9, D8)
- [x] 5.4c A decision's body is a block of the report (D8 as amended
      2026-12-07, task 5.4b). `DecisionLines` writes the factory's own head
      line (number, stage, author, the superseded mark) and hands the body
      to the plane's `block`, as `AdvisoryNoteText` does: unchanged on the
      console, the labeled fence on the tracker plane, so no line of a
      body can read as a line of the report. Both lines (`listed`, `last`).
      The `status-report` scenario "A decision's text cannot forge a report
      line" on the real `TrackerReport` path (FR9, D8)
- [x] 5.5 One producer of a stage round's instructions (D8 as amended
      2026-12-07, task 5.3). `ProgramRequests.of` takes the instructions
      from `ExecutorPromptBuilder.build`, with no answer instruction (an
      overload or an empty one, the builder's choice — no blank section
      left in the text); `priorFeedback` stays. Consumers, each checked
      off: `AgentStageRounds.request`, `ProgramRequests.of`. Sweep:
      `grep -rn "RoleInputs.transform(" --include='*.java'` over every
      `src/main` — the two consumers and the two exemptions of the
      single-owner row (`CommandExecutorFactory`, `CaseJudgement`), nothing
      else. Enforcement: an architecture spec in `:bootstrap` allowlisting
      `RoleInputs.transform(` to those four files, each asserted reached.
      The two `agent-executor` scenarios of "A stage round's instructions
      are the round prompt for every executor". The adapter author guide's
      description of a `transform` request's instructions follows (FR9, D8)

## 6. Advisory notify

- [x] 6.1 Every decided consult posts one attributed note through
      `Tracker.postNote` (decision, its number in the task's decision list,
      author, scope, rationale, decision commit, and the `Supersedes: #<n>`
      line that overrules it); text is display data; veto documented as park-and-supersede
      through the existing flow; the pickup of an `Answered` tip whose last
      decision an arbiter authored re-posts the note before the next round,
      with the kill-point spec of D12's step 5 (the scenario "Kill between
      the decision commit and the note"; FR8, NFR-R1, D9, UX3)
- [x] 6.2 The note's open ends (D9 as amended 2026-12-07, task 6.1). One
      owner in `:domain` for the human author tokens (`tracker`,
      `operator`) and for the predicate "an arbiter wrote this record"
      (author present and neither token). Consumers, each checked off:
      `ResumeDecisionCommit` and `EscalationResume` take the tokens from
      it; `TrackerAdvisoryNote` and `DecisionCapReached` call the
      predicate instead of comparing with `registryName()`; the law loader
      refuses an executor declared under either token (located
      `ConfigError`). Sweep: `grep -rn '"tracker"\|"operator"\|\.author()'
      --include='*.java'` over every `src/main` — each hit is the owner, a
      consumer above, an unrelated vocabulary (named in the report), or a
      renderer that only prints the author. `DecisionBuilder.answering` takes the owner's human-author type
      instead of a `String` (the escape hatch is gone); `DecisionOwnerSpec`
      allows an `.author()` comparison only in the owner.
      Scenarios: `decision-arbiter` "A refused note does not stop the
      work" (the next tracker report lists the decision) and "A human
      decision is never read as an arbiter's"; `pipeline-config` "An
      executor named after a human author is rejected". The operator guide
      names the two reserved names and says a manual `run` posts no note
      (FR8, FR9, D9)
- [x] 6.2a The outcome carries the final context (D15). Every
      `TaskOutcome` variant gains the final `TaskContext`; the engine
      produces it once. Consumers, each checked off: `TakeFinishReport`,
      `TakePauseExit`, the escalation park through `TakeOutcomeDispatch`,
      `RunnerOutcomeLoop`, `TakeEngineExecution` and
      `TakeContainerEngineExecution` (dispatch). The exits' own context
      parameter is removed wherever an outcome is at hand. Sweep: every
      reader of a `TaskContext` after `engine.run` returns
      (`grep -rn "context" ` over the files that take a `TaskOutcome`) —
      each takes it from the outcome, reads the branch (reconcile,
      re-park, `status`: listed as safe), or is reported. Flow spec on the
      real take path: scenario "A decision made in a run is in that run's
      report". If the mechanical edit of the outcome's construction sites
      is too large for one sub-agent, split it in two by module and say so
      (FR8, FR9, D15)
- [x] 6.3 The escalation park lists the decisions (D9 as amended
      2026-12-07, task 6.2). The park comment of `TakeEscalationExit` and
      the re-park comment of `TakeDecisionResume` are composed by one
      function and carry the task's decisions after the question, rendered
      by `DecisionLines` on the tracker plane (the block `TrackerReport`
      prints, not a second renderer); within `TrackerCommentLimit` the
      list is what a cut removes first. The condition parks are exempt and
      named in the report: `AbortHandler`, `TaskTierLaw`,
      `ResumeLawBinding`, `FreshClaimBaseFailures`, `TakeQuarantinePark`,
      and the revocation stop note (`RevocationHandler`,
      `TakeContainerEngineExecution`: a release follows, not a park). The
      re-park carries the return path like the fresh park (scenario "A
      re-park keeps the return path").
      Sweep: every `tracker.park(`/`postNote(` caller is one of the two
      consumers, an exemption above, or the finish/checkpoint report.
      Scenarios: `decision-arbiter` "An escalation park lists the task's
      decisions" and "A refused note does not stop the work" (its marker,
      held back in 6.2, on the park path). Task 6.2 is ticked with this
      one. Runs after 6.2a (the decisions come from the outcome's context)
      and composes through 6.4's fit when that lands; until then the list
      follows the question uncut (FR8, D9)
- [x] 6.4 The tracker comment budget (D16). (1) Backstop: a `Tracker`
      decorator wired at the composition root beside the port's other
      decorators; a text over `TrackerCommentLimit.BUDGET_CHARS` is
      published head and tail around one line naming the removed length,
      with one WARN through a new `OperatorEvent`. Covers every
      text-carrying operation of the port (list them from the port in the
      report). Wiring spec on the real flow and a fixture-path
      architecture spec. (2) Fit: one composition owner in
      `application/status` taking named parts with a drop order and a
      short form; consumers, each checked off: `TrackerReport` (finish,
      checkpoint), the escalation park and re-park comment of 6.3.
      `RoundListing.fitted` becomes the round part's short form; the
      decision list's short form keeps the newest records under one line
      naming the count not listed and `gnomish status`. `BUDGET_CHARS` is
      read only by the two owners and `AbortCauseBudget` (architecture
      spec). The three `status-report` scenarios of the two new
      requirements. Glossary entry for the comment budget if none exists
      (FR8, NFR-R3, D16)

- [x] 6.4a The delivery note is a part of the fit (D16 as amended
      2026-12-07, task 6.4). `GuardedPark.attempt` takes the park's text
      as a function of the delivery note (a role interface in its module,
      one method from the note to the text) in place of `head`; its two
      callers, `TakeEscalationExit` and `TakePauseExit`, hand the fit with
      the note as a fixed part after the return path (an empty note adds
      no part and no blank line). `TrackerCommentFit` loses
      `APPENDED_NOTE_RESERVE` and `FIT_CHARS` and fits to `BUDGET_CHARS`.
      Old-way sweep: no text is joined to a fitted publication after the
      fit (`grep -rn "reportNote" application/src/main` has one reader, the
      call of the function). Scenario: `status-report` "A delivery note
      does not push a fitted comment over the budget" — a park whose
      comment fills the budget and whose push failed is published within
      the budget with the note whole and no GF204. Scoped PIT on the
      changed classes.
      (FR8, NFR-R3, D16)

## 7. Observability and operator surfaces

- [x] 7.1 Structured consult log line; escalation report renders consult
      history and distinguishes "arbiter could not decide" from "no
      arbiter configured" (NFR-O1, UX2)
- [x] 7.1a What each surface says about a consult (D17). (1) The
      no-arbiter sentence of `DecisionNeededRender` is worded for the
      record: "No arbiter was configured for this stage when the question
      was asked; a human decides." (2) `ConsultLog` renders the author
      through the untrusted-text exit for the log plane, as it renders the
      request (D17 as amended; no typed name in `:domain`). (3a) The
      recorded escalation is whole: `EscalationReportDto.DecisionNeeded`
      gains optional consults and the spent cap; `TaskEscalationMapper.
      toDto`/`fromDto` carry them, a consult through the mapping the
      round's stop already uses (no second wire form), texts re-minted as
      branch-document text on the read; an older document reads as no
      consult and no cap. Both persistence media write the record through
      this mapper — show it, or name the second writer. Round-trip spec
      over every consult outcome kind and a spent cap; scenarios
      `git-task-persistence` "A parked decision request keeps its
      consult", "A recorded escalation without a consult reads as before".
      (3) The status text prints
      the case sentence of `DecisionNeededRender` under its escalation
      line, on the status plane, without the analysis and the history;
      `--json` gains no field. (4) Verify first, with `file:line`, what a
      manual `run` prints at finish, checkpoint and escalation; where the
      task's decisions are missing, print the `DecisionLines` block on the
      console plane from the outcome's final context (D15) — no second
      renderer. Report before editing if a main-spec scenario pins the
      run's terminal text line by line. Scenarios: `decision-arbiter` "A
      consult leaves one log line", "A resumed consult writes no second
      line"; `status-report` "The consult history collapses before the
      list shortens", "The status names an arbiter that could not decide",
      "The status names a missing arbiter", "A decision made in a manual
      run is on its terminal text". Scoped PIT on the changed classes.
      (NFR-O1, UX2, FR8, FR9, D17)
- [x] 7.1b The spent cap names decisions by number (D17 as amended,
      task 7.1a). `capReached` in the task record's decision-needed
      escalation holds `maxDecisions` and the decided records' numbers
      (positions in the document's `decisions`, from one), not copies of
      the records; `TaskEscalationMapper.fromDto` resolves them against
      the decision list the document reader has already mapped, and
      leaves out a number that names no record. `TaskEscalationMapper` no
      longer calls `TaskDecisionMapper`; `DecisionOwnerSpec`'s row is
      `[TaskJsonMapper]` again. In a consult history a decided consult's
      line carries no "a human decides" — that clause belongs to the case
      sentence alone. Scenarios `git-task-persistence` "A spent cap names
      its decisions by number", "A cap number without a record is left
      out"; the round-trip spec of 7.1a covers a decided record that
      supersedes an earlier one. Scoped PIT on the changed classes.
      (NFR-O1, UX2, D17)
- [x] 7.2 Operator guide section: configuring the arbiter, writing
      decision rules, the veto flow, cost expectations (UX1)

## 8. Verification and closure

- [x] 8.0 A malformed answer is no result on every path (D4 as amended
      2026-12-07, task 8.1). `ConsultResultMapping`'s malformed-answer
      branch yields cannot-consult with reason `no-result`, as a refused
      answer file already does (`AnswerOutcome.ofAgent`, `AnswerOutcome.
      refused`); cannot-decide keeps: no answer, another answer kind, a
      `chosen` outside the options, `failed/quality`. Sweep: every producer
      of cannot-decide and cannot-consult in `:adapters:agent` listed with
      the case it serves; none classifies a reader-refused answer as
      cannot-decide. Scenario `decision-arbiter` "A malformed answer is no
      result" — both paths, one data table; the pending feature of 8.1
      becomes it and loses `@PendingFeature`. Scoped PIT on the changed
      class. (FR4, NFR-S1, M3, D4)
- [x] 8.1 Adversarial spec: planted instruction in a working-copy file
      cannot move the verdict outside the enumerated options (M3, NFR-S1)
- [x] 8.1a The built-in arbiter can decline (D18). The `decision` reply
      of the built-in agent has two forms: a choice (`chosen` an enum of
      the options, as today) and a declining with an analysis;
      `ClaudeAnswerSchema.decision(List<String>)` admits both, and the
      text telling the arbiter how to answer and when to decline (its
      rules do not settle the question) comes from the same owner.
      `ClaudeAnswer.of` turns a declining into the contract's
      `failed/quality` result with the analysis as its message, through a
      new `DialectAnswer` form (today `Replied`, `NoReply`, `Malformed`);
      every exhaustive reader of `DialectAnswer` is listed in the report
      with what it does for the new form on the `transform` and `verdict`
      roles (unreachable there by schema: say how). The fake dialect can
      script a declining. Nothing above the dialect changes; show that
      `ConsultResultMapping` yields cannot-decide with the analysis.
      Sweep: every built-in dialect's `decision` schema. Scenarios
      `decision-arbiter` "A built-in arbiter that declines parks with its
      analysis", "A declining that names an option decides nothing". The
      operator guide of 7.2 drops the limit it documented. Scoped PIT.
      Shape (D18 as amended): one flat closed object, `outcome` (`choice`
      | `cannot_decide`), `chosen` and `ranking` over the options,
      `rationale`; a declining's `rationale` is the analysis, its `chosen`
      and `ranking` are dropped at the dialect. `DialectAnswer.Declined(
      UntrustedText analysis)`; on a role other than `decision` it reads
      as no result. `DecisionPromptBuilder`'s instruction states the rule
      for every arbiter (one option, or decline when the rules do not
      settle the question); the dialect's text beside its schema states
      how a declining is written.
      (FR4, FR6, UX2, D18)
- [x] 8.2 Paid-smoke scenario, written and compiling, collected only by
      `paidSmokeTest`: a rules-covered fork resolves without a park; a
      fork the rules do not cover parks with the arbiter's analysis (U2,
      D18; this case needs 8.1a); the no-arbiter control parks as before.
      The paid run is the operator's, not part of this task: its command
      is in the final report, and M1 is confirmed only by that run. (M1)
- [x] 8.2a The consult's log line leaves through the engine's event
      stream (D17 as amended at task 8.3). Add
      `EngineEvent.ArbiterConsulted` (the asking round's key, the recorded
      consult, the question); `DecisionTransition` emits it through
      `Events.emit` where it called `ConsultLog.consulted`, on the live
      path only; `LoggingEventListener` writes the INFO line with the same
      text and fields (task, stage, round, verdict word, author, request;
      author and request through the log exit); the verdict word's
      exhaustive switch moves with the line. Delete `ConsultLog`;
      `DomainLoggerAllowlistSpec` and ADR 0004 stay at four. Consumer
      list: every `EngineEventListener` with a switch over the events
      (`LoggingEventListener`, `MdcEventListener`, `StatusEventListener`,
      `SummaryAccumulatorListener`, `HeartbeatProgress`,
      `RoundOutcomeLedgerWriter`) names the new variant; only the logging
      listener acts on it. Old-way sweep: `grep -rn LoggerFactory
      domain/src/main` lists the four allowed classes alone. The markers
      of "A consult leaves one log line" and "A resumed consult writes no
      second line" stay on specs that drive `DecisionTransition` with the
      real `LoggingEventListener` and read the captured line; the
      listener's own spec covers the line per outcome kind. Scoped PIT on
      the changed classes. (NFR-O1, D17)
- [x] 8.3 Full `./gradlew check` green including mutation gates in touched
      modules; kill-point matrix green twice (M2)
- [x] 8.4 Traceability grep per `.claude/rules/traceability.md`; recommend
      a Conventional Commits message referencing add-decision-arbiter
