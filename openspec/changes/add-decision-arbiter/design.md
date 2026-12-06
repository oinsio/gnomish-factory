# Design: add-decision-arbiter

## Context

Driven by FR1–FR10, NFR-S1/S2, NFR-R1/R2, NFR-C1 of this change's proposal. The
architect session (2026-08-29) validated the shape against external
research: LLM-cascade literature (worker → stronger model → human, cost
curve flattens at two AI tiers), Aider's architect/editor split (the
deciding model never writes), and LLM-judge injection results
(JudgeDeceiver: the adjudicated party authors what the adjudicator reads).
The code audit located the existing seams this design reuses.

## Decisions

**D1 — Insert the arbiter at the engine's single NeedsDecision owner.**
The consult happens inside the stage attempt loop at the one domain-side
transition that today turns `DECISION_NEEDED` into an escalation
(`StageAttemptLoop`), between recording the unburned round and returning
the escalation. A decided verdict continues the round loop instead of
returning. *Rationale:* the audit confirmed this is a genuinely single
owner; inserting at the application/park boundary instead would touch at
least five sites and restate the commit-before-ack ordering for a
non-human author. *Alternative rejected:* application-layer interception
(TakeOutcomeMapper / park machinery) — scatters the tier across take,
manual-run, and container twins, and the park machinery would need to
distinguish "parking" from "asking" states it was never designed for.

**D2 — The consult is one `decision` request of the executor contract.**
The consult is one request in role `decision` — `RoleInputs.decision(question, options)`
with the request's own question and option texts, `Policy.ReadOnly`, the request's
workspace — sent to the executor the stage's `decisions.executor` block resolves to in the
registry, through that entry's check half, as `CheckRound` sends a `verdict` request. It runs
through the one `AgentRoundRunner` path, which already runs "a `transform`, a `verdict` and a
`decision` request … through one code path" and whose `WorkingCopyCheck` refuses a `decision`
round that wrote. The engine reaches it through one new `EnginePorts` component, a
decision-round port bound at resolution; its Local Default (`process-invariants.md`) is "no
arbiter", so every existing construction site keeps compiling and behaving unchanged.
*Rationale:* the contract already defines the role end to end (`Role.DECISION`,
`RoleInputs.decision`, the `select` answer, the Claude dialect's role, the conformance kit's
`decision` case), and the main `pipeline-config` spec states "The executor, the judge and the
arbiter are one mechanism configured one way". *Alternative rejected:* an `ArbiterVoter` port
modeled on `JudgeVoter` with its own CLI adapter, an interactive console adapter and an adapter
selection beside the judge's (this design's first version). Its grounds are gone: D12 of
`extract-agent-round-runner` deleted the judge voting port and made the registry entry the one
name every record carries, and `remove-interactive-console` removed the console adapters. A
second executor path for one role would bypass the runner's working-copy check and compiled
read-only policy (NFR-S2) — a parallel implementation `manual-sync-pairs.md` forbids.

**D3 — Read-only access = the check machinery, not new mechanism.** A consult runs
under the contract's `Policy.ReadOnly`, which the dialect compiles (the Claude dialect's
read-only tool list, narrowed never widened). In container mode it reads a box the
`FreshBoxSource` (`SandboxCheckEnvironmentSource`) creates for the request at the round's
snapshot commit — the commit that carries the answer file — and disposes when the consult
ends. Host mode is exempt from the fresh environment, as a host judge check is: it reads the
host environment a judge check reads today — the gnome's working copy
(`AgentCheckBinding`, `HostCheckEnvironmentSource`) — under the same read-only policy, so
FR7 and the requirement "The arbiter reads, never writes" promise the fresh environment for
container mode only and state the host exemption. The box carries the
`judge` role stamp (ADR 0021): its lifecycle — one box per request, read-only, at an attempt's
commit, never entered again — is a judge box's, so the sweep, retention and forensics need no
new role. *Rationale:* both mechanisms exist, are spec-covered, and were built for exactly
this threat ("a poisoned round box cannot grade itself"). *Alternative rejected:* giving the
arbiter the live worktree read-only — cheaper (no box) but hands the adjudicated party's
uncommitted state to the adjudicator. *Alternative rejected:* a new `decision` box role —
one more constant across `ObjectRole`, its classifier and the sweep's role list, for a box no
different from a judge's in anything the sweep decides.

