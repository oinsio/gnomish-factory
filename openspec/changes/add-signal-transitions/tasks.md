# Tasks: add-signal-transitions

Traceability: FR/NFR/UX/M IDs from `proposal.md`; decisions D1 to D20 from `design.md`.
Depends on `model-task-run-aggregate` being merged. TDD per `.claude/rules/testing.md`: every
task's spec is written red first, and every scenario of the ten deltas gets its marker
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
- [ ] 4.3 Show the visit and the counts in the status JSON and text (FR16, UX4). Verify: the three
      scenarios of the `observability/status-report` delta.

## 5. The `signal` answer

- [ ] 5.1 Add `Signal` to `C/Answer.java` and `C/AnswerKind.java`, and the kind to
      `executor-contract/src/main/resources/schemas/executor-answer.schema.json` (D5; FR5).
      Verify: `WireVocabularyRoundTripSpec`; a new `AnswerKindSchemaIdentitySpec` asserting the
      schema's enumeration equals the enum's words (D15).
- [ ] 5.2 Handle the new kind at every place that switches over answer kinds, all in this task:
      `C/AnswerReader.java:44-55`; `C/AnswerWriter.java:35-46`; `AG/claude/ClaudeAnswerSchema.java:94-109`;
      `AG/claude/ClaudeAnswer.java:104-108`; `AG/program/ProgramCompletedAnswer.java:56-66,98-114`;
      `AG/program/ConsultResultMapping.java:98-101`; `AG/program/AnswerOutcome.java:164`;
      `bootstrap/.../app/conformance/CaseJudgement.java:140-153`;
      `D/engine/ExecutorOutcomeClassifier.java:121`; `D/engine/CheckRoundAnswers.java:42`;
      `D/engine/AttemptAccounting.java:28-32`; `D/engine/RoundExecution.java:156-163`;
      `D/engine/StageAttemptLoop.java:109-136`. Sweep: `grep -rn "DecisionRequest\b" --include=*.java */src/main`
      and confirm every switch found has an arm for the new kind. Verify: the scenarios of
      "Optional structured answer".
- [ ] 5.3 Render the signals a stage may give as a closed enumeration in the Claude transform
      answer schema, from the frozen law (D5; NFR-S1). Verify: `ClaudeSignalSchemaSpec`; the
      adversarial feature of M5.
- [ ] 5.4 Add the kit case `signal` to `KitCase` and to the stand-in `steps/executor-run.sh`, and
      edit the registry row "the thirteen case names" in `docs/sync-pair-registry.md` (D15; FR17).
      Verify: the three scenarios of the `executor/conformance-kit` delta.

## 6. The engine honours a stage's signal

- [ ] 6.1 Carry a round's signal on its record and honour it after the verify chain passes, through
      the pass transition (D5, D7; FR5, FR6). Verify: the four scenarios of "A signal from a stage
      round moves the task by its rule" and the two new scenarios of "Advancement modes".
- [ ] 6.2 Raise `TransitionStopped` on a refusal, on the live path and from the record at a pickup
      through one function (D6, D11; FR7, NFR-R2). Verify: the four scenarios of "Limits bound the
      transitions of a task"; "A stopped transition is its own escalation".
- [ ] 6.3 Add the kill windows of rows 13, 15, 17, 19, 21 and 22 to the kill-point matrix, each
      with a second recovery pass (NFR-R1, NFR-R2, M3). Verify: the three scenarios of "A
      transition is one durable write"; `TransitionCountIdentitySpec` on a real bare origin.
- [ ] 6.4 Park as a pipeline mismatch when a recorded signal's rule left the law (FR15). Verify:
      the scenario of "A recorded transition whose rule left the law parks the task".

## 7. The arbiter, the human and the gate

- [ ] 7.1 Preparatory: take up the refactoring-register entry "model-task-run-aggregate O4". Add
      the query `TaskState.atGate()` and serve the three gate tests of `D/engine/TaskRun.java` with
      it; `A/app/GitResumeRunner`, `A/app/ContainerResumeRunner` and
      `CheckpointApproval.continuePause` ask the run state they already load; the destructuring
      tests that need the gate's stage name stay. Delete the entry from
      `docs/refactoring-register.md`. No behaviour changes. Verify: the existing specs of the
      resume runners and `TaskRunSpec` stay green; `grep -n "instanceof Position.AwaitingApproval"`
      over the four files prints only the destructuring tests.
- [ ] 7.2 Build the consult's option list as a typed list with each option's origin and pass it to
      the consult request and to `A/app/DecisionNeededRender` (D8, D16; FR9, UX3). Verify: the six
      scenarios of the `pipeline/decision-arbiter` delta.
