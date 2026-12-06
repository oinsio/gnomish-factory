# Design: add-decision-arbiter

## Context

Driven by FR1–FR12, NFR-S1/S2, NFR-R1/R2, NFR-O2, NFR-C1 of this change's proposal. D13 and
D14 were added during implementation (2026-12-06, on the escalation of task 4.3) and are
reviewed before tasks 4.3a–4.3e run (`design-decisions.md`, "A decision added during
implementation is reviewed before its task runs"). The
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

**D13 — The component that observes an infrastructure failure names its reason.** Driven by
FR11. Task 4.3 found that NFR-R2's "retried" had no owner, and the audit that followed found
the cause one level down: `failed/infrastructure` is one class with a free-text reason, so no
reader can tell a box that did not start from a judge that answered nonsense. The contract
gains a closed vocabulary, `InfrastructureReason`, beside `FailureClass` in
`:executor-contract`, and `ExecutorResult` gains one optional component for it:

```java
// today (executor-contract)
record ExecutorResult(Status status, @Nullable FailureClass failureClass, @Nullable PendingKey pendingKey,
        @Nullable UntrustedText reason, @Nullable JsonNode answer, Usage usage, List<Denial> denials,
        @Nullable Long pollAfterMillis, @Nullable PendingState pendingState, @Nullable UntrustedText details)
// today (adapters/agent, ProgramFailures) — the funnel of the agent module's producers
static ExecutorResult infrastructure(Subject subject, String executor, String cause, UntrustedText stderrTail)
static ExecutorResult discarded(Subject subject, String executor, String cause, ExecutorResult discarded)
```

The new component is `@Nullable InfrastructureReason infrastructureReason`, on the wire the
optional field `infrastructureReason` of `executor-result.schema.json`. An unknown token reads
as absent, as `PendingState`'s does. On a result that is not `failed/infrastructure` the field
is ignored — unlike a misplaced `pendingState`, which refuses the result (`ResultReading`):
a pending state changes how a timeout is judged, a reason decides nothing outside its class.
Both `ProgramFailures` methods gain a required `InfrastructureReason` parameter. The record's
constructors keep accepting no reason: a result read from an executor's file may carry none.

| Reason | What was observed | Producers today (the consumer list of task 4.3b) |
|--------|-------------------|--------------------------------------------------|
| `environment` | the container runtime could not create the box of a check or consult request, or the box's guard was not running around the request | the materialize arm of `AgentCheckBinding.inBox` and `ProgramCheckBinding.inBox`, and the `CheckEnvironmentUnavailableException` arm of `ShellCommandCheckRunner` (through `ShellOutcome.Unanswerable`) — in all three a failed self-check and a failed law seal excluded; `GuardedExecutor` before the request, and after it when the discarded answer was not `pending` |
| `no-result` | the request ended with no result the factory could read or verify | an exit without a result, an interrupted round and a CLI that did not start (`AgentRound` through `RoundJudgement.failure`); `ProgramResultRead.FailureContext.failure` and the refused-start and interrupted arms of `ProgramSpawn`; `AnswerOutcome.refused`; `ResultReading` (unknown status token); the interrupted, not-started and exit-126/127 arms of `CommandRoundReport`; the failed-start and interrupted arms of `ShellOutcome`; `FilesExistExecutor`, `DiffScopeExecutor`, `HttpResults`, `ScmStatusResults`, `GithubActionsResults`; `WorkingCopyRefusal.before` and `.unverified`; `GuardedExecutor` after a request whose discarded answer was `pending` |
| `deadline` | a time bound the factory enforces ended the run | an expired bound and the post-exit bound in `AgentRound`; the timed-out arm of `CommandRoundReport`; the expired bound in `ProgramSpawn` |
| `refused` | a rule, or a failed protection check, that a repeat would meet again or a human must inspect | a failed self-check (its box is kept for inspection) and a failed law seal, in a box and on the host alike; the wrong-workspace arm of `AgentCheckBinding.refused`; `IsolationArgv.refusal`; `AgentRoundRunner.poll`; `ProgramExecutor.refused`; `RecordedKeyAdoption`; `WorkingCopyRefusal.changed`; `JudgeCriteriaPreflight`; `VerdictInput`; `ShellExecutor` (wrong role, settings, poll); `PinCheck.unverifiable`; `CommandRoundReport.refused` |

The table is the map of 2026-12-06 (a grep of `FailureClass.INFRASTRUCTURE` over every
`src/main`, reviewed the same day); task 4.3b visits every construction and a site the table
missed is added to it. `environment` is the only reason anything acts on (D14), so its
producer list is closed and factory-only: a site in doubt takes one of the other three, and
`ResultReading` reads an `environment` written in an executor's result file as no reason. It
is named only around a box: on the host no guard exists and no box is created, so no host
request is ever retried. `SandboxCheckEnvironmentSource.materialized` wraps a failed
self-check, a runtime refusal and a failed law seal in one exception today; task 4.3b makes
the three tellable apart, since only the second is `environment`.

The reason does not become a field in `:domain`: the engine's `FailureClass.INFRASTRUCTURE`
already burns no attempt and escalates, and the engine "never retries a port call". It reaches
the reports as text: `ProgramResultMapping` and `ConsultResultMapping`, the two mappings from
a contract result to the engine's, open the mapped failure's reason with the token when the
result carries one ("environment: …"). A cannot-consult that never had a result — the two
refusals of `ConsultRound` before the binding and the catch in `DecisionTransition.consult` —
names its cause in words, as today, and no token.

*Rationale:* the caller cannot classify — it sees a string. The callee can: gRPC's server
pushback, the `x-should-retry` header of the Anthropic API and GitLab CI's `retry:when`
vocabulary all put the decision "may this be repeated" with the side that saw the failure.
*Alternative zero:* no vocabulary — every reader keeps guessing from a string; D14 would then
have to retry every infrastructure failure, a malformed verdict and a refused request
included, or match on reason text. *Alternative rejected:* a boolean `retryable` — it encodes
one consumer's policy in the producer, and the next consumer (`add-subscription-limit-gate`,
which needs "the provider is down") would add a second boolean. *Alternative rejected:* a
split of `FailureClass` (`infrastructure-env`, …) — `FailureClass` is mirrored in `:domain` as
a declared pair and decides attempt accounting; the reason changes none of that.
*Alternative rejected:* trusting `environment` from an external executor's file — the one
ground for a retry is that the factory itself saw its own box fail.

