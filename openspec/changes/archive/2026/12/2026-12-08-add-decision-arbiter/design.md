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
*Amended 2026-12-07 (task 8.1).* A malformed answer is not cannot-decide; it is no result. The
adversarial spec showed the classification depended on the path the answer came by: an answer
file the reader refuses was already `failed/infrastructure` with reason `no-result` for every
role but `transform` (`AnswerOutcome.ofAgent`, `AnswerOutcome.refused`; the wire contract's
"A refused answer file is reported as no result"), so the consult was cannot-consult, while a
malformed answer inside the result file reached `ConsultResultMapping`'s own branch and was
cannot-decide. One rule for both: what the contract's reader refuses is no result, on every
path and for every role, as the judge's malformed verdict is cannot-verify and burns no
attempt; cannot-decide is a result the reader accepted that selects nothing — no answer,
another answer kind, a `chosen` outside the options, a `failed/quality` result. A consult
that returned no result parks for a human, records no decision, spends none of
`maxDecisions`, and its usage is recorded; it is not retried (only `environment` is). The
selector property (M3) is untouched: nothing but a listed option is ever recorded.
*Alternative rejected:* a role-specific arm that reports a refused `decision` answer as
`failed/quality` — the one reader would then classify one file two ways by who asked.
*Alternative rejected:* a reason of its own for a refused answer — a fifth word in a closed
vocabulary for a case `no-result` already names.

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
gain `scope` (stage/task; default task) and `supersedes` (optional
reference), additively under the v1 wire contract (absent = today's
semantics). Prompt rendering filters to in-scope records.

*Amended 2026-12-07 (decision review, task 5.1): who names a scope.* The first wording gave
the value set and no producer. The `select` answer has no carrier for a scope (D4), so the
executor cannot name it, and a stage's forks reach further or nearer by what the stage is: a
choice made while planning binds every later stage, a choice about one review's wording does
not. The author of the stage's rules knows which, so the stage's `decisions:` block names it:
an optional `scope` key, `task` (the default) or `stage`. The scope is put on the recorded
consult beside the author, both read from the block when the consult is issued, so the live
path and the recovery build the same record (D12). A human's decision is always `task`. A
stage-scoped record is rendered in the rounds, checks and consults of the stage its `stage`
field names, and nowhere else. A scope token the reader does not know reads as `task`: a
decision is shown too widely before it is lost. *Alternative rejected:* every arbiter decision
`task` — nothing is lost, and `stage` has no producer, so the growth this decision exists to
bound is unbounded. *Alternative rejected:* every arbiter decision `stage` — a fork decided at
planning is invisible to the stages that build on it, a silent loss. *Deferred:* the `item`
scope of the first wording. No item exists in the domain to bind it to; picked up by the change
that gives a stage items to iterate over, which adds the token.

