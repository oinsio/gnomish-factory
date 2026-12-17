# Tasks: model-task-run-aggregate

Traceability: FR/NFR/M IDs from `proposal.md`; decisions D1 to D14 from `design.md`.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the four deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, and
`pitestVerifyAllKilled -PpitScope=<the task's classes>`; the root `check` runs once, in group 9.

Path prefixes: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`.

## 1. The record of the decision and the language

- [ ] 1.1 Write `docs/adr/0024-stage-transitions-by-signal.md` (D14): the decision that pipelines
      stop being forward-only, the evidence (49 escalations on seven task branches, 27 of 32
      questions caused by a wrong plan), the six causes found in the code, the two-change order.
      Verify: the file exists and `design.md` cites it by path.
- [ ] 1.2 Add the glossary entries of D10 to `docs/glossary.md` and correct Round and Attempt
      (FR10). Verify: `grep -n "Stage visit\|Visit opening\|Task run\|Checkpoint\|Position" docs/glossary.md`
      shows five headwords, and the Round entry carries a `*Legacy:*` part naming `AttemptRecord`,
      `AttemptKey.attempt` and the `attempts` field.

## 2. Characterise today's behaviour before changing it

- [ ] 2.1 Write `TaskRunStateTableSpec` in `:domain` with one feature per row of the state table
      in `design.md`, asserting position, attempt counter, round list and outcome as the code
      produces them today (NFR-R1). Verify: fourteen features green on the unchanged code.
- [ ] 2.2 Record what `TaskOutcome.Completed.finalState()` holds after the last stage passes
      (`D/engine/Engine.java:116-118` calls `advanceTo(PipelineEnd)`), as a feature of the same
      spec. Verify: the feature is green on the unchanged code.
- [ ] 2.3 Write three characterisation features for "does this escalation ask a human":
      `A/take/TakeOutcomeMapper.java:100-105`, `A/TakeLoadedBranchRoutes.java:176-181`,
      `A/EscalationResume.java:71-83`, one row per `EscalationKind`. Verify: green on the
      unchanged code. If the three disagree for any kind, stop and report it under
      `.claude/rules/spec-mismatch.md`; do not start group 8.

## 3. The stage visit in the domain

- [ ] 3.1 Add the visit value (number, opening) and the five opening words to `:domain`, and the
      current visit to `TaskState`; `AttemptRecord` gains its visit number, stamped by `TaskState`
      when it records a round (D1, D2; FR1, FR2). Verify: `TaskStateVisitSpec` covers each row of
      the state table that opens a visit and each that does not.
- [ ] 3.2 Replace the `PASSED` test of `TaskState.startOfStage` (`D/engine/TaskState.java:165-172`)
      with the filter "rounds whose visit number is the state's" (D2; FR3). Consumer: `Engine.resumedFrom`
      (`D/engine/Engine.java:69`). Verify: `TaskStateVisitSpec` and group 2's spec green.

## 4. The wire form

- [ ] 4.1 Add `visit` to `StateJsonDto` and to `StateAttemptDto` (`G/state/`), omitted when absent,
      and map both in `StateJsonMapper` (D3; FR1, FR2). Verify: the scenarios of "The state file
      records the stage visit" and "A round record names its visit", `StateVisitWireSpec`
      round-tripping every opening word from `values()`.
- [ ] 4.2 Implement the legacy read in `StateJsonMapper` alone: no `visit` gives number 0 and the
      opening `unrecorded`, and the old `PASSED` rule stamps the closed visit's rounds (D3; FR4,
      NFR-R2). Verify: the three scenarios of "A state file without a visit record reads as
      before", on state files copied from the branch of task 149 into the test resources.
- [ ] 4.3 Declare the position-token pair (D11): a row in `docs/sync-pair-registry.md` for the
      state mapper and `application/.../status/json/StatusReportJsonMapper` with `PositionDto`,
      `Kept in sync with` markers at both ends, and `StatusPositionWireSpec` beside
      `StatePositionWireSpec`. Verify: both specs green; `grep -rn "Kept in sync with" */src/main`
      shows the two new markers.

## 5. Readers of the visit

- [ ] 5.1 Carry the opening in `BranchTipFacts` and read it in `BranchShapeClassifier.resumable`
      (`D/branch/BranchShapeClassifier.java:164-168`); the legacy arm lives in
      `G/BranchTipFactsReader` alone (D4; FR3, FR4). Verify: the four scenarios of "A resumable
      shape is judged from the recorded visit opening".
- [ ] 5.2 Add the query "a decision opened this visit and no round ran" to `TaskState` and use it
      in `A/take/TrackerAdvisoryNote.java:101-107` (D4; FR3).
      Verify: the two scenarios of "The advisory note is posted again only for a visit a decision
      opened".
- [ ] 5.3 Add `VisitRecordBoundarySpec` to `:bootstrap` (D12): it fails on
      `getLast().result() ==` / `!= AttemptRecord.Result.PASSED` and on `attempts().isEmpty()`
      beside `decisions()` in production sources outside the two exemptions, and asserts it reached
      both. Sweep: `grep -rn "attempts().isEmpty()\|getLast().result()" --include=*.java */src/main`;
      list every hit and its fate in the task report. Display-only readers
      (`status/OutcomeLines.java:41`, `status/StatusTextRenderer.java:132`) are listed in the spec
      with that reason.

## 6. One chooser of a position, named transitions, one exhaustion rule

- [ ] 6.1 Give `Advancement` the start position and route the nine consumers of D12's second row
      through it; remove `TaskState.atStageStart(String)`. Mirrored edit: `A/TakeFreshClaim.java:70-71`
      and `A/TakeContainerFreshClaim.java:58-59,109` in this task (D5, D11; FR8). Sweep:
      `grep -rn "stages().getFirst()" --include=*.java */src/main`, expected one hit, in
      `Advancement`. Verify: the two scenarios of "A task starts at one position".
- [ ] 6.2 Make the pass transition of `TaskState` take the stage and the definition and ask
      `Advancement`; `StageAttemptLoop.java:153` passes no position (D6; FR5, FR6). Verify:
      `TaskRunStateTableSpec` rows 2 to 4.
- [ ] 6.3 Delete the `Advancement.nextStage` call at `D/engine/Engine.java:113` and continue from
      the recorded position; replace `advanceTo(PipelineEnd)` at `:118` so that the final state
      equals what task 2.2 recorded (D5, D6; FR5). Write `RecordedPositionIdentitySpec` on a real
      bare origin. Sweep: `grep -rn "advanceTo(\|Advancement.nextStage(" --include=*.java */src/main`,
      expected no hit outside `Advancement`. Verify: both scenarios of "A run continues from the
      position the pass recorded".
- [ ] 6.4 Replace `resetAttempts()` with the decision and resume transitions, and the body of
      `approveGate` with the approval transition (D6; FR6). Callers, all in this task:
      `D/engine/DecisionTransition.java:161`; `A/TakeDecisionResume.java:80,83,113,151`;
      `A/EscalationResume.java:84`; `A/CheckpointApproval.java:48`. At `A/TakeDecisionResume.java:113`
      only the escalated arm calls the resume transition; the non-escalated arm (an abort retried, a
      legacy pause past its stage) calls no visit-opening transition and keeps the state as recorded
      (row 14). Sweep: `grep -rn "resetAttempts(" --include=*.java */src/main`, expected empty. Verify:
      `TaskRunStateTableSpec` rows 7, 9, 10, 11, 14, the scenarios of group 4 that name those commits,
      and the scenario "A retried abort opens no visit".
- [ ] 6.5 Add the exhaustion query to `TaskState` and call it from `D/engine/EnginePreflight.java:107-108`
      and `D/engine/StageAttemptLoop.java:188` (D7; FR7). Verify: the scenario of "Attempt
      exhaustion has one rule on entry and after a round".
- [ ] 6.6 Add `PositionOwnerBoundarySpec` to `:bootstrap` (D12): `new Position.` only in
      `Advancement`, `TaskState` and the state mapper; `stages().getFirst()` only in `Advancement`;
      no comparison of `attemptsUsed()` outside `TaskState`. Verify: the spec is green and asserts
      it reached every allowlisted file.

## 7. The recorded outcome in the domain (cut line, see proposal "Impact")

- [ ] 7.1 Move `RecordedOutcome` from `A/port/git/` to `D/engine/` with no change of shape, and
      update the twenty production and twenty-nine test files that import it; both task
      repositories change by import only (D8, D11; FR9). Verify:
      `./gradlew compileJava compileTestGroovy` and `grep -rn "app.port.git.RecordedOutcome" .`
      empty.

## 8. One rule for "asks a human" (cut line)

- [ ] 8.1 Add the rule to `EscalationKind` and call it from the three sites of task 2.3 (D8; FR9).
      Verify: the three characterisation features still green; `EscalationKindOwnerSpec` extended
      to ban a switch over escalation kinds that returns a park reason outside the enum.

## 9. Final gate

- [ ] 9.1 Run the success metrics M1 to M5 of `proposal.md` as greps and record the output in the
      task report.
- [ ] 9.2 Confirm NFR-O1: run `gnomish status` and `gnomish usage` specs that render recorded
      fixture branches; no expected output changed in this change's diff
      (`git diff main --stat -- '*Renderer*Spec*'` lists no fixture edit).
- [ ] 9.3 `openspec validate model-task-run-aggregate --strict` and
      `scripts/check-merged-specs.sh model-task-run-aggregate`.
- [ ] 9.4 Run the kill-point matrix specs by name, then the root `./gradlew check` (NFR-R1, M6).
- [ ] 9.5 Recommend a commit message from the diff; do not commit.

## Operator follow-up

None. This change edits no file under `.claude/` or `.gnomish/`.