**D14 — One owner issues a request again, above the binding.** Driven by FR12, NFR-R2, NFR-O2.
One component in `:bootstrap`'s `app` package, `InfrastructureRetry`, holds the policy and the
loop. It is handed one request as a role interface it owns, `IssuedRequest` — "bind a box,
`start`, release it", returning the contract's `ExecutorResult`, and naming its executor and
role for the log — and calls it up to three times: again only while the result is
`failed/infrastructure` with the reason `environment`, after waits of 2 s and then 10 s on
the `TimeEquipment` it is built with. It returns the last result with the usage and denials
of every earlier try added; when it retried, the returned failure's reason reads
"`<token>`, after `<n>` tries: `<the last try's reason>`", so the report names the count
(NFR-O2). A result issued once is returned unchanged. Each retry writes one operator line at
INFO through a new `OperatorEvent`: executor, role, reason, the try's number and the wait as
arguments, task and stage from the MDC the run already sets.

The signatures it meets, as they stand on 2026-12-06 (all in `:bootstrap`'s `app` package
unless named otherwise):

```java
CheckDispatch(ExecutorRegistry registry, PinCheck pins, VerdictInput input)
StageExecutor CheckDispatch.bind(VerifyCheck.Executor check, CheckRef ref, Workspace workspace, StageDefinition stage)
CheckRound(Executor bound, @Nullable PendingAdoption adoption, VerifyCheck.Executor check,
        Runnable release, VerdictInput input, ProtectedChanges protectedChanges)
CheckRound(Executor bound, @Nullable PendingAdoption adoption, VerifyCheck.Executor check)   // specs only
ConsultRound(ExecutorRegistry registry, DecisionPromptBuilder prompts, DescribedExecutors described,
        @Nullable TaskRepository decisions)
BoundCheck RegistryEntry.bound(VerifyCheck.Executor judged, CheckRef ref, Workspace workspace, StageDefinition stage)
BoundCheck RegistryEntry.consulted(Workspace workspace)
record BoundCheck(Executor executor, @Nullable PendingAdoption adoption, Runnable release)   // :application
TaskState recordUnburnedRound(AttemptRecord round, ExecutorVersions ran)    // :domain
TaskState recordConsultedRound(AttemptRecord round, ExecutorVersions ran)   // :domain, consultsUsed + 1
```

