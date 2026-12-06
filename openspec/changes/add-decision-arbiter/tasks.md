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
- [ ] 4.3 Consult infrastructure failures: retry policy, no attempt
      burned, persistent → human park "cannot consult" (NFR-R2)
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
