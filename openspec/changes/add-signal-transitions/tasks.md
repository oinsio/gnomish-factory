# Tasks: add-signal-transitions

Traceability: FR/NFR/UX/M IDs from `proposal.md`; decisions D1 to D25 from `design.md`.
Depends on `model-task-run-aggregate` being merged. TDD per `.claude/rules/testing.md`: every
task's spec is written red first, and every scenario of the deltas gets its marker
`// Scenario: <spec-id> / <title>` with the test that exercises it. Per-task verification follows
`.claude/rules/verification-scope.md`; the root `check` runs once, in group 12.

Path prefixes: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish`,
`G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`AG` = `adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent`,
`P` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter/pipeline`,
`C` = `executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract`.

## 1. The law's model

- [x] 1.1 Add the value types signal, signal source and transition rule to `D/pipeline`, the
      rules and the exit to `StageDefinition`, and the side list to `PipelineDefinition` (D1, D2;
      FR1, FR2). Verify: `TransitionRuleSpec`, with a round-trip of every source word from
      `values()`.
- [x] 1.2 Parse `on:`, `exit:`, `side:` and `optional:` in `P/StructuralValidation`,
      `P/StageDefinitionMapper` and `P/PipelineMapper`; resolve the two limits beside the attempt
      limit (D1, D2, D6; FR1, FR2, FR7). Verify: the scenarios of "Stage manifests declare
      transition rules", "Transition limits resolve like the attempt limit" and "Stage order is
      declared, not derived".
- [x] 1.3 Change `P/StageConsistency.java:68-85` from "every directory is in the list" to "in
      `stages` or in `side`" (D16). Verify: the scenario "A stage directory in neither list is
      rejected".

- [x] 1.4 Give `D/pipeline/Signal` its grammar (D1 as amended): the constructor refuses a name
      that is not lowercase letters, digits and hyphens, begun by a letter or a digit, of at most
      64 characters, and one static test answers the same question without throwing.
      `P/StructuralValidation.checkTransitionRules` asks that test for every key of `on:` and
      reports a located error at `on.<name>` that states the grammar, before
      `P/StageDefinitionMapper` builds the signal (FR1, UX1). Consumers, each visited: the four
      `new Signal(` sites (`StageDefinitionMapper`, `StateJsonMapper`, `StateVisitMapper`,
      `TaskEscalationMapper`); a state reader reports a name outside the grammar in the form it
      reports an absent one. Sweep: `grep -rnE "new Signal\(|Signal::new" --include='*.java'`, test fixtures
      included. Do it before task 7.3. Verify: `SignalSpec` (a table of accepted and refused
      names, the limits of length included); the three scenarios of "A signal name has one
      grammar".

## 2. The load checks

- [x] 2.1 Write `TransitionGraphRule` in `D/pipeline` with the four graph checks of D3 and add it
      to `PipelineValidator` (`D/pipeline/PipelineValidator.java:72-79`) (FR3, NFR-P1, UX1).
      Verify: the five scenarios of "The transition graph is refused when it is provably broken",
      each asserting the three parts of the error text.
- [x] 2.2 Replace the positional test of `ArtifactGraphRule` (`D/pipeline/ArtifactGraphRule.java:126-143`)
      with the path walk of D4 (FR4). Duties of the removed test, each with its carrier: an
      unknown output id (kept, same error); a self-reference (kept); a later producer (now legal
      for an optional input, an error for a required one through the path walk). Verify: all
      scenarios of "Artifact references by identifier", old and new.
- [x] 2.3 Extend `PipelineValidatorRulesSpec` to list the rules the validator runs (D16). Verify:
      the spec fails when a rule is removed from the list.

## 3. Transitions in the domain

- [x] 3.1 Add the transition counts to `TaskState` (per rule, task, lifetime) with the reset on a
      human act, and the `signalled` opening with its reason to the visit; rows 17 to 23 are
      answers of `TaskRun.handle`, and `RunCommand.ReturnWithReply` and `RunCommand.ArbiterDecided`
      gain the pipeline definition (D6, D7; FR6, FR7, FR8). Verify: `TransitionCountsSpec` for rows 13, 17, 19, 21 and 22 of the state table and for the
      three resets.
- [x] 3.2 Extend `Advancement` to choose a position for a stage, an event and a signal, returning
      a chosen position or a refusal that names the limit (D1, D6, D16). Verify:
      `AdvancementSignalSpec`, one feature per row 2 and 13 to 23.
- [x] 3.3 Add `TransitionStopped` to `EscalationReport` and its word to `EscalationKind`. Give it
      its answer in the two owners of `model-task-run-aggregate`, design D8: `TaskRun.replyRequired`
      answers yes and `TakeOutcomeMapper.parkReason` answers `ESCALATION`. Widen
      `RunChange.StillAsked` to carry the escalation report that asks, and print the
      transition-stopped report in its two readers, `A/app/EscalationResume` and
      `A/app/TakeDecisionResume` (D11; FR7). Verify: `EscalationKindSpec`, `TaskRunSpec` and
      `ReturnRuleParkReasonSpec`, each over the permitted subclasses of `EscalationReport`; the
      scenario "A bare return of a stopped transition leaves the question open".
- [x] 3.4 Add the engine events `TransitionTaken` and `TransitionRefused` and their operator lines
      with new catalogue codes (NFR-O1). Verify: the scenarios of "Every transition leaves an
      operator line"; the log-catalogue gate.

## 4. The wire forms

- [x] 4.1 Map `transitions`, the `signalled` visit and `pendingSignal` in `G/state/StateJsonMapper`,
      omitted when empty (D7, D12; FR6, FR11, NFR-R3). Verify: the scenarios of both requirements
      of the `git/git-task-persistence` delta; M4 as a golden comparison on the reference run.
- [x] 4.2 Add the new escalation kind to `G/state/EscalationReportDto` and
      `A/status/json/EscalationDto`, through `EscalationKind` (D15). Verify: the scenario "Every
      escalation kind word survives the wire" and `EscalationKindOwnerSpec`.
- [x] 4.3 Add `Advancement.afterApproval` and `TransitionStanding` to `D/engine` (D21, D16; FR16).
      `afterApproval(definition, stage, pendingSignal)` answers a position or "the pending
      signal's rule is gone"; with no pending signal it answers the stage's exit.
      `TransitionStanding.of(state, definition)` answers, for each counted rule, its count and its
      limit or "gone", the task count and limit, the lifetime total and, at a gate with a pending
      signal, the signal and `afterApproval`'s answer. Consumers, all of them: `TaskState.approved`
      (wired in task 7.4) and `StatusReport.build` (task 4.4). Extend `PositionOwnerBoundarySpec`:
      `transitionLimits(` and `ruleLimitFor(` are spelled only under `D/engine`, `D/pipeline` and
      `P`. Verify: `TransitionStandingSpec` (a rule within its limit, a rule gone, a gate with a
      rule, a gate whose rule is gone, a gate with no signal); `PositionOwnerBoundarySpec`.
- [x] 4.4 Give the report model the visit, the standing and the law reading, and render them
      (D21; FR16, UX4). Add the sealed `StatusLawReading` to `A/status` (of the run, at a commit,
      not read with its reason; the form "of the run" names no commit and renders as
      `{"type":"ofRun"}`); `StatusReport.build` and `StatusReport.withoutRounds` take it and
      the state's visit, counts and pending signal, and build the standing through
      `TransitionStanding.of`. Map the JSON fields of D21 in `A/status/json` and the text lines in
      `A/status/StatusTextRenderer`. Extend `status-report-v1.reference.json` with a task that
      took transitions and a gate with a pending signal. Verify: the three scenarios of "Single
      report model behind every render"; the scenarios "A task after two transitions shows its
      counts", "A task with no transition shows no counts" and "A counted rule the law dropped is
      marked as gone"; the reference-file spec.
- [x] 4.5 Read the task's law in `gnomish status` (D21; FR16, UX4). `BranchStateResult.Found`
      carries the task's pinned base, read by `G/BranchStateReader` at the registered commit with
      the record; `A/app/StatusCommand` takes the `PipelineSource`, binds through
      `ManualResumeLawBinding.of` and `bindTaskTier` with no fetch, and hands the reading to the
      report. A ref that resolves nowhere, an invalid law and an I/O fault each give the "not
      read" form with its reason; the exit code is unchanged. Sweep:
      `grep -rn "StatusReport.build(" --include=*.java */src/main adapters/*/src/main` and
      confirm every caller passes a reading: `A/app/RunnerOutcomeLoop` (thread the run's
      definition from `run` to `handleCompleted`) and `A/app/CompletedResume` with its four
      callers pass the form "of the run", in this task. Verify: the scenarios "A parked task shows the
      pending signal of its gate", "The limits name the law they were read at", "An unreadable
      law leaves the counts and hides no fact" and "A gate whose law is unreadable shows the
      signal alone", on a bare origin and a clone.
- [x] 4.6 Show the transitions in the checkpoint and finish tracker reports (D21; FR16).
      `A/app/TakePauseExit` and `A/app/TakeFinishReport` pass `TrackerReport.of` the state's
      visit, counts and pending signal and the reading "of the run" over the run's definition.
      Verify: the four scenarios of "A tracker report shows the visit and the transitions";
      `TrackerReportSpec`.
- [x] 4.7 Move the law reading to a section of its own (D21 as amended; FR16, UX4). In
      `A/status/json` the `law` object leaves `transitions` and becomes a top-level section before
      it, omitted only when the document has neither `transitions` nor `pendingSignal`. In
      `A/status/StatusTextRenderer` one law line (`law at <commit>` or `law not read: <reason>`)
      replaces the commit in the block's heading and the separate reason line, under the same
      condition; a running command's report prints none. Regenerate the three reference files.
      Verify: the scenarios "A first gate with no transition still names the law", "A gate whose
      law is unreadable shows the signal alone", "The sections read from the law appear only with
      a value" and "The gate document pins the pending signal"; the reference-file specs.

## 5. The `signal` answer

- [x] 5.1 Add `Signal` to `C/Answer.java` and `C/AnswerKind.java`, and the kind to
      `executor-contract/src/main/resources/schemas/executor-answer.schema.json` (D5; FR5).
      Verify: `WireVocabularyRoundTripSpec`; a new `AnswerKindSchemaIdentitySpec` asserting the
      schema's enumeration equals the enum's words (D15).
- [x] 5.2 Handle the new kind at every place that switches over answer kinds, all in this task:
      `C/AnswerReader.java:44-55`; `C/AnswerWriter.java:35-46`; `AG/claude/ClaudeAnswerSchema.java:94-109`;
      `AG/claude/ClaudeAnswer.java:104-108`; `AG/program/ProgramCompletedAnswer.java:56-66,98-114`;
      `AG/program/ConsultResultMapping.java:98-101`; `AG/program/AnswerOutcome.java:164`;
      `bootstrap/.../app/conformance/CaseJudgement.java:140-153`;
      `D/engine/ExecutorOutcomeClassifier.java:121`; `D/engine/CheckRoundAnswers.java:42`;
      `D/engine/AttemptAccounting.java:28-32`; `D/engine/RoundExecution.java:156-163`;
      `D/engine/StageAttemptLoop.java:109-136`. Sweep: `grep -rn "DecisionRequest\b" --include=*.java */src/main`
      and confirm every switch found has an arm for the new kind. Verify: the scenarios of
      "Optional structured answer".
- [x] 5.3 Render the signals a stage may give as a closed enumeration in the Claude transform
      answer schema, from the frozen law (D5; NFR-S1). Verify: `ClaudeSignalSchemaSpec`; the
      adversarial feature of M5.
- [x] 5.3a Put the stage's signals on the `transform` request (D23; FR5, NFR-S1). Add the optional
      `signals` to `C/RoleInputs` (not written when empty, absent reads as empty) and to
      `executor-request.schema.json`; fill it from `StageSignals.of(stage, SignalSource.STAGE)`
      where the `transform` request is built; `AG/claude/ClaudeAnswerSchema` takes its enumeration
      from the request (task 5.3); the file-answer instruction (`AnswerForm.AgentFile`) names the
      `signal` form and the names when the field is non-empty. Sweep:
      `grep -rn "StageSignals.of(" --include='*.java' */src/main adapters/*/src/main` and confirm
      the request builder and `SignalAdmission` are the only callers. Verify: the four scenarios
      of "A transform request names the signals the stage may give"; `WireVocabularyRoundTripSpec`.
- [x] 5.4a Add the capability `signals` (D24; FR5, FR17): the word in `C/Capability` and in the
      describe schema; the Claude dialect declares it, `command` does not; every other describe
      in production and in the fixtures is visited and its choice written in the task report.
      `A/describe/DescribeAgreement.stageErrors` refuses a stage that holds a rule `by: stage`
      and names a program without it, with a located error naming the executor, the stage and
      the rule. `D/pipeline/BuiltInExecutors` states once that `command` gives no signal; a load
      rule in `D/pipeline`, listed in `PipelineValidatorRulesSpec`, refuses a `command` stage
      with a rule `by: stage` at `on.<signal>.by`; the describe of `command` maps the same
      statement, and `ExecutorRegistryEntrySpec` pins the describes of `command` and `claude` to
      it. One feature loads a law with no declared executor, a `command` stage and a rule
      `by: stage`, and expects the load error. Sweep: `grep -rn "Capability\." --include='*.java'`. Verify:
      `DescribeAgreementSpec`; the round-trip spec of `Capability`; the two new scenarios of
      "Describe handshake"; the new scenario of "Claude describe"; the two scenarios of "A
      stage rule needs an executor that can give a signal".
- [x] 5.4 Add the kit case `signal` to `KitCase` and to the stand-in `steps/executor-run.sh`, and
      edit the registry row "the thirteen case names" in `docs/sync-pair-registry.md`: the row
      names fifteen cases, `quota-hold` and `signal` among them (D15, D24; FR17). The case's
      request carries `roleInputs.signals` with one name, and the stand-in answers with it (D23).
      The case is not applicable without the `signals` capability, as a `pending` case is
      without `poll`. Verify: the five scenarios of the `executor/conformance-kit` delta; the kit
      over the `command` built-in reports the case not applicable.
- [x] 5.5 Name the host git-mode round's answer file in the envelope (D22; FR5, NFR-R1).
      `G/MidRoundPushRounds` names `EnvelopePaths.answerFile(key, token)` as the round's answer
      path and env fragment; `AG/HostRoundEnvironmentSource` keeps the scratch path for the
      in-place mode. `AdmissionRule.hostRound` takes the key and the token and permits that one
      path; `EnvelopeRestore.uncommittedEdits` does the same for the working tree; consumers, all
      of them: `G/WorktreeSnapshot` and `G/GitAttemptPersistence` through `HostRoundBoundary`.
      Remove the `UNVERIFIABLE` close of a signalled round from `G/SnapshottingStageExecutor`, and
      bring the javadoc of `A/app/GitModeRunner`, `AdmissionRule` and
      `ResumeVerificationStageExecutor` in line. Sweep: `grep -rn "freshPath(" --include='*.java'
      adapters/*/src/main` and confirm no git-mode round takes its answer path from it. A
      `ConsultResultMapping` arm for a `signal` answer gives cannot-decide (D5). Verify: the three
      scenarios of "A stage's signal survives a kill on both media"; `SignalledRoundResumeSpec`
      on a bare origin, host and box; `GitModeWorkspaceHygieneSpec`; `HostRoundBoundary` specs;
      the scenario "A signal answer on a verdict or decision request is malformed".
- [x] 5.6 Stage the envelope past every ignore rule (D22 as amended; FR5, NFR-R1). Add
      `RoundStaging` to `G`: it runs `git add -A` and then `git add -f` over the state directory
      when the directory exists, and it gives the same two steps as the script fragment a box
      runs. Consumers, each visited: `G/WorktreeSnapshot`, `G/GitAttemptPersistence`,
      `G/WorktreeSalvage`, `G/GitTaskRepository.stageAll`, `G/InBoxSnapshot`, and the box's
      salvage and round commit. Sweep: `grep -rnE '"add", "-A"|git add -A' --include='*.java'
      adapters/*/src/main`; no hit stays outside the owner. Add the architecture spec that bans
      the spelling elsewhere. Verify: the two new scenarios of "A stage's signal survives a kill
      on both media"; `SignalledRoundResumeSpec` with `.gnomish-task/` in the project's
      `.gitignore`, host and box; the scenario "A host round in a branch mode writes its answer
      into the envelope" of `sandbox/execution-environment`, whose marker goes on
      `HostModeRoundSpec`.

## 6. The engine honours a stage's signal

- [x] 6.1 Carry a round's signal on its record and honour it after the verify chain passes, through
      the pass transition (D5, D7; FR5, FR6). Verify: the four scenarios of "A signal from a stage
      round moves the task by its rule" and the two new scenarios of "Advancement modes".
- [x] 6.2 Raise `TransitionStopped` on a refusal, on the live path and from the record at a pickup
      through one function (D6, D11; FR7, NFR-R2). Verify: the four scenarios of "Limits bound the
      transitions of a task"; "A stopped transition is its own escalation".
- [x] 6.3 Add the kill windows of rows 13, 15, 17, 19, 21 and 22 to the kill-point matrix, each
      with a second recovery pass (NFR-R1, NFR-R2, M3). Verify: the three scenarios of "A
      transition is one durable write"; `TransitionCountIdentitySpec` on a real bare origin.
- [x] 6.4 Park as a pipeline mismatch when a recorded signal's rule left the law (FR15). Verify:
      the scenarios of "A recorded transition whose rule left the law parks the task".
- [x] 6.4a Park a pipeline mismatch in `gnomish run` as `take` does, for a gone rule, a stale stage
      and a differing executor version (D25; FR15). Remove the `InternalErrorException` branches of
      `A/app/RunnerOutcomeLoop.handleEscalated` and `A/app/EscalationResume.resume`, so the park is
      recorded, the process exits 10 and a bare `--resume` returns it through
      `RunCommand.ReturnWithoutReply`; a `--decision` at a stage is recorded as on any escalation
      with no question. Remove the two rows "the PipelineMismatch rule of run alone" from
      `EscalationClassificationBoundarySpec`. Sweep: `grep -rn "PipelineMismatch" A/app` shows no
      test of the kind outside the renderers and `TakeOutcomeMapper`. Verify: the three new
      scenarios of "Outcome loop with in-process resume" and the new scenario of "Exit codes by
      outcome family" (`cli/manual-run`), on the host and in a container, for each of the three
      causes; under an unchanged law a second resume parks again for a stale stage, a differing
      version and a pending signal at a gate, and runs the stage for a gone rule at a stage;
      `EscalationClassificationBoundarySpec`.

## 7. The arbiter, the human and the gate

- [x] 7.1 Preparatory: take up the refactoring-register entry "model-task-run-aggregate O4". Add
      the query `TaskState.atGate()` and serve the three gate tests of `D/engine/TaskRun.java` with
      it; `A/app/GitResumeRunner`, `A/app/ContainerResumeRunner` and
      `CheckpointApproval.continuePause` ask the run state they already load; the destructuring
      tests that need the gate's stage name stay. Delete the entry from
      `docs/refactoring-register.md`. No behaviour changes. Verify: the existing specs of the
      resume runners and `TaskRunSpec` stay green; `grep -n "instanceof Position.AwaitingApproval"`
      over the four files prints only the destructuring tests.
- [x] 7.2 Build the consult's option list as a typed list with each option's origin and pass it to
      the consult request and to `A/app/DecisionNeededRender` (D8, D16; FR9, UX3). Verify: the six
      scenarios of the `pipeline/decision-arbiter` delta that task 7.2a does not name.
- [x] 7.2a Close the cases task 7.2 found (D8 and D11 as amended, D16; FR1, FR7, FR9, UX1).
      (1) Add two load rules in `D/pipeline`, run by `PipelineValidator`: a rule whose `by` lists
      `arbiter` on a stage with no `decisions:` section is an error at `on.<signal>.by`, and a
      second rule of one stage with an equal `option` text is an error at `on.<signal>.option`.
      (2) Give `ConsultOptions` the one method that says which option a chosen text names, the
      law's options first, and make `ConsultResultMapping` ask it; a text the gnome and the law
      both offer gives the signal, also when the gnome's repeats stayed in the list. Sweep:
      `grep -rn "forConsole().equals" A/adapter/agent A/app D/engine` shows no other comparison of
      a chosen text with an option. (3) `ConsultOptionOwnerSpec` covers the consumers of the D16
      row. Verify: the three scenarios of "An arbiter rule needs an arbiter and an option text of
      its own", the two new scenarios of the `pipeline/decision-arbiter` delta, the scenarios of
      "The record names the law's options and a decision's signal" and "The decision's commit
      records a transition a limit refused" in `git/git-task-persistence`, and "The law's options
      and a decision's signal are shown" in `observability/status-report`.
- [x] 7.3 Add `SignalLine` beside `D/engine/SupersedeLine.java` and read it in
      `DecisionBuilder.answering`; rows 17 to 20 are answers of `TaskRun.handle` to
      `RunCommand.ArbiterDecided` and `RunCommand.ReturnWithReply` (D7, D9, D16; FR10, NFR-S2).
      Verify: the three scenarios of "A human reply names a signal"; `DecisionOwnerSpec` extended
      to ban the literal `Signal:` elsewhere.
- [x] 7.4 Record the pending signal at a gate and apply it in `TaskRun.handle`'s answer to
      `RunCommand.Approve` (D7, D12; FR11). `TaskState.approved` takes its position from
      `Advancement.afterApproval` (task 4.3, D21) and no longer calls `Advancement.afterGate`.
      Verify: the first two scenarios of "A gate follows the pending signal and reads the reply";
      `PositionOwnerBoundarySpec`: `afterGate` has no caller outside `Advancement`.
- [x] 7.5 Read the reply at a gate: `TaskRun.returnWithReply` admits it (rows 21 to 23) and
      `RunRefusal.REPLY_AT_GATE` is narrowed to row 23; `A/app/ResumeDecisionGuard` follows the
      rule and stops refusing `--decision` at a gate. The reply reaches the approval through
      `A/app/CheckpointApproval.approve` and, on its gate branch only,
      `CheckpointApproval.continuePause`, through the one decision builder. Mirrored edit, in this
      task: `A/app/GitResumeContinuation` ↔ `A/app/ContainerResumeOutcomes` (the `run --resume`
      pair, through `continuePause`) and `A/app/HostResumeMechanics` ↔
      `A/app/ContainerResumeMechanics` (the `take` pair, through the port method
      `A/app/ResumeMechanics.approveCheckpoint`). On `take`, the reply is collected at the
      `CHECKPOINT` return in `A/app/TakeLoadedBranchRoutes.resumeAtGate` through
      `order.tracker().collectDecisions`; its last entry is passed to `approveCheckpoint`, whose
      approval commit lands first, and the "acting on decision" ack follows it through
      `A/app/take/DecisionAck.appendThenAcknowledge`, as on the `ESCALATION` path, before any stage
      runs. A refused reply (row 23) keeps `A/app/port/LifecycleRefusal` as it is: the write throws
      `A/app/port/ResumedWriteRefusedException` inside the ack's intent, so no ack posts;
      `CheckpointApproval` writes the one WARN naming the line and rethrows; `resumeAtGate` catches
      it and re-parks the task as `CHECKPOINT` through `order.tracker().park` with a report naming
      the line (no commit, no stage run); `A/app/GitResumeRunner` and `A/app/ContainerResumeRunner`
      catch it on `run --resume --decision` and exit 2. The signature of `resumeAtGate` is
      unchanged (NG10). Grep the callers of `CheckpointApproval.approve`
      and `CheckpointApproval.continuePause` first; the list is as of `7c7332e5` (D12, D15; FR11).
      Verify: the scenarios of the same requirement from its third on; the scenarios "A reply at a gate is
      refused" and "A reply at a gate approves it as a decision" of `pipeline/stage-engine`;
      "Decision without a question is a usage error", "A decision at a gate is read" and "A
      mistyped signal at a gate is refused" of `cli/manual-run`; "Returned checkpoint is approved
      before the run continues" and "A returned checkpoint with a mistyped signal is parked again"
      of the `tracker/tracker-take` delta; "Ack precedes acting" and "Reply consumed on resume" of
      `tracker/tracker-take` and "Kill between branch append and acknowledge" of
      `tracker/github-tracker`, for a returned checkpoint.
- [x] 7.5a At a gate whose pending signal lost its rule, follow a reply's signal and refuse the rest
      (D25; FR11, FR15). `TaskRun.returnWithReply` tries row 22 before the pending signal's rule
      is asked for; `A/app/CheckpointApproval.approve` hands the reply to the task run and does
      not test it for a signal; a reply with no signal line writes nothing, is not acknowledged on
      `take`, and on `run` the output says the decision was not recorded. On `take`,
      `A/app/TakeLoadedBranchRoutes.resumeAtGate` collects the reply on a return from the
      checkpoint park and from the mismatch park of the gate, and the mismatch report of a gate
      shows the `Signal:` lines a human may give. Verify: "A reply's
      signal replaces a pending signal whose rule is gone", "A reply to the mismatch report of a
      gate is read", "A misspelt signal line at a gate whose pending rule is gone parks as the
      mismatch" and "A reply with no signal does not
      open a gate whose pending rule is gone" (`pipeline/stage-transitions`); "A decision a
      mismatch at a gate did not record is named" (`cli/manual-run`).
- [x] 7.5b Anchor the collection of replies on the factory's first park (D26, D16; FR10, FR11).
      `Tracker.collectDecisions` returns the human comments after the first park that follows
      the last decision ack, or after the task's first park when no ack exists; a task never
      parked has none. Change the port's javadoc, `H/GithubDecisions.collectDecisions` (the
      `park` marker of `GithubMarkerKind`), the in-memory adapter (`decisionsSinceAck`) and the
      port contract suite, which gains the four new scenarios and runs against both adapters.
      The sample tracker of `gnomish-plugin-api/sample` returns no reply and stays. The callers
      `A/app/TakeCheckpointReturn`, `A/app/TakeDecisionResume`, `A/app/AnsweredTipRedrive` and
      `A/app/take/DecisionAck` do not change. Sweep: `grep -rn "postedAt" A/app` shows no caller
      that compares a reply's time. Verify: the six scenarios of "Decision collection anchored
      to the last ack" in the `tracker/tracker-port` delta; a `take` spec in which a gate is
      approved with no reply on a task whose thread holds an older human comment, and no
      decision is recorded.
- [x] 7.6 Reset the working counts on a reply, a bare return and an approval (D6; FR8). Verify: the
      four scenarios of "A human act resets the working counts". The return of an aborted task
      resets nothing (D6 as amended).
- [x] 7.6a Keep the entry reason across the visits at one stage (D13 as amended, D16; FR12).
      `D/engine/StageVisit.next` keeps the reason for `resumed` and `decided` and drops it for
      `started`, `advanced` and `approved`; the constructor refuses a reason on those three and a
      missing one on `signalled`. `StageVisit.openedBySignal` gives the reason exactly when the opening is
      `signalled`, and the three readers that mean "a signal opened this visit" ask it and no
      longer test the presence of a reason: `D/engine/RecordedRuleCheck`,
      `D/engine/TransitionEvents.taken` and `TaskState.visitOpenedByDecision`. The status
      (`StandingLines`, `StandingMapper`) shows the kept reason beside the opening as recorded. The state readers accept a reason on a `resumed` or `decided`
      visit. Sweep: `grep -rn "visit().reason()"`, each hit is the briefing request, the status or
      a reader of the visit history (`EscalationMapper`, `TransitionStoppedRender`), checked one
      by one in the task report. Verify: `StageVisitSpec` over the six openings; `GoneRulePreflightSpec`
      (a `resumed` visit that keeps a reason whose rule is gone runs its stage); a bare return
      after an arbiter's signal raises no second transition event and is not a visit a decision
      opened; the state
      round-trip spec with a `resumed` visit carrying a reason.
- [x] 7.6b Record with the visit which decision gave its signal (D13 as amended during task 7.7,
      D16; FR12). `StageVisit` gains `decision`, required by the constructor exactly when the
      reason's source is `arbiter` or `human`; `D/engine/TaskRun.followed` is the one writer and
      passes the number of the decision it appends (rows 17, 19 and 22); `StageVisit.next` keeps
      it with the reason; `StateVisitDto` and `StateVisitMapper` write and read it, omitted when
      absent, and a state that breaks the constructor's rule is a located read error. Verify:
      the three scenarios of "The visit records the decision that gave its signal"
      (`git/git-task-persistence`); "A signal a stage gave names no decision"
      (`pipeline/stage-transitions`); `StageVisitSpec`.
- [x] 7.7 Hand the briefing what the stage is told about its entry and render the entry section
      from it (D13 as amended, D16; FR12). One reading in `:domain` joins the current visit with
      the task's full decision list and answers the reason and, for the decision, one of: none,
      the decision with its number, the number of the decision that overruled it
      (`DecisionsInScope.supersededBy`); it refuses a number that names no decision. The engine
      puts the answer into `StageExecutor.Request`. `adapters/.../briefing/BriefingSections`
      alone prints it: the signal, the source, the stage it came from, and the decision text
      inside the renderer's fence, or the line naming the overruling decision. No renderer
      searches the decision list; sweep `grep -rn "signal()" adapters/agent/src/main`. Verify:
      every scenario of "A stage entered by a signal is told why" but the first, and of the
      first scenario the signal, the stage `review` and the source `stage`; the first three
      scenarios of "The entry reason names the decision that gave the signal"; the findings of
      the two scenarios that name them are asserted in task 8.3.

## 8. Findings with a signal (cut line, see proposal "Impact")

- [x] 8.1 Read the SARIF 2.1.0 standard for `ruleId`, `level`, `locations`, `logicalLocations` and
      `partialFingerprints`, and record in the task report the exact field paths D10 relies on. If
      a path differs from D10's wording, correct D10 through `/opsx:update` before 8.2.
- [x] 8.1a Give a Claude signal's findings a rule and a place (D10 as amended; FR13, FR14). In
      `AG/claude/ClaudeAnswerSchema`, the findings of the `signal` outcome become closed objects
      `rule`, `level`, `message`, `file`, `symbol`; the verdict's `findings()` stays as it is.
      `AG/ReplyFindings` maps the object to a SARIF result, an empty `file` or `symbol` to absent;
      `AG/claude/ClaudeTransformAnswer` stops passing a fixed level. Add the symbol to
      `executor-contract`'s `SarifResult`: the reader takes
      `locations[0].logicalLocations[0].fullyQualifiedName`, else `name` of that same logical
      location, and the writer writes `fullyQualifiedName`. The reader takes the rule from
      `ruleId`, else from `rule.id` (D10 as amended during task 8.1). The signal instruction of
      the dialect says to give one kind of defect one identifier in every round and the path
      from the repository root with forward slashes. `AG/runner/AnswerForm` tells an agent that
      writes its own answer file what a finding of a signal owes: the rule, the level, the file
      and the symbol, and one identifier for one kind of defect. Consumers of `ReplyFindings`, each visited:
      `JudgeVerdictExtractor`, `ClaudeTransformAnswer`. Sweep: `grep -rn "new SarifResult("
      --include='*.java'`. Verify: `ClaudeSignalFindingsSpec`; `ClaudeSignalSchemaSpec` (the
      schema of a stage with no signal and of a verdict unchanged); the four scenarios of "A
      signal's findings name the rule and the place".
- [x] 8.2 Add `FindingFingerprint` to `D/engine` and compute it for each result of a signal's
      findings (D10 as amended during task 8.1, D16; FR13). `FindingFingerprint.of` takes the
      rule, the artifact and the symbol and answers a fingerprint or none: a blank rule gives
      none, segments `.` of the artifact are removed, and the value is the SHA-256 of a record
      with a version number and each text with its length.
      `A/app/port/check/SarifResultReading.toDomain` is its one caller and
      `VerdictAnswer.Result` carries the answer; the three texts travel no further. State the
      known limits of D10 in the description of the answer schema's findings. Sweep: `grep -rn
      "ruleId\|fullyQualifiedName" --include='*.java'` outside `executor-contract` and
      `SarifResultReading`. Verify: the six scenarios of "Findings travel with a signal and
      carry a fingerprint".
- [x] 8.3 Carry the findings in the visit record and the request's entry reason, and render them
      in the briefing's entry section of task 7.7 (D13, D16; FR12). Verify: of the first
      scenario of "A stage entered by a signal is told why", that the briefing names both
      findings.

## 9. The no-progress exit (cut line)

- [x] 9.1 Record the refusal of a round's signal (D11 as amended in task 9.1; FR7, FR9, NFR-R2).
      The `Refused` branch of `TaskState.signalledPass` writes `refusedTransition` in the round's
      commit, and the field gains the findings the signal carried, empty for a decision
      (`TaskState.refusing`). `RefusedTransition.unfollowed` reads that field only: delete its
      reading of the last round's signal. Consumers to visit: `RefusedTransition.recorded`,
      `VerdictTransition`, `DecisionTransition`, `EnginePreflight.atStage`, `RecordedRuleCheck`,
      `StateJsonMapper` and its DTO. Sweep: `grep -rn "getLast().signal()\|round.signal()"
      domain/src/main --include='*.java'` shows no reader that decides a refusal. Verify: the
      seven scenarios of "The commit of a refused signal records the refusal", the kill-point
      matrix row for the window after the round's commit, and the limit scenarios of task 6.2
      still green.
- [x] 9.1a Refuse the third consecutive firing with one blocking fingerprint (D10 as amended in
      task 9.1; FR14). `Advancement.positionOn` takes the findings of the firing in hand and
      reads the rule's last two firings from `transitions.sinceHumanAct`; no count per
      fingerprint is stored. Three is a constant of `Advancement`. One fingerprint carried twice
      by one firing counts once, as blocking when any of its results is at level `error`. A
      firing with no findings breaks the series. No progress is named before a spent limit.
      `TransitionStopped` gains the findings that carry the repeated fingerprints, on both wire
      forms and in both printed reports, and its `limit` is three. Verify: the six scenarios of
      "The same finding three times parks the task".

## 10. Documentation

- [x] 10.1 Add the glossary entries of D19 to `docs/glossary.md`, and bring the entry "Visit
      opening" in line: six events, with `signalled` (a **signal transition** reached the stage)
      added and `visit.rule` and `visit.source` named as recorded for it and kept by a `resumed` or `decided` visit at the same stage. The entry "Signal" states
      the grammar of a name (D1 as amended). Verify: thirteen
      headwords found by grep; `grep -n "which of six events" docs/glossary.md` prints one line.
- [x] 10.2 Extend `docs/adr/0024-stage-transitions-by-signal.md` with the decisions D1, D2, D6 and
      D8, and write `docs/guides/operator-guide-transitions.md`: declaring rules and side stages,
      the load errors with their fixes, the `Signal:` line, gates, limits, a rendered Mermaid graph
      of an example pipeline, and the known divergence of D21 (a returned task on a base other
      than the default branch). Extend `docs/guides/operator-guide-arbiter.md` with the options the
      law adds to a consult (D8 as amended): the `option` text of a rule, what a choice of it
      does, and the two load errors of an arbiter rule with their fixes. Verify: the guide is
      linked from `docs/guides/operator-guide.md`, and `grep -n "option" docs/guides/operator-guide-arbiter.md`
      shows the new section.
- [x] 10.3 Describe the `signal` answer, the request's `roleInputs.signals` (D23) and the
      capability `signals` (D24) in `docs/guides/adapter-author-guide.md`. Say there that a finding takes part in the
      no-progress exit only with a rule identifier that stays the same between rounds, and that
      the stage's instructions should list the identifiers a reviewer may use (D10 as amended).
      Verify: the section names the kit case, the field and the rule identifier.
- [x] 10.4 Update `README.md` lines that say a pass proceeds to the next stage. Verify:
      `grep -n "next stage" README.md` reviewed line by line in the task report.

## 11. Security check

- [x] 11.1 Write the adversarial spec of M5: a planted file names an undeclared signal and a stage;
      a round's answer and an arbiter consult yield no transition (NFR-S1, NFR-S2). Verify: the
      spec is green and red with the schema enumeration removed.

## 12. Final gate

- [x] 12.1 `openspec validate add-signal-transitions --strict` and
      `scripts/check-merged-specs.sh add-signal-transitions`.
- [x] 12.2 Measure M1's load time on the reference machine and record it.
- [x] 12.3 Take the next MINOR version of `:gnomish-plugin-api` in `gnomish-plugin-api/build.gradle`,
      run `updateApiCompatibilityBaseline`, and add the row to `gnomish-plugin-api/README.md`,
      "Versioning" (D20). Verify: `./gradlew :gnomish-plugin-api:japicmpApiGate` is green.
- [x] 12.3a Stop the snapshot writer that `ObservabilityAssemblySpec` starts. Its first feature
      calls `observability.start()` on a 20 ms interval and never stops it, so the writer's thread
      still writes under the feature's temporary directory while Spock deletes it, and
      `:application:test` failed twice on this branch with `NoSuchFileException` from the
      directory's cleanup. The spec is not part of this change; the fix is here because the root
      `check` of task 12.4 must not fail by chance. Add a `cleanup:` block that ends the writer
      the way `serve` does (`ObservabilityWiring.finalizeStopped`) and returns only after the
      writer's thread has ended. No longer wait, no retry, and the directory's cleanup stays on.
      Verify: the spec by name, 20 runs, all green.
- [ ] 12.4 Run the kill-point matrix specs by name, then the root `./gradlew check`.
- [x] 12.5 Recommend a commit message from the diff; do not commit.

## Operator follow-up

- Apply the two sentences of design D18 on `main` after this change's pull request merges, one
  commit: `docs(rules): transition rules in the stage contract; the visit number as an identity`.
  Check: `grep -n "transition rules" .claude/rules/stage-description.md` and
  `grep -n "visit number" .claude/rules/crash-consistency.md` each print one line.
- Reshape this repository's pipeline under `.gnomish/` (proposal NG1): rules for the reviews, a
  side stage for plan revision, the arbiter's rules file. This is the third step of ADR 0024.

## Workflow follow-up

- `enforce-artifact-contracts` and `add-pipeline-routing` open their MODIFIED blocks of "Outcome
  and report model", "Artifact references by identifier" and "Semantic validation" with a
  `Layered on … as modified by add-signal-transitions` preamble, through `/opsx:update`.
- `add-pipeline-routing` and `add-epic-decomposition` drop the sentences that say pipelines stay
  linear, and the routing pin hash names the transition rules among what it covers.
- `add-pipeline-routing` reads NG12 of this proposal when it settles its open question "Resume
  rebinding of the definition": the rules and limits of a returned task follow that definition.
- `add-stage-iteration` states what happens to the item cursor when a transition leaves an
  iterated stage (proposal NG4).