*Amended 2026-12-07 (decision review, task 5.3): a stage scope without a stage.* A record
whose scope is `stage` and whose `stage` field is absent names no stage to render in. No
producer writes one (`DecisionBuilder.consulted` always has the consult's stage), but the
branch document is a medium that keeps the past and can be edited by hand. It reads as `task`,
by the same reasoning as an unknown token: shown too widely before lost. The two fields are
only true together, so the judgement has one place: `Decision` refuses a `stage` scope
without a stage at construction, and the branch document's reader (`TaskDecisionMapper`) maps
that pair to `task` beside its unknown-token arm; `DecisionsInScope` therefore never meets one
and carries no branch for it. *Alternative rejected:* render it nowhere (the letter of "and
nowhere else") — a decision lost without a word.

*Amended 2026-12-07 (decision review, task 5.3): who is shown the decisions.* Verified in
code: a stage round's instructions have two producers. `AgentStageRounds.request` sends the
whole round prompt of `ExecutorPromptBuilder.build` (task goal, input artifacts, prior
feedback, decisions, control file, verify plan); `ProgramRequests.of` sends the control file
alone. The judge's criteria (`CheckRound`) and the consult's question (`ConsultRound`) have
one producer each and carry the decisions for every executor. So a `program` executor in the
`transform` role may ask a decision request through its answer file and is never shown the
answer, a human's or the arbiter's: it asks again, each consult is paid, the consult limit
escalates, and the human's answer is not shown either — a stall, and with this change a paid
one. The class is one value with two producers; the sweep found no third
(`CommandExecutorFactory` sends a shell command, which reads no briefing and cannot ask).
Decision: the instructions of a `transform` request are the round prompt, built by
`ExecutorPromptBuilder` for every executor; `ProgramRequests.of` takes it from that owner,
without a dialect's answer instruction (how a program asks is the contract's answer file, not
prompt text). The request's `priorFeedback` stays: it is the structured form of what the
prompt renders as text. *Alternative rejected:* append the decisions to the control file in
`ProgramRequests` — a second renderer of the briefing, and the task goal and the input
artifacts stay missing. *Alternative rejected:* a `decisions` field in the wire request — the
wire grows for a value the `verdict` and `decision` roles already carry as text. *Alternative
rejected:* defer with a pickup condition — the stall is reachable by any third-party executor
the contract admits, and this change is the one that makes it cost money.

*Amended 2026-12-07 (decision review, task 5.1; the operator chose the producer): what a
supersede names, and who writes it.* A record has no identity of its own, and the list is
append-only (pruning is rejected above), so a record's **number** — its position in the task's
decision list, counted from one — is stable and is read from the document alone. `supersedes`
is that number. Its one producer is the human's reply: a reply whose first line is exactly
`Supersedes: #<n>` is recorded as a decision that supersedes record `n`. The line is read by
`DecisionBuilder.answering`, which both reply paths already call and which is handed the
decisions recorded so far; the body stays the whole reply, verbatim, the line included. A
line naming no earlier record leaves the decision recorded without a supersede and raises one
operator warning naming the task and the number, so a mistyped veto is seen. The note of D9
prints the decision's number and the line that overrules it. The reader excludes a record
that a later record's `supersedes` names; a `supersedes` naming no earlier record reads as
absent. NG4 is narrowed by this one line: park, resume and takeover are unchanged, and a reply
without the line is read exactly as before. No authority is added: whoever's reply the
tracker port collects already writes a decision every later round is briefed with.

*Amended 2026-12-07 (decision review, task 5.4): a mistyped line, and where the number is
read.* The first implementation honoured the line only byte-exactly and treated every other
first line as "no line", without a word: `supersedes: #3`, `Supersedes:#3`, a trailing space
or a carriage return the tracker left recorded the veto as one more decision beside the one it
meant to overrule — the loss the warning exists to show. So: the first line is read with
trailing whitespace dropped; `Supersedes: #<n>` with `n` naming an earlier record is the
line; any other first line that begins with `supersedes`, letter case ignored, is a mistyped
line — the decision is recorded without a supersede and the one warning names the task and
the line, as untrusted text. A first line that does not begin with the word is no line. The
number is printed where the human meets the record: the note of D9, and the text render of
`gnomish status`, which opens each decision's line with its number and marks a superseded
record with the number that overrules it. The superseded set has one owner, the function
`DecisionsInScope` already excludes by; the status render calls it and computes nothing.
The line is the reply's first non-blank line with the whitespace around it dropped: a space
before the word is as invisible to its author as one after it. When more than one later
record names the same record, the render names the earliest of them: the list is append-only,
so that mark never changes once printed; the exclusion itself needs only that one exists.
A decision's text in the status render takes the exit of the render's `ReportPlane`, as every
other untrusted field of the report does. Verified: `DecisionLines` appended `decision.body()`
raw, and the same render feeds the tracker report. Before this change the body was a reply
the tracker itself had held; this change adds a second author, the arbiter, whose `chosen`
and `rationale` are model text shaped by the working copy, so the unneutralized sink is this
change's finding, not a follow-up.
The body is multi-line text, so its exit is the plane's `block` under a head line the factory
writes (number, stage, author, the superseded mark): the console prints it as it is, the
tracker plane fences it, and no line of a body can read as a line of the report — the shape
the advisory note already has. The status text prints no question and no options of an
answered request, and this change adds none.
*Alternative rejected:* a lenient parse that honours the near forms — the grammar grows by
every form someone types, and a reply that merely opens with the word would overrule a record.

*Alternative rejected:* inferring the supersede — "the reply follows an arbiter's decision" —
which drops a valid decision whenever the human answers something else. *Alternative
rejected:* the decision commit as the reference — the reader would need a history walk to find
the record a hash names. *Alternative rejected (alternative zero):* no supersede, the veto
being a later decision beside the one it overrules — the overruled decision stays in every
briefing, which is the stale record this decision exists to remove. *Rationale:*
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

*Amended 2026-12-07 (decision review, task 6.1).* Four points the first wording left open.
(a) *A note the tracker refuses on the live path.* The post has no receipt, so a refusal
(after the tracker adapter's own retries) followed by the next round's commit leaves a tip the
re-post of D12 step 5 does not match. It is reported by one operator warning and the work
continues. The loss is bounded: the decision stays on the branch, and every report the task
later publishes to the tracker (park, checkpoint, finish) lists it with its number and author,
so the human's veto is delayed, not removed. Checked against the code (task 6.2), the
premise held for the finish and the checkpoint reports and failed for every park: the
escalation park (`TakeEscalationExit`) and the re-park (`TakeDecisionResume`) published the
question, the options and the reason and no decision — at the one moment the human is asked
to act. So the escalation park and the re-park carry the task's decisions, rendered by the
status render's own decision lines on the tracker plane, after the question so a comment cut
at its limit loses the list before the question. The parks that report a condition of the
factory and ask nothing of the task (an abort, an unreadable law, a failed base, a quarantine)
carry none: some of them exist because the branch could not be read, and the task reaches an
escalation park, a checkpoint or a finish afterwards. The revocation stop note
(`RevocationHandler`, `TakeContainerEngineExecution`) is exempt for the same reason: it
reports that the claim was lost and is followed by a release, not a park, so it asks the human
nothing. The re-park is the fresh park in full (task 6.3): one composition builds both, so
the re-park also carries the return path, which it used to drop — the tracker replaces the
park comment, and a re-parked task was left without the instruction how to return it. *Alternative rejected:* a receipt on the branch
(intent, effect, receipt) — one more commit per decision on both persistence media, to guard
an announcement the next report repeats. *Alternative rejected:* holding the next round until
the note is posted — a tracker outage would stop work the tracker does not gate. (b) *A manual
`run` posts no note*: it has no tracker. Its operator is the human at the terminal; the
consult's log line (task 7.1) and `gnomish status` are the announcement. Amended 2026-12-07
(task 7.1): the log line is at INFO, which the console does not show, so it is the record and
not the announcement; the announcement of a manual `run` is the text the run ends with (D17). (c) *A duplicate note*
after a kill between the post and the next round's commit is accepted (D12): the port has no
read to probe with, and two identical notes cost less than a lost one. (d) *Who authored a
decision is read from one predicate.* The re-post and the consult budget both asked "did an
arbiter write this record?" by comparing the author with the stage's current arbiter name,
and the two human author tokens, `tracker` and `operator`, were literals at their call sites
— while the executor name grammar admits both words, so a `program` executor so named made a
human's decision read as its own. The tokens get one owner in `:domain`; a decision is an
arbiter's when its author is present and is neither token; the law loader refuses an executor
declared under either. The predicate does not read the current law, so renaming the arbiter
between a decision and its pickup loses no note. *Alternative rejected:* an author-kind field
on the record — a wire addition for a fact the reserved tokens already carry.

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
| 1 | The round's snapshot commit carrying the decision request | yes | `InProgress` with the pending decision request the `agent-executor` scenario "Pending decision survives factory death" finds; no round of the request is recorded | the resumed round (`ResumeVerificationStageExecutor`) raises the request again and the live transition routes it: it consults when the stage has an arbiter and budget, else escalates (roll forward) — the scenario is MODIFIED in this change's `agent-executor` delta |
| 2 | The consult | no | as after step 1 | as after step 1: re-consult, one more consult paid |
| 3 | The asking round's commit: the round with its `decision` participant entry (D10), the consult's recorded outcome on its stop, and the stage's consult count, together | yes | `InProgress` whose last round carries a `DecisionNeeded` stop with a recorded consult outcome | `DecisionTransition.resumed`, called by the engine's precheck in place of the bare `StopEscalation.recorded`: a decided outcome is rolled forward to step 4 with no consult; any other outcome re-raises the report the live path raised |
| 4 | The decision commit: the decision (author, scope, chosen text, rationale, the request it answers) and the stage's attempt-counter reset, together; the consult count rides unchanged | yes | `Answered` — a decision appended and the attempt counter reset, so no round of the stage is recorded (`BranchShapeClassifier.resumable`) | resume, as for a human decision (roll forward) |
| 5 | The tracker note of D9 | external | as after step 4 | the pickup of an `Answered` tip whose last decision an arbiter authored re-posts the note before step 6 |
| 6 | The next round | — | — | — |

- **Amended 2026-12-07 (decision review, task 4.4).** The first table had no step 3: it read
  the consult as followed by one commit, while the code commits the asking round first
  (`DecisionTransition.route` → `AttemptJournal.commit`) and the decision second
  (`DecisionRound.record` → `TaskRepository.appendDecision`). A kill between them froze a round
  with a `DecisionNeeded` stop, the count raised and no decision, and the precheck of
  `Engine.atStage` raised the stop to a human: the arbiter's verdict was lost, one unit of
  `maxDecisions` was spent on it, and the human was asked the question the arbiter had answered.
  The class is the one `crash-consistency.md` item 12 names — a record that does not carry the
  verdict a later write acts on — and it has a second instance: a park lost after a consult that
  could not decide re-raised the question without the arbiter's reason, which the `stage-engine`
  requirement promises in the report.
- The consult's outcome rides the round record, as the stop does. `Stop.DecisionNeeded` gains an
  optional recorded consult: the author (the registry name), the instant, and the outcome's kind
  with its texts — decided (chosen, rationale), could not decide (reason), could not be
  consulted (reason). Usage is not repeated there; its one carrier stays the participant entry of
  D10. Absent means no consult was issued (no arbiter, or the cap was reached), and the field is
  additive in the state file (absent reads as absent). The live path and the recovery build the
  decision and the escalation report from this record through one function each
  (`DecisionBuilder.consulted`, `StopEscalation`), never from the in-memory outcome on one path
  and the record on the other (item 14). The cap's report is rebuilt from the recorded count and
  the frozen law, as the live path builds it.
- Step 1 exists on the container medium only. The in-box round writes the request at the
  round token's path and snapshots it; the host snapshots only a round with a result to verify
  (`SnapshottingStageExecutor.closeOf`), and its answer file lives in the factory's scratch
  area, outside the tree. So on the host a kill before step 3 leaves nothing durable: the round
  is run again and consults again, the same re-paid consult as window 1–3 with a re-paid round
  beside it. The kill-point row of step 1 is therefore a container row; the host's row for the
  same window starts from the created task. *Alternative rejected:* a host snapshot of an
  asking round — it would put the answer file into the tree to save one round after a kill, a
  change of the host round's medium this change has no requirement for.
- Step 3 lands the round, its usage, the outcome and the count in one commit (item 4): each is
  true only with the others. The count no longer waits for the decision commit, as this
  decision's first wording had it — the verdict is durable with the count, so no budget is
  spent on a verdict nobody acts on. Step 4 carries the count unchanged.
- A recorded consult is never issued again, so NFR-C1 holds as worded: at most one recorded
  consult per request. *Alternative rejected:* moving the count to the decision commit and
  consulting again on the precheck. The second consult's usage has no carrier — the round's
  identity (task, stage, round token, round) is taken, and `gnomish usage` dedups by it and
  compares against the totals — so it needs a new record kind with its own identity, to pay
  twice for an answer the branch could have kept. *Alternative rejected:* one commit for the
  round, the decision and the reset — a new write on both persistence media (a declared pair),
  and the reset empties the history the round's usage entry lives in. *Alternative rejected:*
  leaving the window to a human (alternative zero) — the scenario "Pending decision survives
  factory death" and the budget rule both fail in it, and with `maxDecisions: 1` the stage's
  next question meets a spent cap.
- Step 4 is a human decision commit's shape: it resets the stage's attempt counter with the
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
- NFR-C1 promises at most one *recorded* consult per request: a kill in window 1–3 re-pays
  one unrecorded consult, the Risks row below. Recovery on a recorded consult or a committed
  decision consults nothing (NFR-R1).
- Kill-point specs: a kill after each of steps 1, 3 and 4 (task 4.4) and after step 4 with the
  note unposted (task 6.1, where the note is built), each with the pickup, the shape, the
  convergence, and a second recovery pass that changes nothing.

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
| `no-result` | the request ended with no result the factory could read or verify | an exit without a result, an interrupted round and a CLI that did not start (`AgentRound` through `RoundJudgement.failure`); `ProgramResultRead.FailureContext.failure` and the refused-start and interrupted arms of `ProgramSpawn`; `AnswerOutcome.refused`; `ResultReading` (unknown status token); the interrupted, not-started and exit-126/127 arms of `CommandRoundReport`; the failed-start and interrupted arms of `ShellOutcome`; the unanswerable arm of `FilesExistExecutor` and of `DiffScopeExecutor`; `HttpResults`, `ScmStatusResults`, `GithubActionsResults`; `WorkingCopyRefusal.before` and `.unverified`; `GuardedExecutor` after a request whose discarded answer was `pending` |
| `deadline` | a time bound the factory enforces ended the run | an expired bound and the post-exit bound in `AgentRound`; the timed-out arm of `CommandRoundReport`; the expired bound in `ProgramSpawn` |
| `refused` | a rule, or a failed protection check, that a repeat would meet again or a human must inspect | a failed self-check (its box is kept for inspection) and a failed law seal, in a box and on the host alike; the wrong-workspace arm of `AgentCheckBinding.refused`; `IsolationArgv.refusal`; `AgentRoundRunner.poll`; `ProgramExecutor.refused`; `RecordedKeyAdoption`; `WorkingCopyRefusal.changed`; `JudgeCriteriaPreflight`; `VerdictInput`; `ShellExecutor` (wrong role, settings, poll); the wrong-role and poll arms of `FilesExistExecutor` and of `DiffScopeExecutor` (task 4.3b1: one refusal, one reason across the built-in checks); `PinCheck.unverifiable`; `CommandRoundReport.refused` |

The table is the map of 2026-12-06 (a grep of `FailureClass.INFRASTRUCTURE` over every
`src/main`, reviewed the same day); task 4.3b visits every construction and a site the table
missed is added to it. Added by task 4.3b: the split of an unavailable check
environment is one function, `CheckEnvironmentUnavailableException.reasonOf`, beside the
exception's typed `Unavailability` (`UNSERVABLE`, `BOX_NOT_CREATED`, `SELF_CHECK_FAILED`,
`LAW_NOT_SEALED`) — the exception moved to the check port (`app.port.check`), since the agent
module, which holds two of its three readers, may not reach `adapter.check` — so `environment` is
spelled there and the three bindings call it; and `ResultReading`'s own composed failure of a
document it cannot read (an unknown status or class, a pending result without a usable key, a
misplaced pending fact) is `no-result`. `environment` is the only reason anything acts on (D14), so its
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

*Amended 2026-12-06 (decision review on task 4.3a's escalation):* the wire spelling of a
reason and the read of a result file are two rules, and the `wire-contract` delta had stated
them as one scenario, "Every reason survives the wire", which `environment` cannot meet while
the read drops it. The spelling is symmetric for all four tokens (`fromWire(wire(e)) == e`,
scenario "Reason tokens round-trip", the form of the main spec's "Status tokens round-trip").
The read is a trust boundary: `ResultReading` is the one reader of `ExecutorResult`
(`@JsonDeserialize(converter = ResultReading.class)` on the record), every result file it
reads was written by an executor (`ProgramResultRead`, the conformance kit), and the factory
writes no `ExecutorResult` to a file — an `environment` it names is built in process, above
the read, and never crosses it. So a result file keeps the three reasons an executor may name
(scenario "A reason an executor may name survives its result file") and loses `environment`
(scenario "An executor's own environment claim reads as no reason"). The decision is
unchanged; one scenario is split into the two rules it mixed, and no promise is withdrawn:
no reader of a file-borne `environment` exists. The pattern is the reserved field at a trust
boundary: the Kubernetes API server ignores a client's `status` on a write to the main
resource, and gRPC reserves the `grpc-` metadata prefix to itself.
*Alternative rejected:* a second, trusted read of a factory-written result file, so that
`environment` round-trips — it has no writer and no consumer today, it makes a second reader
of `ExecutorResult` beside the one owner, and a caller that later points it at an executor's
file hands the executor the retry FR11 withholds. Pickup: the first change in which the
factory itself writes an `ExecutorResult` to a file designs that file's reader with it.

**D14 — One owner issues a request again, above the binding.** Driven by FR12, NFR-R2, NFR-O2.
One component in `:bootstrap`'s `app` package, `InfrastructureRetry`, holds the policy and the
loop. It is handed one request as a role interface it owns, `IssuedRequest` — "bind a box,
`start`, release it", returning the contract's `ExecutorResult`, and naming its executor and
role for the log — and calls it up to three times: again only while the result is
`failed/infrastructure` with the reason `environment`, after waits of 2 s and then 10 s on
the `TimeEquipment` it is built with. It returns a `RetriedResult(ExecutorResult result,
List<Usage> earlierUsage)`: the last try's result with the denials of every earlier try put
before its own, and beside it the usage of each earlier try, in order and unsummed (amended
2026-12-07, below). When it retried, the returned failure's reason reads
"after `<n>` tries: `<the last try's reason>`", so the report names the count (NFR-O2); the
token is not repeated there, since the mapping of D13 opens the mapped text with it, and the
operator reads "`environment`: after 3 tries: …". A result issued once is returned unchanged,
with an empty list. Each retry writes one line at INFO, with no catalog code: executor, role,
reason, the try's number and the wait as arguments, task and stage from the MDC the run
already sets. A retry that recovers is not a warning under the level policy, and the
`factory-logging` capability gives codes to WARN and ERROR only; a request that fails after its
last try is reported by the round that decides on it, as before. *Alternative rejected:* a
WARN with a new `OperatorEvent` per retry — the first wording of this decision. It names a
catalog code no WARN or ERROR emits, which `LogContractGateSpec` refuses, and it puts a
recovered transient on the operator's console.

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

*Amended 2026-12-07 (decision review on two red gates before task 4.3c):* the usage of the
tries is summed by the usage fold's owner, on the engine's type, and nowhere else. The first
text of this decision added `Usage.plus` to `:executor-contract`, on the ground that the
contract's `Usage` is another type than the fold's. `UsageFoldOwnerBoundarySpec` (design D10
of `define-executor-contract`) refused it, and it was right to: the second sum had already
parted from the owner on its first day. `UsageFold.sameModel` leaves a merged model's cost
absent when either half's is, so that no entry claims a cost over tokens nobody priced;
`UsageSum.cost` kept the one cost there was, and the fold would then have counted the other
try's tokens as priced and the task's cost as complete. So `Usage.plus` and `UsageSum` are
deleted, and the gate gains no row. `UsageFold` gains `sameRequest(ExecutorUsage,
ExecutorUsage)` — one request's report assembled from two tries, the neighbour of
`sameModel`: the wall time is added where both tries report one and kept where one does, the
tools are appended, the models are merged by id through `sameModel`, and the provenance is
`REPORTED` only when both are — an `ABSENT` sum holds no model, the carrier's own rule, so a
try that ran and reported nothing leaves the request's usage unreported, never understated.
The sum has no identity carve-out (corrected 2026-12-07, before task 4.3c): the first wording
also made `ExecutorUsage.none()` the identity, and that one value stood for two facts — a
try that never reached its executor, and a try that ran and reported nothing
(`GuardedExecutor.checkedAfter` discards such an answer as `environment` with its absent
usage kept). A reported retry after the second then read as a complete cost. The two facts
already have two values: unknown is `ABSENT`, nothing spent is the reported zero
(`Usage.knownZero()`, what a built-in executor with no model reports). So the producer that
knows says it: a `failed/infrastructure` result the factory builds before the request
reached its executor carries the reported zero, through one funnel,
`ProgramFailures.notIssued`, taken by every producer of `environment` before a request —
`GuardedExecutor.refusedBefore`, the materialize arms of `AgentCheckBinding.inBox` and
`ProgramCheckBinding.inBox` — and spelled the same way in the
`CheckEnvironmentUnavailableException` arm of `ShellCommandCheckRunner`, which `:adapters`
builds without that funnel. The reported zero is the sum's identity by the general rule, with
no special case, and `RetriedResult` is unchanged: the retry owner does not judge whether a
try ran. *Alternative rejected:* the retry owner leaves out the tries that never ran — it sees
a result, not the binding, so it would need the same mark from the same producers and a
second meaning of the list. *Alternative rejected:* keeping the carve-out and narrowing this
paragraph — an understated cost that reads as complete. The materialize arms pass
whatever reason they name through the funnel, so a box refused at its self-check or its law
seal is a reported zero as well: the request did not reach the executor under either reason.
Left as it is: the other producers of `refused` and of a preflight failure, built outside
that funnel, which also never reach an executor and still say `ABSENT`; none is issued again, so no sum reads them, and their record errs towards
"incomplete". Pickup: a report that must show a refused request as costing nothing. The two mappings from a contract result to
the engine's take the earlier tries' usage as a parameter — `ProgramResultMapping.toEngine(…,
List<Usage> earlierUsage)` and `ConsultResultMapping.toConsult(…, List<Usage> earlierUsage)`
— and `ProgramUsage.toEngine` maps each and reduces them through `sameRequest`; every caller
that issues once passes an empty list. The engine still sees one request with one usage.
*Alternative zero:* no sum — each try as its own participant entry of the round, added by
`UsageFold.fold` as every entry is. It is the exact record and needs no new function, but a
`verdict` entry is keyed by its vote index and `ExecutionResult` and `ConsultOutcome` carry
one usage, so it would bring the retry into the engine's result shape, which D13 keeps out
of `:domain`. Pickup: the first reader that must tell the tries of one request apart in the
record. *Alternative rejected:* an allowlist row for `UsageSum` in the gate — a second sum
kept in step with the first by hand, across two modules that share no fold, with the cost
rule above as the evidence of how long that lasts. *Alternative rejected:* keeping the last
try's usage only — spent tokens leave the record (FR12).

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
| `DecisionBuilder` (D7) | `Decision` | nothing (domain) | `ResumeDecisionCommit`, `EscalationResume`, `DecisionTransition.acted` (the live transition and the recovery both reach it) | `new Decision(` outside the builder and the branch document's reader (`TaskDecisionMapper`); none survives | `DecisionOwnerSpec`, extended to the consult's entry point |
| `TaskRepository.appendDecision` | the appended `Decision` on the branch | the task branch | `TakeResumeRunner`, `TakeContainerResumeRunner`, `EscalationResume`, the consult path | none exists; no second append path is added | the port's signature (the only decision write of both media) |
| The decision-rules entry of `PipelineLaw` (D5) | the frozen rules content, keyed by the `rulesFile` ref | the factory-owned clone at invocation start | the consult's prompt builder | a working-copy read of the rules file; none added | `LawContentBoundarySpec` (its list of readers of the frozen law as text gains the consult's prompt builder; any other reader is a finding) |
| The engine's NeedsDecision transition (D1) | the `DecisionNeeded` stop | a valid decision request (D6) | the consult, then the escalation | none | the domain's exhaustive switch over the stop |
| `InfrastructureReason` (D13) | the reason of a `failed/infrastructure` result (the contract enum and its wire tokens) | the failure, at the component that observed it | `InfrastructureRetry` (D14); `ProgramResultMapping` and `ConsultResultMapping`, which open the mapped reason text with the token | a `failed/infrastructure` result built with no reason; the free-text cause as the only signal | the required parameter of `ProgramFailures.infrastructure` and `.discarded`; `InfrastructureReasonOwnerSpec` in `:bootstrap` (the production files that spell `FailureClass.INFRASTRUCTURE` are an allowlist, each asserted reached and each passing a reason, with the readers of an executor's own file — `ResultReading`, the record's constructors — listed as the stated exception; `InfrastructureReason.ENVIRONMENT` is spelled only in the files D13's table names as its producers and in `InfrastructureRetry`, the one file that acts on it); `WireVocabularyRoundTripSpec` over `values()` with the unknown-token arm |
| `InfrastructureRetry` (D14) | the result of a request after its retries | an `IssuedRequest` (bind, start, release) and the `TimeEquipment` | `CheckRound`'s start path, `ConsultRound` | none exists in code — the sweep of task 4.3c greps `Resilience4j`, `Retry`, `retry` over `adapters/agent`, `bootstrap/src/main/.../app` and `application` and shows no executor request issued twice; the words "retried per existing policy" leave four main-spec requirements | `ExecutorReissueOwnerSpec` in `:bootstrap`: the production files that spell `.start(` on an `Executor` are exactly an allowlist (`ConsultRound`, `ConformanceKit`, `GuardedExecutor`, `PendingTurnRun`, `PinCheckedExecutor` today), each asserted reached, and `IssuedRequest` is invoked in `InfrastructureRetry` only; identity spec `InfrastructureRetryFlowSpec` — a check in a real box whose guard is killed once passes on the second box |
| `UsageFold.sameRequest` (D14 as amended 2026-12-07) | the usage of one request issued more than once: its tries' `ExecutorUsage` values summed (wall time added, tools appended, models merged through `sameModel`, `REPORTED` only when both are; a try that never reached its executor is the reported zero of `ProgramFailures.notIssued`, never `ABSENT`) | the tries' usage, mapped by `ProgramUsage.toEngine` | `ProgramResultMapping.toEngine` and `ConsultResultMapping.toConsult`, each handed `RetriedResult.earlierUsage` by `CheckRound` and `ConsultRound` | `Usage.plus` and `UsageSum` in `:executor-contract` (task 4.3a's first form) — deleted in task 4.3c; no other addition of two usages exists outside `UsageFold` | `UsageFoldOwnerBoundarySpec` with no new row (the sum is inside the owner; the contract module holds no `plus` on a usage and no field-wise addition); the `List<Usage>` parameter of the two mappings; the identity spec `InfrastructureRetryFlowSpec` asserts the recorded usage of a retried check equals the fold of both tries |
| `DecisionsInScope.of(TaskContext, stage)` (D8) | the decisions a round, a check or a consult of one stage is shown: task-scoped always, stage-scoped within their stage, superseded excluded | the task's decision list | `BriefingSections.renderDecisions`, reached from `ExecutorPromptBuilder` (stage round), `JudgePromptBuilder.verdictInput` (judge) and `DecisionPromptBuilder.decisionInput` (consult) | a renderer taking `List<Decision>`; none survives | the parameter type of `renderDecisions` (`DecisionsInScope`, not a list); `DecisionOwnerSpec` allowlists `renderDecisions(` and `DecisionsInScope.of(` to those three files; identity spec `BriefingRenderIdentitySpec` |
| `ExecutorPromptBuilder.build` (D8 as amended 2026-12-07) | the instructions of a `transform` request: the round prompt | the frozen law and the round's inputs | `AgentStageRounds.request`, `ProgramRequests.of` | `RoleInputs.transform(law.controlFile(…))` in `ProgramRequests`; exemptions: `CommandExecutorFactory` (a shell command) and the conformance kit's `CaseJudgement` (a fixed case text) | an architecture spec in `:bootstrap` allowlisting `RoleInputs.transform(` to those four files and asserting it reached each |
| `TaskStoreGit.lastDecision` over `DecisionCommitWalk` (D9, D12 step 5) | the decision commit: the commit that added the task's latest decision, found on the first-parent walk from the base to the register | the task branch at its registered commit | the live note (`DecisionLog.record`) and the re-post (`TrackerAdvisoryNote.repostIfOwed`) — one parse on both paths (crash-consistency item 14) | none existed | `DecisionLogWiringSpec`; the note's parameter type |
| `AdvisoryNoteText` (D9) | the text of an advisory note | the decision, its number and its commit; a `ReportPlane` | `TrackerAdvisoryNote`, live and re-post | none existed | the type `Tracker.postNote` is handed by `TrackerAdvisoryNote`; NFR-S2's neutralization spec |
| `TrackerAdvisoryNote` (D9) | the post of an advisory note, and the judgement that one is owed | the tracker port | `DecisionLog.record` (live), `AnsweredTipRedrive.settle` (pickup); a manual `run` is wired `AdvisoryNote.NONE` | none existed | `DecisionLogWiringSpec` |
| The human author tokens and the arbiter-authored predicate (D9 as amended 2026-12-07) | `tracker`, `operator`; "an arbiter wrote this record" | a `Decision` | `ResumeDecisionCommit`, `EscalationResume` (the tokens); `TrackerAdvisoryNote`, `DecisionCapReached` (the predicate); the law loader (the refusal) | the two string literals and the two comparisons with `registryName()` | the parameter type: `DecisionBuilder.answering` takes the owner's human-author type, not a `String`, so no call site can spell a token; `DecisionOwnerSpec` allows a comparison of `.author()` only in the owner (the word `tracker` is also an unrelated vocabulary elsewhere, so no literal is banned) |
| The engine's outcome (D15) | the final `TaskContext` of a run, beside the final state | the run | `TakeFinishReport`, `TakePauseExit`, the escalation park (`TakeOutcomeDispatch`), `RunnerOutcomeLoop`, and both media's take executions that dispatch the outcome | the context parameter the exits took from the run's start; none survives where an outcome is at hand | the signatures: the exits take the outcome, not a context; one flow spec asserts a decision made in a run is in that run's finish report |
| The recorded escalation's consult (D17) | the consults and the spent cap of a parked decision request, as the task record keeps them | a task branch | `TaskEscalationMapper` (writer and reader); through it the status render and every reader of the last escalation | the mapper's decision-needed arm that kept question and options alone | a round-trip spec over a report with a consult of every outcome kind and with a spent cap; the consult's wire form has one mapper, shared with the round's stop (architecture spec or the mapper's own type) |
| The engine's timeline line of a consult (D17) | one INFO line per consult issued on the live path | the asking round's key, the recorded consult, the question | `LoggingEventListener` (writer), from `EngineEvent.ArbiterConsulted` emitted by `DecisionTransition` through `Events.emit` | `ConsultLog` in `:domain` (deleted) | `DomainLoggerAllowlistSpec` with its list unchanged at four; the sealed `EngineEvent` switch of every listener |
| The built-in agent's decision reply form (D18) | a choice among the options, or a declining with an analysis | the request's options | `ClaudeAnswer.of` (the only reader of the reply), the arbiter prompt's text on how to answer; the fake dialect's `decision` reply for the specs | the choice-only schema | the schema itself (the CLI enforces it); a spec over every built-in dialect's `decision` schema asserting it admits a declining |
| The tracker budget backstop (D16) | a publication no longer than `BUDGET_CHARS` | the `Tracker` port | every caller of the port's text-carrying operations, by wiring | none existed (`AbortCauseBudget` caps one text and stays as that text's own fit) | the composition root's wiring, asserted by a wiring spec on the real flow (a text over the limit never reaches the in-memory tracker) and by a fixture-path architecture spec, as `ClaimlessGitBoundarySpec` |
| The tracker comment fit (D16) | a report or a park comment fitted to the budget by a drop order of named parts | the parts and the budget | `TrackerReport` (finish, checkpoint), the escalation park and re-park comment (`EscalationParkComment`: fresh, deferred, re-park); the delivery note of `GuardedPark` enters as a part through its two callers | the report's own fitting of the round list alone; a text joined to a fitted publication after the fit (`GuardedPark.reportText`) | `BUDGET_CHARS` is read only by the two owners and `AbortCauseBudget` (architecture spec); `GuardedPark` takes no text without its note (parameter type) |
| The decision-round port (D2) | the consult's mapped result (decided / cannot-decide) | the registry-resolved executor's check half | the NeedsDecision transition | none; no arbiter adapter beside the runner is built | the `EnginePorts` component type; the runner's one code path |

## Sync surfaces (mandatory)

**D15 — The outcome carries the context the run ended with.** Driven by FR8, FR9. Until this
change the engine never changed a task's context: every decision was appended by the caller
before the run. The consult changes that — a decision is recorded inside the run — and the
outcome kept returning the final state alone. Verified (task 6.3): every reader after the
engine used the context the run started with — the finish report (`TakeFinishReport`), the
checkpoint (`TakePauseExit`), the escalation park (`TakeOutcomeDispatch`) and the manual run's
console (`RunnerOutcomeLoop`) — so a decision made in a run was missing from that run's own
reports; the paths that read the branch (reconcile, re-park, `status`) were right. Decision:
every `TaskOutcome` variant carries the final `TaskContext` beside the final state, the two
facts the engine changed, produced once by the engine; the exits read it from the outcome and
lose their separate context parameter, so the stale value cannot be passed. Recovery paths
keep reading the branch through the mappers; the decision in both is built by
`DecisionBuilder` from the recorded consult, so the two producers agree by construction
(crash-consistency item 14). *Alternative rejected:* re-read the decisions from the branch
before each exit — one read per outcome on two media for a value the engine holds, and an
in-place run has no branch to read. *Alternative rejected:* a wrapper around the outcome
returned by `Engine.run` — the stale context stays in scope at every call site beside the
right one. *Alternative rejected (alternative zero):* decisions shown on a re-park and a
reconcile only — the human never sees, in the normal case, a decision whose note was refused.

**D16 — One owner fits a tracker publication to the comment budget.** Driven by FR8, NFR-R3.
Verified (task 6.3): `TrackerCommentLimit` holds constants and cuts nothing. The finish and
checkpoint report fits only its round list (`RoundListing.fitted`); its head, the decision list
included, is never cut. The escalation park's comment is unbounded (question, options,
details). A comment over the tracker's limit is refused on every retry: the park gives up, its
marker stays, and every recovery meets the same refusal — a stall no pickup leaves. The class
is older than this change, and this change feeds it: each arbiter decision adds a body and a
rationale to every later report, a note per decision, and now a decision list to the park.
Two layers, each with one owner. (1) *The backstop*: a `Tracker` decorator at the composition
root, beside the port's other decorators, lets no text over `BUDGET_CHARS` reach an adapter —
it keeps the head and the tail around one line saying how much was removed, and raises one
operator warning — so the stall is gone for every caller, present and future, the condition
parks and the note included. (2) *The fit*: one composition owner for the publications that
grow with the task — the report and the escalation park — takes named parts with a drop
order and a short form each, and fits the whole to the budget: rounds collapse first (as
today), then the decision list shortens to its newest records under one line naming how many
are not listed and where to read them (`gnomish status`), then a long body is cut head and
tail; the question and its options go last and are only ever cut by the backstop.
`RoundListing.fitted` becomes the round part's short form. *Alternative rejected:* a one-line
replacement of the decision list in the park only — a third fitting rule beside the round
list's and the abort cause's, and the report head stays uncut. *Alternative rejected:* the
port's signature taking a fitted type — the port is the published plugin surface. *Alternative
rejected:* defer the report head — the refusal it leads to is the permanent kind, and arbiter
decisions are what now fills it.
*Amended 2026-12-07 (task 6.4, as built).* Three properties of the fit are part of the
decision. The report repeats the newest decision under its own heading; that repeat is a part
of its own, between the rounds and the list in the drop order, and it collapses to its head
line before any record leaves the list — the list still carries the record. The cut of a long
decision text is the last form of the decision-list part, not a part of its own: older records
leave first, then the newest record's text is cut. Room a later step frees beyond its need
returns to the parts earlier steps shortened, so a part loses only what the parts after it in
the drop order could not give. One property as built is refused: a reserve of a fixed number
of characters for the delivery note that `GuardedPark` appends after the fit. Verified: the
note is a fixed sentence carrying the branch name twice (`ParkDeliveryNotes`), so its length is
bounded by nothing the fit can read, and the reserve is taken from every publication for a
line most never carry. The note is a part of the publication: `GuardedPark` takes the park's
text as a function of the note (a role interface of its module) in place of the text without
it, and its two callers (`TakeEscalationExit`, `TakePauseExit`) hand the fit with the note as
a part that never shortens, after the return path. The fit then targets `BUDGET_CHARS`
itself. *Alternative rejected:* the reserve with a spec pinning the note's length — the
branch name comes from the tracker's task id, which no spec bounds.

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
- The row `DecisionFileTransport` ↔ `BranchDecisionFile` of `manual-sync-pairs.md` is stale, and
  is the operator's to correct after the merge for the same reason. Verified on 2026-12-07:
  `DecisionFileTransport` has no source, the host end being `HostRoundEnvironmentSource`; the
  variable is `GNOMISH_ANSWER_FILE`, spelled once in `ProgramChannel.ANSWER_FILE_VARIABLE`,
  which both ends name; the read is `AnswerFileRead` over `ResultFileReader`, and
  `DecisionRequestRead` is gone. Nothing is left to keep in step by hand, so the row leaves the
  registry by preference 1, with a paragraph above the table saying so. `testing.md` ("Test
  processes never inherit the operator's environment") still names `GNOMISH_DECISION_FILE` and
  is corrected with it.

New parallel implementations: none — the consult is a request through the one
runner (D2), D7 extends the one builder, and D14 gives the check path and the consult one
retry owner. No new pair is declared.

**D17 — What each surface says about a consult.** Driven by NFR-O1, UX2, FR8. Decided at
task 7.1, against the code as built. (1) *The log line* is one INFO line per consult on the
live path, carrying task, stage, round, the verdict word (`decided`, `cannot-decide`,
`cannot-consult`), the author and the request cut to one line. The author leaves through the
untrusted-text exit for the log plane, as the request does. Amended at task 7.1a: the first
text of this decision asked for the typed executor name as the parameter; `ExecutorName` lives
in `:executor-contract`, which carries Jackson, and `:domain` (where `ConsultLog.consulted(
AttemptKey, Stop.DecisionNeeded, RecordedConsult)` lives) reaches JDK-only leaves alone, so the
domain holds the name as a string (`RecordedConsult.author`), and a recorded consult is also
read back from the branch. `logging.md` already names the answer for a value whose type does
not carry its inertness. *Alternative rejected:* a JDK-only leaf for the name's grammar — a
module for one log line; it is the right move when a second domain reader needs the typed
name, not before. Amended at task 8.3 (the root `check`): the line is written by
`LoggingEventListener` in `:application` from a new engine event, not by a logger in
`:domain`. `ConsultLog` was a fifth domain class holding a logger, which
`DomainLoggerAllowlistSpec` refuses: accepted deviation 1 of
`docs/adr/0004-logging-policy.md` admits four classes, for port-failure paths, and a consult
is not a port failure. Every other timeline line of the engine already leaves as an
`EngineEvent` and is written by `LoggingEventListener`, which the one production construction
of `EnginePorts` composes for every run, take and serve slot (`RunAssembler.assemble`), so
`ConsultLog` was a second way to write a timeline line. `DecisionTransition` emits
`EngineEvent.ArbiterConsulted` (the asking round's key, the recorded consult, the question)
through `Events.emit` at the point where it called `ConsultLog.consulted` — after the outcome
is recorded on the asking round's stop and before that round is committed — and only on the
live path, so a recovery that acts on a recorded consult emits nothing. The listener's line
keeps the text and the fields of the first form (task, stage, round, verdict word, author,
request, both texts through the log exit); it spells task, stage and round in the message
although the MDC carries them, because NFR-O1 names them as fields of the line. `ConsultLog`
is deleted and the allowlist stays at four. The event's variant is sealed, so every other
listener states in its switch what it does with a consult; none but the logging listener acts
on it in this change. *Alternatives rejected:* a fifth name in the ADR's list — it widens a
deviation recorded for port failures to an ordinary timeline line, and keeps two owners of
the engine's timeline; the line through the logger of `Events` — it passes the gate by
hiding a fifth purpose inside an allowed class; no line (alternative zero) — NFR-O1's
timeline record of a consult has no other owner. (2) *The escalation
report* says which of four cases parked the task, from one owner (`DecisionNeededRender`):
no arbiter, an arbiter that could not decide (with its analysis), an arbiter that could not be
consulted (with the reason), the cap exhausted (with the consult history). The first is
worded for the record, not for the law — "no arbiter was configured for this stage when the
question was asked" — because the sentence is rendered from a round record that holds no
consult, and the law may name an arbiter by the time a re-park prints it. *Alternative
rejected:* reading the current law at render time — the report would then describe a
consult that never happened. (3) *The status text* carries the same case sentence under its
escalation line, from the same owner on the status plane, without the analysis and the
history: NFR-O1 names the status surface, and a manual `run` has no park comment to read it
from. Amended at task 7.1a: the status reads the task's last escalation from the task
record, and that record held a decision request's question and options only —
`TaskEscalationMapper.toDto(EscalationReport)` and `fromDto(EscalationReportDto)` drop the
`consults` and the `capReached` of `EscalationReport.DecisionNeeded(question, options,
consults, capReached)`, so the owner would have printed "no arbiter" for every case. The
recorded escalation is the report whole: the decision-needed form of the task record gains
the consults and the spent cap as optional members, written by the park commit that already
writes the record (no new durable step, no new kill window), absent in older documents and
read then as none. A consult is written there by the mapping that writes it on a round's
stop, not a second one. The spent cap names the decisions it counts by their numbers — positions in the
same document's decision list, the identity a decision already has (D8) — and never copies
the records: as first built (task 7.1a) it wrote them a second time through
`TaskDecisionMapper`, which widened that mapper's owner gate (`DecisionOwnerSpec`) to a second
caller and resolved `supersedes` by position in the copied sublist, right only while no
arbiter decision supersedes. The reader resolves the numbers against the list it has just
read; a number that names no record is left out, as an unknown scope reads as `task`. The
gate's row returns to its one caller. *Alternative rejected:* the widened gate — two copies of
an append-only record in one document, the second lossy by construction. *Alternative rejected:* deriving the case in the status from the last
round's stop — three of four cases; the cap is not on the stop, and the status has no law to
rebuild it from. *Alternative rejected (alternative zero):* the status names no case — NFR-O1
promises it, and a manual `run` has nowhere else to read it after the terminal text is gone. The `--json` form gains no field: a decided consult is already a decision record with
its author there, and no consumer reads an escalation's consult. (4) *A manual `run`* ends
with the task's decisions on its terminal text — finish, checkpoint and escalation alike —
through the status render's decision block on the console plane: the operator at the
terminal is the human the advisory note exists for, and a decision the run made is otherwise
visible only to one who thinks to ask `gnomish status`. *Alternative rejected:* raising the
consult line to a level the console shows — a decided consult is not a condition to act on,
and the level policy keeps the console for those. (5) *The consult history* is a part of the
comment fit (D16) with its own step, after the repeat of the newest decision and before the
decision list: it repeats records the list carries, so it collapses to one line before any
record leaves the list.

**D18 — A built-in arbiter can say it cannot decide.** Driven by FR4, FR6, UX2 (scenario U2).
Found at task 7.2. The built-in agent's reply schema for a `decision` request,
`ClaudeAnswerSchema.decision(List<String> options)`, is closed over `chosen`, `ranking` and
`rationale`, with `chosen` an enum of the options, and the CLI enforces it on the model's
output. So the built-in arbiter cannot decline: it picks an option for a fork its rules do not
cover, and a reply that breaks the schema is no result (D4 as amended) — "could not be
consulted", with the reader's reason and no analysis. U2 and UX2 were unreachable for the one
arbiter the factory ships, and the rules' silence was read as a choice. Decision: the reply
of a built-in agent to a `decision` request has two forms, a choice (as today) and a
declining with the agent's analysis. A declining becomes the contract's `failed/quality`
result whose message is the analysis — the form D4 already names cannot-decide and a
`program` arbiter already uses — so nothing above the dialect changes: `ConsultResultMapping`
yields cannot-decide, the consult spends one of the cap, the task parks with the question and
the analysis. The selector property is kept: a choice is still an enum of the options, and a
declining records no decision whatever else it carries. The arbiter's prompt says when to
decline (its rules do not settle the question) from the owner of the reply form, as the
stage prompt's "asking a human" text comes from `ClaudeAnswerSchema.FORM`. Signatures this
changes: `ClaudeAnswerSchema.decision(List<String>)`; `ClaudeAnswer.of(ExecutorRequest,
ParsedEvents<AgentEvent>)`, whose `DECISION` arm is `replied(select(reply))`; `DialectAnswer`
(`Replied(JsonNode)`, `NoReply()`, `Malformed(UntrustedText)`) has no form for a quality
failure with a message and gains one, its exhaustive readers following by compilation.
*Amended at task 8.1a, the shape as the CLI admits it.* The schema families the CLI accepts
take no combinator at the root (`ClaudeAnswerSchema`'s own header), so the two forms are one
flat object, discriminated as the stage reply is by `outcome`: `outcome` (`choice` or
`cannot_decide`), `chosen` and `ranking` over the options, `rationale`. A declining's
`rationale` is its analysis; its `chosen` and `ranking`, which the flat shape makes it fill,
are dropped at the dialect and travel nowhere. The dialect hands a declining on as
`DialectAnswer.Declined(UntrustedText analysis)`; on any role but `decision` that form is a
reply the role does not have and reads as no result (D4 as amended). The rule — choose one
option, or decline when the rules do not settle the question, never guess — is stated for
every arbiter by the decision prompt's owner (`DecisionPromptBuilder`), since FR6 binds a
`program` arbiter too; how a declining is written is stated by the dialect beside its schema.
*Alternative rejected:* a nested combinator under a wrapper property — unmeasured on the CLI,
and it changes the shape of every decision reply. *Alternative rejected:* an empty string in
the `chosen` enum for a declining — a `choice` could then carry it.
*Alternative rejected (alternative zero):* documented as a limit, with a default choice
advised in the rules — the arbiter then decides what its rules do not cover, the case FR6
sends to a human. *Alternative rejected:* an option text "cannot decide" added to the enum —
a decision record could then be minted for it, and the option list is the gnome's.
*Alternative rejected:* reading a schema-breaking reply as a declining — D4 as amended; a
broken reply is not an analysis.

## Risks / Trade-offs

- Arbiter answers are stochastic; a re-consult after a crash may differ →
  bounded by NFR-R1: a committed verdict is never re-consulted, and no
  verdict is acted on before it is durable; a kill before the asking
  round's commit re-pays one consult (D12).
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