`CheckDispatch` and `ConsultRound` each gain the `InfrastructureRetry` as a constructor
collaborator (a field, `process-invariants.md`). Its two consumers are the two places that
already run "bind, start, release" as one unit:

- the check start path — `CheckDispatch.bind` (`registry.resolve(name).bound(check, ref,
  workspace, stage)`) with `CheckRound.run(request, null)`. Today the binding is taken once in
  `CheckDispatch` and released in `CheckRound`'s `finally`; task 4.3c moves the binding into
  the unit the round issues, so a retry binds a new box. A second binding is possible:
  `BoxNameCell.mint` names each materialized box anew, `PinCheck.guarding` holds no state and
  the engine writes no pending record at `start`. A round with a pending turn (an adoption or
  a poll) is issued once, outside the owner (NG7).
- `ConsultRound.consult` — `registry.resolve(name).consulted(round.workspace())`,
  `bound.executor().start(consult)`, `finally bound.release().run()`.

A stage round is not a consumer (NG5). `ExecutorDispatch` keeps issuing it once.

Limits of the loop, each a scenario or a line of task 4.3c:

- **A `start` that answered `pending` is never issued again.** `ProgramExecutor.start`
  registers the key before `GuardedExecutor` probes the guard; a discarded `pending` would
  otherwise launch a second external run and orphan the first. `GuardedExecutor` names such a
  discard `no-result` (D13).
- **A throw is not retried.** The bindings turn a box that could not be created into a result;
  what still throws (a `RuntimeDiskRefusedException`, a wiring defect) propagates through the
  owner unchanged, and each try's release runs in its own `finally`.
- **An interrupt during a wait** restores the interrupt flag and returns the last result with
  no further try.

*Why above the binding:* a check's box is created by the binding (`AgentCheckBinding`,
`ProgramCheckBinding`, `SandboxCheckEnvironmentSource`), not by the request. A retry inside the
bound executor would run in the box whose guard just died. *Why only `environment`:* it is
the one reason under which the factory itself saw its box fail and a new box changes the
input. `no-result` may hide a provider outage the agent CLI has already retried (its
documentation states up to ten transport retries; the factory configures none and the claim
is not checked in code); `deadline` already spent the whole bound; `refused` repeats by
definition (NG6). *Why two retries, count-only:* retries live at one layer and stay small
(AWS Builders' Library; the Google SRE book's retry budget); a wall-clock window would need a
second clock beside the request's own bounds.

Crash consistency: the retry adds no durable step. A kill during a wait or a try is a kill
during the request — for a check the round's snapshot commit with no check result, for a
consult window 2 of D12. Lock scope: the owner holds no lock; a try releases its box before
the next binding, and a request's box is its own (`SandboxCheckEnvironmentSource`).

A consult that still ends in an infrastructure failure is `ConsultOutcome.CannotConsult`
(`ConsultResultMapping`). `DecisionTransition.route` records it with `recordUnburnedRound` —
the consult's participant entry still attached — instead of `recordConsultedRound`, so it
spends no `maxDecisions` (NFR-R2). No loop opens: every cannot-consult parks for the human,
and a return without an answer restates the question without a consult (`TakeDecisionResume`).