- [ ] 7.3 Add `SignalLine` beside `D/engine/SupersedeLine.java` and read it in
      `DecisionBuilder.answering`; rows 17 to 20 are answers of `TaskRun.handle` to
      `RunCommand.ArbiterDecided` and `RunCommand.ReturnWithReply` (D7, D9, D16; FR10, NFR-S2).
      Verify: the three scenarios of "A human reply names a signal"; `DecisionOwnerSpec` extended
      to ban the literal `Signal:` elsewhere.
- [ ] 7.4 Record the pending signal at a gate and apply it in `TaskRun.handle`'s answer to
      `RunCommand.Approve` (D7, D12; FR11). Verify: the first two scenarios of "A gate follows the
      pending signal and reads the reply".
- [ ] 7.5 Read the reply at a gate: `TaskRun.returnWithReply` admits it (rows 21 to 23) and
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
- [ ] 7.6 Reset the working counts on a reply, a bare return and an approval (D6; FR8). Verify: the
      three scenarios of "A human act resets the working counts".
- [ ] 7.7 Copy the entry reason of the current visit into `StageExecutor.Request` and render the
      briefing's entry section from it, in `adapters/.../briefing/BriefingSections` alone: the
      signal, the source, the stage it came from and the decision text (D13, D16; FR12). Verify:
      the second and third scenarios of "A stage entered by a signal is told why", and of the
      first scenario the signal, the stage `review` and the source `stage`.

## 8. Findings with a signal (cut line, see proposal "Impact")

- [ ] 8.1 Read the SARIF 2.1.0 standard for `ruleId`, `level`, `locations`, `logicalLocations` and
      `partialFingerprints`, and record in the task report the exact field paths D10 relies on. If
      a path differs from D10's wording, correct D10 through `/opsx:update` before 8.2.
- [ ] 8.2 Add `FindingFingerprint` to `D/engine` and compute it for each result of a signal's
      findings (D10; FR13). Verify: the three scenarios of "Findings travel with a signal and
      carry a fingerprint".
- [ ] 8.3 Carry the findings in the visit record and the request's entry reason, and render them
      in the briefing's entry section of task 7.7 (D13, D16; FR12). Verify: of the first
      scenario of "A stage entered by a signal is told why", that the briefing names both
      findings.

## 9. The no-progress exit (cut line)

- [ ] 9.1 Keep, per rule, the blocking fingerprints of its recent firings and refuse the third
      consecutive one (D10; FR14). Verify: the three scenarios of "The same finding three times
      parks the task".

## 10. Documentation

- [ ] 10.1 Add the glossary entries of D19 to `docs/glossary.md`. Verify: twelve headwords found
      by grep.
- [ ] 10.2 Extend `docs/adr/0024-stage-transitions-by-signal.md` with the decisions D1, D2, D6 and
      D8, and write `docs/guides/operator-guide-transitions.md`: declaring rules and side stages,
      the load errors with their fixes, the `Signal:` line, gates, limits, a rendered Mermaid graph
      of an example pipeline. Verify: the guide is linked from `docs/guides/operator-guide.md`.
- [ ] 10.3 Describe the `signal` answer in `docs/guides/adapter-author-guide.md`. Verify: the
      section names the kit case.
- [ ] 10.4 Update `README.md` lines that say a pass proceeds to the next stage. Verify:
      `grep -n "next stage" README.md` reviewed line by line in the task report.

## 11. Security check

- [ ] 11.1 Write the adversarial spec of M5: a planted file names an undeclared signal and a stage;
      a round's answer and an arbiter consult yield no transition (NFR-S1, NFR-S2). Verify: the
      spec is green and red with the schema enumeration removed.

## 12. Final gate

- [ ] 12.1 `openspec validate add-signal-transitions --strict` and
      `scripts/check-merged-specs.sh add-signal-transitions`.
- [ ] 12.2 Measure M1's load time on the reference machine and record it.
- [ ] 12.3 Take the next MINOR version of `:gnomish-plugin-api` in `gnomish-plugin-api/build.gradle`,
      run `updateApiCompatibilityBaseline`, and add the row to `gnomish-plugin-api/README.md`,
      "Versioning" (D20). Verify: `./gradlew :gnomish-plugin-api:japicmpApiGate` is green.
- [ ] 12.4 Run the kill-point matrix specs by name, then the root `./gradlew check`.
- [ ] 12.5 Recommend a commit message from the diff; do not commit.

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
- `add-stage-iteration` states what happens to the item cursor when a transition leaves an
  iterated stage (proposal NG4).