**D4 — The verdict is the contract's `select` answer: a selector, not a generator.** A
consult decides when its result is `completed` with a `select` answer whose `chosen` equals one
of the request's option texts (compared as the one briefing renderer normalises a text); its
`rationale` travels with it. Every other result except an infrastructure failure (NFR-R2) is
cannot-decide: a `completed` result with no answer or another answer kind, a `chosen` outside
the options, the malformed answer of a `decision` request (FR20 of
`extract-agent-round-runner`), a `failed/quality` result — its message or finding is the
reason. No option ids are minted: the decision record keeps the chosen text as its body and
the request it answers in `Decision.answers`, which already carries the question and options.
The decision text injected into later prompts is the request's own option text plus the
rationale, delimited as a decision record. *Rationale:* this is the highest-leverage
prompt-injection hardening available (Willison's action-selector shape; JudgeDeceiver shows
steering the adjudicator is practical) — an injected instruction in the working copy can at
worst flip a choice between two gnome-authored options, never mint new instructions. It also
makes M3 testable against the schema the executor really writes. *Alternative rejected:* a
grammar of its own, `decided(optionId, rationale, notify?) | cannotDecide(reason)` over
`{id, text}` options (this design's first version) — a second answer vocabulary beside the one
ADR 0020 (decision 4) fixed, which every dialect and program executor would have to learn.
*Alternative rejected:* free-form arbiter guidance — converts the arbiter into an unaudited
instruction channel into future prompts, defeating the law freeze from the side.

**D5 — decision-rules.md joins the pipeline law freeze.** One more entry
in the frozen-law set read at invocation start from the factory clone,
with the same resume semantics (a human edit + resume re-freezes).
*Rationale:* the freeze mechanism's anti-reward-hacking property is
already argued and tested; rules the gnome could edit mid-task would be
no rules. *Alternative rejected:* reading rules from the task branch —
would let the plan stage (a gnome) author its own decision policy.

**D6 — Only a valid decision request is eligible for a consult.** The gnome's
request is the contract's `decision-request` answer — a question and at least two option
texts, refused below two (`Answer.DecisionRequest`) — read by the one answer read
(`agent-executor`, "Decision request is the answer file"). This change adds no field and no
parse of its own: a request that is not a valid answer is the `failed/quality` result with one
finding naming the validation error that FR20 of `extract-agent-round-runner` makes of it — an
attempt burned like any quality failure, never a consult and never a question for a human.
Only a `DecisionNeeded` stop built from a valid request reaches the consult. *Rationale:* the
selector (D4) is only as strong as the option list, and the contract already guarantees the
list; without a gate, gnomes learn to launder hard work into vague decision requests
(forced-deferral pattern). The gate is decided with NG13 of `extract-agent-round-runner` (a
request with fewer than two options stays refused); this change tightens nothing further and
relaxes nothing. *Alternative rejected:* a tolerant parse that turns an invalid file into a raw
question for the human path (this design's first version) — the main spec promises "no reader
SHALL turn content that is not a valid answer into a decision request". *Alternative
rejected:* a required `whyBlocked` field — it widens `executor-answer.schema.json` for every
executor and the kit, while the question text already carries the gnome's reasoning and the
selector does not read it.

**D7 — Extend the one decision builder; the append keeps its one port.** A decision is
built only by `DecisionBuilder` (today `DecisionBuilder.answering`, whose two callers are
`ResumeDecisionCommit.decisionFor` and `EscalationResume.appendDecision`; `DecisionOwnerSpec`
keeps it the only builder). It gains the arbiter's authoring — author = the consult
executor's registry name, scope, supersedes — and one entry point for a consult's verdict, the
third caller. The author is the registry name the stage's `decisions.executor` block
resolves to through `DescribedExecutors` (D12 of `extract-agent-round-runner`), so a record
reads `claude@built-in` beside `tracker`; never the word `arbiter`, which the glossary keeps a
render label, and a report that prints "arbiter" derives it from the participant's role
`decision`, not from the author field. The append stays `TaskRepository.appendDecision`, with its three callers
(`TakeResumeRunner`, `TakeContainerResumeRunner`, `EscalationResume`) plus the engine's consult
path through the decision-round port of D2. *Rationale:* the owner exists; a second recorder
beside it would be the second owner this decision exists to prevent. *Alternative rejected:* a
new `DecisionRecorder` that "four construction sites" and "two list-size-diff detection sites"
delegate to (this design's first version) — written before `extract-agent-round-runner` landed
the builder; today two builder callers exist, no operator dialog exists
(`remove-interactive-console`), and no size diff exists (`EscalationResume` takes the last
decision).

**D8 — Scope and supersede are additive record fields.** Decision records
gain `scope` (item/stage/task; default task) and `supersedes` (optional
reference), additively under the v1 wire contract (absent = today's
semantics). Prompt rendering filters to in-scope records. *Rationale:*
unbounded decision accumulation blows the context budget and stale
decisions mislead; ADR-style supersede-with-attribution is the canonical
answer. *Alternative rejected:* pruning old decisions — destroys the
audit trail the whole tier depends on.

**D9 — Every arbiter decision is announced by a tracker note.** Each decided
consult posts one attributed note through `Tracker.postNote` (decision, author, scope,
rationale, and the decision commit that recorded it); work does not block. Veto = the human
parks and supersedes through the normal escalation flow — no new tracker states. The per-verdict
`notify` flag of this design's first version is dropped: the contract's `select` answer has no
carrier for it (D4), and announcing every arbiter decision keeps G4 — the human's veto over any
arbiter decision — without one. *Rationale:* no inbound HTTP exists and none is wanted; the note
is the general-purpose correspondence operation of the port. *Alternative rejected:* a
`notify` field in the `select` answer — a MODIFIED `wire-contract` requirement and a schema
change for every executor, to let the adjudicator decide whether the human hears of its own
decision. *Alternative rejected:* `notify` as a rules-file property — moves the choice to the
rule author but needs a rule grammar the engine reads, for less visibility than announcing all.
*Alternative rejected:* a new tracker status for "advisory pending" — multiplies the tracker
shape set for a state that blocks nothing.

**D10 — Arbiter usage is a `decision` participant of the round.** The
arbiter's consult reports usage in the shape `define-executor-contract` owns
(D14 there): one participant entry with role `decision`, the arbiter's
executor name, provenance, per-model tokens and optional cost, folded into
the task's usage snapshot by the one fold (D15 there). This change adds no
usage field, no DTO, no totals rule and no renderer: `ExecutorRole.DECISION`
keys the entry and `UsageMarkdownRenderer` already labels it
`decision (arbiter)`; the runner emits the entry for every role. *Rationale:* the
usage accounting this change once carried (a shared wire vocabulary and an
`arbiterUsage` slot with executor-only totals) was withdrawn on 2026-10-10:
the contract change makes every executor invocation a participant, so a
role-named slot would be a second shape. *Alternative rejected:* keeping
`arbiterUsage` as an additive slot — the fourth role-named field and the
fourth DTO tree, which the contract change removes.

**D12 — Crash consistency of the consult.** Driven by NFR-R1, per
`crash-consistency.md`. The durable steps, in order:

| # | Step | Durable? | Shape a pickup sees after a kill here | Recovery owner |
|---|------|----------|----------------------------------------|----------------|
| 1 | The round's snapshot commit carrying the decision request | yes | `InProgress` with the pending decision request the `agent-executor` scenario "Pending decision survives factory death" finds | the resume path that today escalates it: it consults first when the stage has an arbiter and budget, else escalates (roll forward) — the scenario is MODIFIED in this change's `agent-executor` delta |
| 2 | The consult | no | as after step 1 | as after step 1: re-consult, one more consult paid |
| 3 | The decision commit: the decision (author, scope, chosen text, rationale, the request it answers), the stage's attempt-counter reset and its consult count, together | yes | `Answered` — a decision appended and the attempt counter reset, so no round of the stage is recorded (`BranchShapeClassifier.resumable`) | resume, as for a human decision (roll forward) |
| 4 | The tracker note of D9 | external | as after step 3 | the pickup of an `Answered` tip whose last decision an arbiter authored re-posts the note before step 5 |
| 5 | The next round | — | — | — |

- Step 3 lands the decision and the consult count in one commit (item 4): a count without its
  decision would spend budget on a verdict nobody acts on.
- Step 3 is a human decision commit's shape: it resets the stage's attempt counter with the
  decision, as the stage-engine scenario "Decision and reset are inseparable" requires of a
  human decision, so the tip classifies as `Answered` — `InProgress` holds whenever a round of
  the stage is recorded, and its resume would find the answered request again. The consult
  count is a separate per-stage field and is not reset, so `maxDecisions` still bounds the
  resets. *Alternative rejected:* keeping the attempt counter — the window then freezes an
  `InProgress` tip whose latest round still carries an answered request, a state no shape of
  the `task-branch-contract` capability names; naming it would need a new shape and a
  round-token identity on the decision record, for no gain over the human path's reset.
- The note (item 7): the intent is the decision commit; the effect is the note; the tracker
  port has no read of notes to probe, so the re-drive is at-least-once, and a duplicate names
  the same decision commit, so a reader sees it is one decision. No round runs before the note
  is attempted, so G4's "visible before the task completes" holds.
- NFR-C1 promises at most one *recorded* consult per request: a kill in window 1–2 re-pays
  one unrecorded consult, the Risks row below. Recovery on a committed decision consults nothing (NFR-R1).
- Kill-point specs (task 4.4): a kill after each of steps 1, 3 and 4, the pickup, the shape,
  the convergence, and a second recovery pass that changes nothing.

## Single-owner mechanisms (mandatory)

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `DecisionBuilder` (D7) | `Decision` | nothing (domain) | `ResumeDecisionCommit`, `EscalationResume`, the consult's verdict mapping | `new Decision(` outside the builder and the branch document's reader (`TaskDecisionMapper`); none survives | `DecisionOwnerSpec`, extended to the consult's entry point |
| `TaskRepository.appendDecision` | the appended `Decision` on the branch | the task branch | `TakeResumeRunner`, `TakeContainerResumeRunner`, `EscalationResume`, the consult path | none exists; no second append path is added | the port's signature (the only decision write of both media) |
| The decision-rules entry of `PipelineLaw` (D5) | the frozen rules content, keyed by the `rulesFile` ref | the factory-owned clone at invocation start | the consult's prompt builder | a working-copy read of the rules file; none added | `LawContentBoundarySpec` (its list of readers of the frozen law as text gains the consult's prompt builder; any other reader is a finding) |
| The engine's NeedsDecision transition (D1) | the `DecisionNeeded` stop | a valid decision request (D6) | the consult, then the escalation | none | the domain's exhaustive switch over the stop |
| The decision-round port (D2) | the consult's mapped result (decided / cannot-decide) | the registry-resolved executor's check half | the NeedsDecision transition | none; no arbiter adapter beside the runner is built | the `EnginePorts` component type; the runner's one code path |

## Sync surfaces (mandatory)

**D11 — Sync surfaces.** This change touches these declared pairs, and the
mirrored edits are in scope:

- `GitTaskRepository` ↔ `GitObjectsTaskRepository` — both already carry the
  `Kept in sync with` marker; its sentence is extended with "decision records
  carry author, scope and supersedes identically", and the delta scenario
  "Both media write identical records" pins it.
- The registry's decision-file row (`DecisionFileTransport` ↔
  `BranchDecisionFile`): this change adds no request field (D6), so neither end
  changes. The row names a host end with no source file left
  (`DecisionFileTransport`); task 5.2 corrects the row to the class that holds
  the host end today, or retires it if none does — a name correction, no
  invariant changes.
- `TakeResumeRunner` ↔ `TakeContainerResumeRunner` — untouched: both keep
  appending the decision `ResumeDecisionCommit` builds; the consult is a
  mid-run append on neither twin.

New parallel implementations: none — the consult is a request through the one
runner (D2), and D7 extends the one builder. No new pair is declared.

## Risks / Trade-offs

- Arbiter answers are stochastic; a re-consult after a crash may differ →
  bounded by NFR-R1: a committed verdict is never re-consulted, and no
  verdict is acted on before it is durable; a kill before the decision
  commit re-pays one consult (D12).
- The consult adds latency and cost to decision rounds → bounded by
  `maxDecisions` (engine wall) and at most one recorded consult per request (NFR-C1, D12).
- A decided consult resets the stage's attempt counter, as a human decision does (D12), so a
  stage can spend more attempts than its limit → bounded: at most `maxDecisions` resets per
  stage, each one decision the human may veto (D9).
- An arbiter decision is announced to the tracker every time (D9), more
  notes than a per-verdict flag would post → accepted: each note is one
  decision the human may veto, and the cap bounds their number.
- Taking the usage shape from `define-executor-contract` (D10) sequences this
  change after it → accepted: the alternative knowingly creates a fourth
  role-named usage slot and a fourth copy of a hand-synced vocabulary.