*Alternative zero:* no retry — an infrastructure failure parks and a human returns the task.
That is the behaviour of the code today, and it is kept for every reason but one (NG5, NG6).
It is rejected for `environment` because the remainder is a park per transient box failure,
hours of wall-clock for a fault a second box removes in seconds — the cost this change
exists to cut; for a consult the park is worse still, since the return does not consult
again. *Alternative rejected:* the retry inside `ConsultRound`, on an owner extracted from
`GitInfrastructureRetry` (the implementer's option (a)) — a consult-only retry beside a check
path with the same failure is a second implementation the rule of two forbids; it would retry
every infrastructure failure, a deadline and a provider outage included, as one more layer
above the CLI's own; and git's backoff (0.5 s, 1 s, for a lock) is not a box's. *Alternative
rejected:* the retry in `DecisionTransition` (option (b)) — the engine "holds no shared
mutable state and never retries a port call"; the purity that makes a run reproducible is
worth more than the saved class. *Alternative rejected:* a decorator over the bound
`Executor`, beside `GuardedExecutor` — it sits below the binding and repeats in the failed
box. *Alternative rejected:* amending NFR-R2 to "no retry" (option (c)) alone — honest for the
consult, but it leaves the same false promise in the main specs; they are rewritten here
either way, and with D13 in place the `environment` retry costs one class.

What D14 withdraws from the main specs, each premise verified in code (`spec-mismatch.md`) —
no production component issues an executor request twice (grep of `.start(` and of
`retry|resilience4j` over `adapters/agent`, `adapters`, `bootstrap` and `application`
`src/main`, 2026-12-06):

- "Malformed judge verdict burns no attempt" promised "the check is retried". Its linked
  `StageAttemptLoopSpec` asserts an escalation and one request. The delta states the
  escalation; repeating a paid judge run on the same input is what NG6 defers.
- "Guard crash burns no attempt" promised "the guard is restarted before retry" for a stage
  round. No retry of the round exists (NG5): the task escalates, and the stopped guard is
  restarted when its box is next used (`EgressGuard`, `EnvironmentSelfCheck`).
- "Fresh judge environment is self-checked too" promised "retried per existing policy". A
  failed self-check is a protection that did not hold; its box is kept for inspection, and
  three tries would keep three. It is `refused` and issued once.
- "One failure-class mapping" and "Check infrastructure failure burns no attempt"
  (`stage-engine`) said "after the engine's existing retries"; the engine has none and keeps
  none.

Verified unaffected: `tracker-take` and `task-branch-contract` ("retries under the existing
policy" — git's, owned by `GitInfrastructureRetry`); `github-external-check` ("retried
without consuming a stage attempt" — the HTTP client's Resilience4j retries inside the
executor); `stage-engine` "the executor port throws after its own retries" (the port's).

## Single-owner mechanisms (mandatory)

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `DecisionBuilder` (D7) | `Decision` | nothing (domain) | `ResumeDecisionCommit`, `EscalationResume`, the consult's verdict mapping | `new Decision(` outside the builder and the branch document's reader (`TaskDecisionMapper`); none survives | `DecisionOwnerSpec`, extended to the consult's entry point |
| `TaskRepository.appendDecision` | the appended `Decision` on the branch | the task branch | `TakeResumeRunner`, `TakeContainerResumeRunner`, `EscalationResume`, the consult path | none exists; no second append path is added | the port's signature (the only decision write of both media) |
| The decision-rules entry of `PipelineLaw` (D5) | the frozen rules content, keyed by the `rulesFile` ref | the factory-owned clone at invocation start | the consult's prompt builder | a working-copy read of the rules file; none added | `LawContentBoundarySpec` (its list of readers of the frozen law as text gains the consult's prompt builder; any other reader is a finding) |
| The engine's NeedsDecision transition (D1) | the `DecisionNeeded` stop | a valid decision request (D6) | the consult, then the escalation | none | the domain's exhaustive switch over the stop |
| `InfrastructureReason` (D13) | the reason of a `failed/infrastructure` result (the contract enum and its wire tokens) | the failure, at the component that observed it | `InfrastructureRetry` (D14); `ProgramResultMapping` and `ConsultResultMapping`, which open the mapped reason text with the token | a `failed/infrastructure` result built with no reason; the free-text cause as the only signal | the required parameter of `ProgramFailures.infrastructure` and `.discarded`; `InfrastructureReasonOwnerSpec` in `:bootstrap` (the production files that spell `FailureClass.INFRASTRUCTURE` are an allowlist, each asserted reached and each passing a reason, with the readers of an executor's own file — `ResultReading`, the record's constructors — listed as the stated exception; `InfrastructureReason.ENVIRONMENT` is spelled only in the files D13's table names); `WireVocabularyRoundTripSpec` over `values()` with the unknown-token arm |
| `InfrastructureRetry` (D14) | the result of a request after its retries | an `IssuedRequest` (bind, start, release) and the `TimeEquipment` | `CheckRound`'s start path, `ConsultRound` | none exists in code — the sweep of task 4.3c greps `Resilience4j`, `Retry`, `retry` over `adapters/agent`, `bootstrap/src/main/.../app` and `application` and shows no executor request issued twice; the words "retried per existing policy" leave four main-spec requirements | `ExecutorReissueOwnerSpec` in `:bootstrap`: the production files that spell `.start(` on an `Executor` are exactly an allowlist (`ConsultRound`, `ConformanceKit`, `GuardedExecutor`, `PendingTurnRun`, `PinCheckedExecutor` today), each asserted reached, and `IssuedRequest` is invoked in `InfrastructureRetry` only; identity spec `InfrastructureRetryFlowSpec` — a check in a real box whose guard is killed once passes on the second box |
| `Usage.plus` (D14) | the sum of two contract usages (per-model tokens and wall time added, tools appended; `absent` is the identity, otherwise the weaker provenance of the two is kept) | two `Usage` values | `InfrastructureRetry` | none — no addition of two `Usage` values exists | the method's own spec; the engine's participant fold is a different operation over a different type and stays the one fold of D10 |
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

- The status taxonomy row (`domain/.../ExecutionResult` ↔ `executor-contract/.../Status` +
  `FailureClass` + `PendingState`): D13 adds `InfrastructureReason` on the contract side only.
  No mirror is needed: the reason is consumed in `:bootstrap` before `ProgramResultMapping`
  maps the result, and the engine reads none. The row's invariant is unchanged.
- `executor-result.schema.json` ↔ `ExecutorResult`: the schema and the record are read by the
  contract's own round-trip specs; the new field joins both in task 4.3a.
- The retry owners that exist — `GitInfrastructureRetry` (`adapters/git`), `TerminalWriteRetry`
  (`:application`), the Resilience4j configuration of the GitHub client — are not ends of a
  pair with `InfrastructureRetry`: each repeats a different operation under a different
  classifier (a git lock, a tracker write, an HTTP status), and none issues an executor
  request. Extracting one loop under four classifiers would share six lines and couple four
  modules; rejected.
- Other active changes that restate the withdrawn promise. `add-sandbox-hardening` MODIFIES
  "Mandatory fail-closed self-check" too: it is sequenced after this change, its proposal says
  so, and its scenario line is rewritten over this change's text (`delta-specs.md`,
  overlapping MODIFIED requirements). `add-stage-iteration` ("retried per policy"),
  `add-pipeline-entry-precondition` ("retried per existing policy") and `add-artifact-depot`
  ("check-level retries") promise a retry in requirements of their own; they are not edited
  here — each one's design names `InfrastructureRetry` as the owner or drops the words, and
  `/review-artifacts` of each will find them against the `executor/infrastructure-retry`
  capability.
- `.claude/rules/stage-description.md` (item 7, "retry the check itself (Resilience4j)") and
  the sentence "escalates after retries" of `docs/adr/0020-executor-contract.md` restate the
  withdrawn promise. Task 4.3e corrects the ADR; the rule file is outside what the factory may
  change and is corrected by the operator after the merge.

New parallel implementations: none — the consult is a request through the one
runner (D2), D7 extends the one builder, and D14 gives the check path and the consult one
retry owner. No new pair is declared.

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
- A retried request runs up to three times (D14) → bounded by the count: the worst case is
  three times one request's own bounds plus 12 s of waits, and only for `environment`, where
  the first tries usually ended before the executor did paid work. No wall-clock window.
- A provider outage or limit that outlasts the CLI's own retries still parks the task (NG6) →
  accepted until `add-subscription-limit-gate`; D13's vocabulary is what that change extends.
- A dead container runtime now costs a check or a consult 12 s of waits before it escalates
  (it is `environment`) → accepted: the stage round still escalates at once, and a runtime
  that restarts within the waits no longer parks the task.
- A consult that could not be consulted may have been paid for (a `deadline`, a guard found
  dead after the answer) and spends no `maxDecisions` → bounded by the human: each one parks
  the task, and nothing consults again until a human acts.
- Taking the usage shape from `define-executor-contract` (D10) sequences this
  change after it → accepted: the alternative knowingly creates a fourth
  role-named usage slot and a fourth copy of a hand-synced vocabulary.
