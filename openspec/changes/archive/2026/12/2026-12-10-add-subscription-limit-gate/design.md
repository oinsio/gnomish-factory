# Design: add-subscription-limit-gate

## Context

Driven by FR1–FR19 and the NFRs of this change's proposal; see its "Why" for the two wrong ends a
limit-shaped stream has today. What shapes the approach, each read in code on 2026-12-06:

- The CLI's typed signal exists and is dropped: `StreamJsonLine` binds no `is_error` and no
  `rate_limit_event`, `StreamJsonEventMapper.toEvent` skips an unknown line type, and
  `ClaudeDialect.status` returns `Completed` for any subtype that does not start with `error_`.
- The engine has one road for "this round failed, and it is not the task's fault and not a
  verdict": `FailedRoundGate` raises `RuntimeDiskRefusedException` after a failed round and
  before it is recorded; six sites pass it by type today — four `catch` clauses
  (`RoundExecution`, `VerifyOrchestrator`, `AgentCheckBinding`, `ProgramCheckBinding`), the
  `instanceof` arm of `SandboxCheckEnvironmentSource` and the multi-catch of
  `TakeDispositionResume`; `ClaimedRunFailureDispatch` turns it into
  `TakeResult.OperatorPreconditionUnmet` with a plain release. The catch-alls
  `ProgramStageExecutor.inRound` and `DecisionTransition.consult` catch every `RuntimeException`
  and have no such rethrow; they gain it in task 4.1.
- On the `add-decision-arbiter` branch the infrastructure reason is a field of the contract's
  result only; the engine's `ExecutionResult.Failed` carries class, reason text and details.
- `DaemonConditions` is the daemon's only condition holder: in memory, per process, opened by a
  typed operator-precondition refusal, closed only by a passing probe (`serve/factory-serve`,
  "An open condition is probed by its own check").
- The tracker port has sixteen operations and writes comments and labels only: no code creates,
  edits or closes an issue. `listOpen` lists every open issue wearing the needs-human label.
- `describe` runs inside a claimed run, in the task's environment; the Claude entry's answer is
  assembled from constants. No code can name the provider account a CLI runs under.
- A ready task is skipped by a recorded fact in one place, `FeedPolicy.selectClaimCandidates`
  (abort backoff), mirrored by the board's `EligibilityPolicy`; returned tasks go first.

The external facts (what the CLI writes, what other agent CLIs write) are from the 2026-12-06
research: the event is `{"type":"rate_limit_event","rate_limit_info":{"status":"rejected",
"resetsAt":<epoch seconds>,"rateLimitType":"five_hour"|"seven_day"|"seven_day_<family>"}}`,
declared in the vendor's SDK types since CLI 2.1.45; the result line is `subtype: "success"`,
`is_error: true`, exit code 0 in two pasted transcripts. Only this CLI and one other give a
machine-readable reset time, so the time is optional everywhere below.

## Goals / Non-Goals

**Goals:** the proposal's G1–G5, by rules a reader can hold in their head: a hold is a fact of an
account; it is written once, in the tracker; who it concerns waits, who it does not concern
works.

**Non-Goals:** the proposal's NG1–NG14. At design level also: no new task state, no change to
the daemon conditions of ADR 0019, no in-memory gate that outlives a feed cycle.

## Decisions

The principle behind D5–D7, D10, D11 and D20 — a fact that belongs to an account is recorded
once in the tracker, held without a probe, and ended by time or by a human — outlives this
change and is recorded in `docs/adr/0023-account-facts-in-the-tracker.md`, with its relation to
decision 5 of ADR 0019. The decisions below are this change's own record of how it was reached
and built; where the two differ after the archive, the ADR governs.

**D1 — The limit is read from the typed event, never from text.** (FR1, FR2, NFR-S1)
`StreamJsonLine` binds `is_error`, the top-level `error` category and `rate_limit_info`; the
dialect keeps the last rate-limit event whose status is `rejected`. `ClaudeDialect.status` gains
one variant of `RoundStatus`, a provider hold carrying reason, optional reset instant and model
scope, and returns `Broken` for a result line with `is_error: true` that no hold explains. The
scope is derived from `rateLimitType`: `seven_day_<family>` covers `<family>`; every other type,
and an absent one, covers all models. The billing category of the top-level `error` maps to
`credit`. *Rationale:* the wording changed at least five times and prints a local wall-clock
time; the event is a declared type with an epoch. *Alternative zero:* no recognition, and let the
round time out — the round is not slow, it is rejected in under a second, so nothing bounds the
attempts it burns. *Alternative rejected:* parsing "resets 3pm" as a fallback — a wrong time is
worse than no time, which D6 already handles.

*Measured (task 1.2, 2026-12-08, Claude Code 2.1.337).* No API key with an exhausted balance
could be exhausted for the measurement, so the billing mapping is taken from the vendor's declared
error list: the Agent SDK's `SDKAssistantMessageError`
(https://code.claude.com/docs/en/agent-sdk/typescript) names `'billing_error'` as the assistant
message's `error` value, beside `'rate_limit'` ("a 429 against your quota") and `'server_error'`;
the API's own list (https://docs.claude.com/en/api/errors) gives `billing_error` as the 402 type.
The `credit-billing` scenario and the mapping of task 3.2 stand as written. The same reference
declares `SDKRateLimitEvent.rate_limit_info` with `status`, `resetsAt` and `errorCode`
(`credits_required` on a subscription whose included usage is exhausted) but not `rateLimitType`;
the recorded transcripts under `adapters/agent/src/test/resources/stream-json-reference/` carry
`rateLimitType` (`five_hour`) on every event, so the field is real but undeclared, and its absence
reads as a scope covering all models, as above.

**D2 — The contract names the hold; an executor may report it.** (FR3) `InfrastructureReason`
(introduced by `add-decision-arbiter`, D13) gains `QUOTA("quota")` and `CREDIT("credit")`.
`ExecutorResult` gains two optional components read only beside those reasons: the reset instant
(epoch seconds on the wire) and the model scope (a list of model-family words; empty or absent
means every model). Unlike `environment`, both reasons are accepted from an executor's own
result file: the executor is the only component that can see its provider's answer. A scope
entry covers a configured model id that equals it or contains it as a `-`-delimited segment
(`opus` covers `claude-opus-5-5`); the match has one owner in `:domain`. *Rationale:* the
vocabulary was made closed and extensible for exactly this consumer (D13 there rejected a
boolean for it). *Alternative rejected:* a fifth status or a fourth failure class — the status
taxonomy is a sync pair across `:domain` and the contract, and a hold changes nothing a reader
of the status needs: the request failed and may not be issued again here.

**D3 — A hold leaves the round as a typed refusal, through one road.** (FR4, NFR-R3) A provider
hold ends the run the way the runtime-disk condition does: a typed exception raised before the
round is recorded, passed through every catch-all by type, classified once in
`ClaimedRunFailureDispatch`. It is raised by one owner, at the single mapping of a contract
result into an engine result, when the result's reason is `quota` or `credit`. The pass-through
sites task 4.1 lists, `ProgramStageExecutor.inRound` and `DecisionTransition.consult` among them, pass one common supertype of the two refusals, in
`:domain`, instead of one concrete type each: this is the second refusal of the kind, and the
rule of two extracts it. *Rationale:* the road exists, is specified and has kill-point specs
(`FailedRoundDiskResumeSpec`); a failed round that is not recorded resumes under the same
attempt number. *Alternative rejected:* a new `TaskOutcome` returned by the engine — every
reader of the outcome (the persistence pair, the terminal render, the four resume twins) would
gain an arm for a state that is by definition not the task's. *Alternative rejected:* carrying
the reason into `ExecutionResult.Failed` — it would make `:domain` the reader of a vocabulary D13
of `add-decision-arbiter` kept out of it, for one consumer that needs to leave the engine anyway.

**D4 — The run's result is its own variant, with exit 17.** (FR14, UX4)
`TakeResult.ProviderHeld(reason, condition)` joins the sealed set; the five exhaustive switches
(`TakeExitCodeMapper`, `TakeResultDescription`, `TaskSummaryAssembler`, `SlotOutcomeLog`,
`RunSummaryAccumulator`) gain an arm, and it writes no ledger outcome line, as the two released-claim variants do not.
`take` and `run` exit 17. *Alternative rejected:* `OperatorPreconditionUnmet` with a new
`DaemonConditionKind` — `DaemonConditions.report` would open an in-memory condition that only a
passing probe closes, and D6 has no probe. *Alternative rejected:* exit 8 — its meaning is "the
operator fixes it, a retry will not"; a hold usually ends by itself.

**D5 — The hold is recorded once, as a condition task in the tracker.** (FR5, FR10, FR12, G3,
G5) A condition task is a tracker item the factory writes: its record names the executor, the
account, the reason, the model scope, the reset instant, the strike count, the instance that
wrote it and when. Its key is the pair (executor name, account name); a condition is one limit of that key, named by the key and the model scope (D20). The account is
`factory.provider-accounts.<executor name>` when the operator set it and `default` otherwise;
no value derived from a credential is ever written. The tracker is the factory's coordination
medium, so a record there is durable across restarts, shared by instances and editable by a
human with the tool they already use. *Alternative zero:* no record — each instance learns the
hold from its own rejected round and forgets it on restart; cost per instance per restart is one
claimed and released task per slot, and a human has no way to end the hold. *Alternative
rejected, steelmanned:* a waiting state on each stopped task, with the reason and time written
on the task. It makes the wait visible on the task and needs no account name. It breaks on the
fact's owner: N tasks carry N copies of one account's state, a manual reset makes all of them
stale at once, and the instance still needs to know "my account is held" to keep from
re-claiming — so the per-task record adds copies without removing the account-level question.
What is borrowed from it: the note on the task (NFR-O2) and the held fact of D7.
*Alternative rejected:* an in-memory daemon condition (the placeholder's direction) — it cannot
be ended from the tracker, is lost on restart, and is unknown to the second instance of the same
account.

**D6 — In force by time or by a human; no probe.** (FR6, FR10, FR11, NFR-C1, NFR-R4) A condition
is in force for a factory when it is open, its executor is one the factory's own pipeline
declares, its account equals the factory's account for that executor, and one of: its reset
instant plus a fixed margin of 60 s is in the future; it has no reset instant; it has called a
human. Once the time has come the condition stays open and stops holding; the first round it
covers decides: a completed round closes it (at any time — before its time only an explicit
`take <ref>` can start one, D8), a hold of its own scope updates it with the new time and adds a strike (a hold of another scope is another limit, D20). A
strike is added only when the time being replaced has come, so several slots reporting the same
rejection count once. At three strikes the condition calls a human — the tracker's needs-human
state on the condition task — and is in force until a human closes it. Closing by a human at any
time ends it. *Rationale:* the operator's constraint is that no request is made to learn whether
a hold has ended; the only trial is real work at a moment a record justifies. *Alternative
rejected:* periodic trial claims before the time — the operator rejected interval requests as a
risk to the account. *Alternative rejected:* closing the condition at its time — the weekly
limit often stands behind the five-hour one, and a closed record would be re-created with the
strike count lost.

**D7 — Two holds, one rule each.** (FR7, FR8, FR9, NFR-C1) A condition covering every model, in
force, holds every autonomous claim: `serve` and bare `take` claim nothing. Any condition in
force is consulted before a round starts — a stage round, an executor check, a consult: when it
covers the round's executor, account and configured model, the round is not started, the run
ends as D3 states, and the task is marked as held by that condition. Such a refusal met no provider, so it is no new report
of a hold: the condition is not rewritten and gains no strike, and only the marker and the
release of D10 follow (steps 2 and 3; `ProviderHoldRefusal.byCondition`, read by
`ClaimOutageRelease.held`). Nothing reads a condition's recording time to decide whether it is in
force (D6), so there is nothing to keep fresh. A ready task held by a
condition in force for this factory is skipped; for any other factory it is an ordinary returned
task, taken first. A round whose model is not configured is covered only by an all-model
condition. *Rationale:* the claim hold keeps a fresh task from being claimed, materialized and
released for nothing; the round hold is what lets a stage on another model, or on another
provider, run on. *Alternative rejected:* the claim hold alone, for any open condition — the
operator rejected it: a weekly limit on one model would idle stages that use another.
*Alternative rejected:* the round hold alone — every fresh task would be claimed and released
once per condition, each release costing the reaper's return time (NG13).

**D8 — Explicit `take <ref>` consults nothing.** (FR13) The operator named the task; that is
their statement that the hold is over. The run starts its rounds without the gate of D7, and a
hold a round meets is recorded as any other, and a covered round that completes closes the
condition for every task it held: one success is the proof for all. *Alternative rejected:* refusing with the
condition's text — the operator would have to close the condition task first, a second action
for one intent.

**D9 — A condition task is never a task.** (FR15) Every task reading of every adapter excludes
condition tasks: the ready and open listings, the single-task fetch, the claim. On GitHub the
needs-human label on a condition task is the same label a parked task wears — the operator's
existing filter shows it — and the open listing drops it by the condition label, so it counts
against no WIP limit and reaches no reaper. *Alternative rejected:* a separate label for a called
human — two labels with one meaning for the person who must act.

**D10 — Recording is constructive first, and needs no winner.** (NFR-R1, NFR-R2) Sequence of the
instance that meets a hold: (1) record the condition — create it, or update the open one of the
same key and model scope (D20); (2) mark the task as held, with the note; (3) release the claim. The tracker offers no
compare-and-swap on "the one open condition of a key and scope", so two instances may each create one.
That is not a race to win: every reader folds the open conditions of one key and scope into one (the latest reset instant, and none when one of them has none — a fold never shortens a hold; the reason of the one recorded last, for display only — the fold reads it into the contract's vocabulary once, and a token this version does not know reads as `quota`: the record still holds (NFR-S1, a condition only holds), and every reader of the fold names the same reason (so a new hold that differs from the open record only by such a token changes nothing, and the tracker keeps the token as written); the highest strike count, a called human if any called), and every close
closes all of them. The kill windows and the writers' table are below. *Alternative rejected:* a
stable-key idempotent create (the shape `add-tracker-task-hierarchy` specifies for subtasks) —
GitHub has no unique key on issues; the search-then-create it would be built from has the same
window, and the fold makes the window harmless.

**D11 — One read per feed cycle; a run reads before a round.** (NFR-P1, NFR-O1) The feed lists
the open conditions once per cycle and keeps the folded view for that cycle; a claimed run reads
them before each round through the same owner. An instance writes one WARN when a condition
first holds it and one INFO when none does any longer, through the repeat suppressor — whose
periodic roll-up stays at WARN, as `logging.md` states for every suppressed site: a weekly hold
is days of a daemon doing less than it was asked, and a reader filtering at WARN must meet it
again. *Alternative rejected:* the roll-up at INFO, or none — one WARN in a week of logs, and an
exception to a rule that has one owner.
The two reads fail in opposite directions, each by what its caller can still do. A feed that
cannot list the conditions claims nothing in that cycle: the failure goes the way of the feed's
own poll (`FeedOutageRetry` — a retry after the pause, a refusal opening the daemon condition),
since a tracker that does not answer lists no ready task either. A claimed run that cannot read
them before a round starts the round and says so once (one WARN): ending a working run for a
tracker fault would cost its work, and the most the read could have saved is one rejected
round, which is recorded as any other — the reactive road NG11 already accepts.
*Alternative rejected:* reading only when a round was rejected — the second instance of the
account would learn the hold by its own rejected round, which is the request D6 exists to avoid.

**D12 — Usage of the cut round is logged, not recorded.** (FR4) A round that is not recorded
writes no participant entry on the branch; its usage reaches the round's log and ledger line, as
it does for a round the runtime-disk gate refuses. *Rationale:* recording the round is what
would burn the attempt or write a stop. *Alternative rejected:* a recorded round with a new stop
kind — it is a new branch shape with its own recovery owner, for a number that is already
logged.

**D13 — A round that closes verifiable has its question in the snapshot.** (FR17, NFR-R3;
added 2026-12-08 from the finding of task 4.3) In a box the snapshot is the record of a round's
gnome half, and a pickup that finds a verifiable snapshot rebuilds the round's result from one
place: the round's answer path in the snapshot's tree (`SnapshotTipCheck.answer` reads
`EnvelopePaths.answerFile(key, token)`; `ResumeVerificationStageExecutor.execute` maps an absent
file to `Completed`). Read in code on 2026-12-08: an agent round's request is at that path — the
agent wrote it, or `RoundJudgement.replied` put it there (`RoundJudgement.java:172`) "so a box
round's snapshot carries it" — while a `program` or built-in round states its request in its
result or in a scratch file (`ProgramSpawn.java:75-79` hands a fresh scratch path, never the
round's), and `ProgramResultMapping.closeOf` still answers `VERIFIABLE` for it
(`ProgramResultMapping.java:123-127`, called at `ProgramStageExecutor.java:143`). A pickup then
reads no file and resumes the round as completed with no question: the question is lost with no
line written. The window is every stop between the snapshot and the round's record — a kill, and
since D3 a hold met by the consult — so this change turns a rare loss into one per consult hold.

The decision: before a round closes verifiable, the decision request its result carries is at the
round's answer path, written there by one owner, for every executor. The owner takes an
environment, the round's answer path and the answer document, and is the only writer of an answer
file from the factory's side; the round's one close (`ProgramStageExecutor.inRound`, between the
result and `round.closeRound`) calls it for a completed result whose answer reads as a decision
request, and the runner's schema-enforced write goes through it. The file is what the live result
said, so the resumed question cannot differ from the live one; for an agent round the write
restates the request the result was read from, without the continuation key no reader takes
(`AnswerOutcome.keyless`). The readers do not change, and neither does the admission: the
snapshot's rule already permits exactly this path in the gnome's commits and in the factory's top
(`AdmissionRule.snapshot`). On the host the round's answer path lies in its scratch area, so the
write is harmless there and no branch is taken on the mode. A write the environment refuses
throws before the close: the round is discarded and is the round's `failed/infrastructure`, never
a verifiable close without its question.

Signatures this decision is written against (current, 2026-12-08):
`TaskExecutionEnvironment.putFile(String path, byte[] content)`;
`RoundEnvironmentSource.Round.answerFilePath()` returning `Path` (working-copy-relative in a box,
`SandboxRound.java:66`);
`ProgramStageExecutor.inRound(Request, ExecutorRequest, RoundEnvironmentSource.Round, @Nullable PendingTurn)`;
`ProgramCompletedAnswer.readingOf(ExecutorResult)` returning `@Nullable AnswerReading`;
`RoundJudgement.replied(DialectAnswer, String answerFile, Usage)`.

*Rationale:* the capability already promises it — `lifecycle/task-branch-contract`, "An
interrupted verification is resumed by its one owner": the resume "re-raises the decision request
the snapshot carries" — and `crash-consistency.md` item 14 asks recovery to rebuild a round from
the record; the record lacked one executor family's answer. *Alternative zero:* no re-raise from
the snapshot at all — a round that asks closes unverifiable on both media, as the host already
does (`SnapshottingStageExecutor` snapshots a completed round with no question only). What is
left per stop in the window is one more run of the stage round, and for an agent stage that is
the factory's largest unit of cost, paid once per consult hold; it also removes a promise two
archived changes made (FR15 of `make-checkpoint-gate-durable`, FR21 of
`extract-agent-round-runner`). *Alternative rejected, steelmanned:* close only an asking
`program` round unverifiable (the implementer's option B). It is one line in `closeOf` and needs
no write. It breaks on the state's owner: one frozen state — "the round asked, its record did not
land" — would have two recoveries chosen by the executor's kind, a program's question could
change between the run that was lost and the run that replaces it, and a program with effects
outside the working copy would repeat them. What is borrowed from it: the close stays the one
place that decides, and a round whose answer could not be written does not close verifiable.
*Alternative rejected:* hand a program the round's answer path as its `GNOMISH_ANSWER_FILE` — a
program may state its answer inline in the result, so the inline form would still be lost.

**D14 — A held round in a box keeps its unverified snapshot.** (FR4, NFR-R3; added 2026-12-08
from the finding of task 4.3) "Not recorded" in D3 and FR4 means the round's record: no attempt,
no stop, no consult and no decision in `state.json`. It does not mean the
branch of a box does not move. A stage round that ends on a hold is a round whose executor did
not complete, and in a box such a round closes under the unverified-snapshot subject before its
result is mapped — the `git/git-task-persistence` capability's "An unverifiable round close is not
an interrupted verification", which the runtime-disk refusal of the same road already follows
(`FailedRoundDiskResumeSpec` asserts the register on the unverified snapshot). That commit is
local (the in-box snapshot pushes nothing), is resumed as a round killed during its executor with
no attempt burned, and holds what the cut round wrote — a limit usually cuts a round after it has
worked. So each stage round the provider rejects in a box adds one such commit and moves the
register in the factory's clone; on the host nothing moves. The number is bounded by D6 and D7:
under a condition in force no round is started, so one commit per trial of a hold, three before a
human is called. *Alternative rejected:* write no snapshot for a held round that changed nothing
(the implementer's option a) — the close precedes the mapping by design (D22 of
`migrate-verify-to-executor-contract`), so it cannot know the failure is a hold without reading
the reason there, a second reader of a vocabulary D3 gave one owner; and an unverified snapshot
skipped by its tree is a new case of the round's persist for the sake of an empty local commit.
*Alternative zero:* no unverified snapshot at all — the cut round's work in the box is lost with
the box, the loss NG1 names for the host.

**D15 — The exit-code list is checked as a list.** (FR18, FR14; added 2026-12-09 from the finding
of task 5.2) The scenario "Retired code is never returned" of `cli/manual-run` lists the codes a
run may end with. `RunExitCodeMapper.getExitCode(Throwable)` has returned 9
(`BranchQuarantineException`) and 15 and 16 (`AdmissionStoppedException.exitCode()`) since
`harden-verification-integrity` (FR22, FR23), and the list never gained them: its feature in
`RunExitCodeMapperSpec` asserts only that six exceptions do not map to 4, so a code outside the
list fails nothing. This change rewrites that line to add 17, so it states the whole list or a
false one. The delta names all fifteen codes, and the feature asserts membership: every row of
the spec's mapping table, and the fallback, maps into the list. No production code changes. The
codes themselves are promised elsewhere and stay as they are: `lifecycle/task-branch-contract`
("A resume without a tracker refuses a foreign range": "an exit code of its own") and
`tracker/tracker-take` (15, 16). *Rationale:* the defect is a list no test reads; adding three
numbers by hand repairs today's drift and leaves the next one silent. *Alternative zero:* delete
the list and keep "4 is never returned" — the per-code scenarios then carry every promise, but a
scripted consumer loses the one place that says which codes exist; rejected. *Alternative
rejected:* leave 9, 15 and 16 to a separate change — its pickup condition would be "the next
change that edits this scenario", which is this one.

**D16 — A record aimed at a condition that is not open creates one.** (FR5, FR16, NFR-R2; added
2026-12-09 from a finding before task 7.3) Step 1 of D10 hands the port the reference its latest
listing reported, and a human may close that condition before the write. The port's signature is
`ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText
text)` in `ConditionTracker`, and its text said only "replaces the record of an open one". The
port now states the rest: a reference that names a closed condition task, or none the tracker
knows, creates a new one and returns its reference; nothing is reopened. `InMemoryConditions.
record` already does this. The GitHub adapter decides by the state the rewrite's own response
reports — a closed issue or a 404/410 is followed by a create — never by a read before the
write, which leaves the same window. The rewritten text of a closed issue is harmless: no reader
lists closed issues. Editing a closed issue's title and body without reopening it is GitHub's
documented behaviour and is not measured here; the WireMock spec pins the adapter's reaction to
the response, and the end-to-end layer is where the real API answers. *Rationale:* a record
written only into a closed issue is seen by no reader — the hold is lost without a word, and the
task marked in step 2 names a condition no listing has. A second open condition of the key is the
duplicate D10's fold already absorbs. *Alternative zero:* no update at all, every record a
create — the strike count and the called-human fact then live only in the fold over issues that
accumulate until a close; one issue per trial instead of one per hold, and the human reads
several for one hold; rejected. *Alternative rejected:* the port throws and the recorder retries
with no reference — two branches in the caller and a kill window between them, for an outcome
the adapter can produce in the same call. *Alternative rejected:* leave it to each adapter — the
adapters diverge, and the GitHub one loses the hold. The second outcome the finding named, a
`claim` of a condition task's reference, is left as the contract has it — never acquired, by a
refusal or an exception: it is the adapter's answer for a reference that names no task, which
the port does not define for any such reference, both answers are visible, and no caller reaches
it (`take <ref>` fetches first and gets `Gone`). Pickup condition: the change that makes a caller
branch on what `claim` answers for a reference naming no task.

**D17 — On GitHub a later claim is known by its epoch, not by its comment.** (FR9, FR16; recorded
2026-12-09 from task 7.5) The port's rule is "the held fact is the latest held marker's, when no
claim followed it". The in-memory adapter reads that from its thread, where a claim entry stays.
On GitHub it does not: a release writes nothing and the reaper deletes the claim comment it
removes, so a thread after a second claim may hold only the held marker and removal markers.
`GithubHeldFact.of(List<GithubClaimComment.Candidate>)` therefore judges "a claim followed" by
identity (`crash-consistency.md`, item 13): a comment after the held marker is a claim, or is
stamped with a claim epoch greater than the held comment's id, or is a stale-claim removal whose
scope is such an epoch. An epoch is a claim comment's id and GitHub assigns ids in increasing
order, so an epoch above the held comment's id names a claim made after it. The tenure that wrote
the marker began before it, so its own removal, abort or park clears nothing. *Alternative zero:*
no clearing — a task once held is skipped by every later listing while any condition of its key
is in force, including a later, unrelated hold it never met; the skip is then wrong for a task
that ran since. Rejected. *Alternative rejected:* "no claim comment after the held marker" as in
memory — it reads a deleted comment as a claim that never was and reports the held fact for a
task claimed and returned since (the contract feature failed on it). *Alternative rejected:*
delete the held marker on the next claim — a second write in the claim sequence and a kill
window of its own, for what the thread already says. Markers are not authenticated on GitHub, as
before this change: a forged removal with a large scope clears the fact, and the cost is one
claim whose round the gate of D7 stops before it starts; a forged held marker holds nothing
without an open condition of its key (NFR-S1).

**D18 — One port asks before a round and is told after it.** (FR8, FR10, FR13, NFR-P1; added
2026-12-09 from the blocker of task 8.4) Closing "after a round the condition covers completes"
(D6) needs, at the round's end, what the gate of D7 needs at its start: the round's executor, the
account, the configured model — and then the result. The engine holds these together in three
places only, each at the call that starts an executor: the stage round
(`TransformRound.run(StageExecutor.Request, AttemptKey, TaskState, RoundTokenTake)`, at its
`executor.execute(start)` — not `RoundExecution.execute`, which also covers the poll of a round
started by an earlier pickup), an executor check (`CheckRounds.answer(VerifyCheck.Executor,
RoundExecutor, CheckRef, PendingRound)`, at its `executor.execute`) and the consult
(`DecisionTransition.consult(StageExecutor.Request, Stop.DecisionNeeded)`). So the gate and the closer are one domain port, a twelfth component of
the record `EnginePorts`, with two operations: asked before a round is started, it refuses with a
`RunEndingRefusal` or returns an admission holding the open conditions of the round's key it
read; told afterwards that the admitted round proved the provider answers, it closes the
conditions of that admission which cover the round's model. One read per round (D11); a
condition recorded while the round ran is not in the admission and is not closed by it. A round
that goes pending after its start is told at its final result, at the same site. A round an
earlier pickup started and this one only polls asks nothing, has no admission and closes
nothing: the next round started does.

A round proves the provider answers when its result is `Completed` — a decision request
included — or, for a consult, `Decided` or `CannotDecide` whatever contract status it was mapped
from, **and its usage is reported** (`UsageProvenance.REPORTED`). The second half is what kept a resumed verification from closing
anything before D19 took it out of the port's sight altogether: `ResumeVerificationStageExecutor.execute` returns a completed result built from the
snapshot with `UsageProvenance.ABSENT` and reaches no provider. An executor that reports no
usage closes nothing by success, and neither does a Claude round whose usage could not be read
(the stream's model map empty, logged as `TOKEN_USAGE_UNREPORTED`); a human closes that
condition.

The configured model of a round is the model its executor is sent: the `model` key of the
settings the round's request carries. `StageExecutor.Request` carries no settings — each adapter
builds them — so the engine cannot read it there; and the three kinds of round build them
differently. A stage round of a declared executor layers the declaration under the block
(`ProgramRequests.java:66`, `ExecutorSettings.of(ExecutorDeclaration, StageDefinition.Executor)`);
a check sends its block's half only (`CheckRound.java:158`, `check.settings()`), and so does the
consult (`ConsultRound.java:130`, `ExecutorSettings.ofCheckHalf(StageDefinition.Executor)`). The
owner, beside `ExecutorSettings` in `:domain`, has two sides. One normalises: the `model` key of
a settings map as a `String`, blank when the key is absent or holds no string — the read
`ClaudeDialect.java:122` spells today with `instanceof String`, and the only form a dialect can
use, since it sees the request's settings and nothing else. The other names the settings of a
round by its kind through the same `ExecutorSettings` factory that kind's request is built with:
the block over the declaration for a stage round, the block alone for a check and for a consult.
The engine hands the port the round's kind, executor name and executor block; the port's
implementation, which holds the task's own law (its declarations), resolves the model through
the owner. `ModelScope.covers(String modelId)` already answers a blank id with "covered by the
all-model scope only", so D7's rule for an unconfigured round is that method's, for the gate and
the closer alike; its spec gains the row. *Alternative rejected:* one rule for every kind, block
then declaration — a check or a consult would be judged by a model its executor was never sent,
and a condition on that model closed by a round that ran without it. *Alternative rejected:*
make the check's and the consult's requests layer the declaration as a stage's does — it changes
what those executors receive, a behaviour of the executor contract this change does not own.

The port is built per run, where `EnginePorts` is built, from two things: the law the run was
bound to at the claim (`RunOrder.definition()` — the task's, never the law the process started
with), and the invocation's condition wiring, which the run assembly carries as it carries the
heartbeat listener and the decision log (`RunAssembly.withExtraListener`, `withDecisionLog`).
`RunAssembler.assemble` is at seven parameters and takes none for this. `ManualRunAssembly`'s
private copy constructor is at seven too, six of them the optional seams: the seventh seam makes
those seams one private value of that class, which each wither copies with one member changed —
not an eighth parameter.

Three bindings: `serve` and bare `take` bind the gate that refuses; an explicit `take <ref>`
binds one that admits every round (D8) and still closes (D6: its completed round is the one
early close); `run`, which has no tracker, binds the port's own no-op. A close that fails is
logged and left: the condition is still open, and the next proving round closes it — so is a
kill between the round's result and the close. Neither is a new shape: an open condition whose
time has come holds nothing.

*Alternative zero:* no closer, a human closes every condition — a condition whose time has come
stays open, each later hold adds a strike, and a human is called after three holds with
successful rounds between them; it contradicts FR10. *Alternative rejected:* an
`EngineEventListener` on completed rounds — the listener is observability by contract ("the
listener can never be an effect"), its events carry no configured model, and it sees a resumed
verification as a completed round. *Alternative rejected:* a decorator of `StageExecutor` and a
second one of `DecisionRound` — the gate and the closer in different layers with a read each,
and the decorator knows the law the process started with, not the task's. *Alternative
rejected:* close by the models the usage reports rather than the configured one — more exact
for an agent round, but an executor with no model reports an empty map, and the round would be
admitted by one key and closed by another.

**D19 — A resumed verification asks nothing.** (FR8, FR10, NFR-C1; added 2026-12-09 from the
finding of task 9.3) D18 puts the port "at the call that starts an executor". One call at the
stage site starts none: `ResumeVerificationStageExecutor.execute(Request)` answers the first
request matching the interrupted verification from the snapshot, with no agent and no provider.
Asked like any round, it is refused under a condition covering the stage's model: a
verification that needs no provider waits, the task is marked as held by a condition its
remaining work may not touch, and under a condition that called a human it waits for a human —
the idling of work on another model that D7 rejected. So the engine does not ask for it. Who
knows is the decorator alone, by its own match, so the port `StageExecutor` gains one question
beside `execute(Request)` and `poll(Request, PendingTurn)`: whether `execute` for this request
would answer from the record without starting an executor — a default method answering no,
overridden by `ResumeVerificationStageExecutor` with the same match its `execute` consumes
(one private predicate, read by both). `TransformRound.run(StageExecutor.Request, AttemptKey,
TaskState, RoundTokenTake)` asks it before `gate.admit`: a request answered from the record has
no admission and is told nothing, as the continued pending round beside it. The checks and the
consult that follow a resumed verification are rounds like any other and ask. The engine's
port is not the decorator: it is `CheckRoundRoute` (`ExecutorAdapterSelector.java:196-198`,
handed to `EnginePorts` at `RunAssembler.java:107`), which routes a stage request
(`request.check() == null`) to the stage chain and a check request to the check dispatch. So
the route forwards the question as it forwards `execute`: a stage request's to its stage chain,
whose outermost executor in both branch modes is the decorator
(`ExecutorAdapterSelector.java:137,143`); for a check request it answers no, since a check never
reaches the decorator. The host's snapshot step,
`SnapshottingStageExecutor`, sits below the decorator (`ExecutorAdapterSelector.java:143`) and
is never asked a question the decorator answered yes to; it forwards all the same. A relay
that does not forward fails the build: `DelegatingDecoratorCompletenessSpec` in `:bootstrap`
(the `build-system/quality-gates` capability, "An unforwarded default fails the build") rejects
any production class that holds a delegate of an interface and leaves one of its default
methods inherited. Were it to slip past, the inherited answer is no and the round is asked —
the refusing direction, never an unasked start — and `RoundGateResumedVerificationSpec`, on the
real assembly in both modes, goes red. (The first draft of this decision
missed the route, and the review of 2026-12-09 found it by that reasoning.) *Alternative
rejected:* no default, every `StageExecutor` implements the question — the compiler would name
each relay, at the price of an answer written into the four implementations that start an
executor and every fake of the port, for a question one decorator can answer yes to. *Alternative zero:* keep asking — no
code, and nothing is lost on the branch; its cost is the wait above, per held verification, until
the condition ends. *Alternative rejected:* the engine reads the restored round off the run's
cell (`RoundIdentity`, as `pendingToken()` does for a pending round) — a second recogniser
beside the decorator's (stage, attempt) match; where the two disagree a real round starts
unasked, a request under a hold, the failure this change exists to prevent. *Alternative
rejected:* hand the port's implementation the `PendingVerification` — the same second match,
on an attempt number that restarts by design (`crash-consistency.md`, item 13).

**D20 — One limit, one condition.** (FR5, FR8, FR10, FR11, NFR-R2; added 2026-12-09 from the
blocker of task 8.4) A provider holds an account by several limits at once, and they differ by
scope: Claude's five-hour limit covers every model, a weekly one a family
(`RateLimitScope.of`). D5 and D10 gave an account one condition and unioned the scopes of what
was recorded under it, an all-model scope absorbing the rest, with the later reset instant.
That loses which limit says what, and two things go wrong. Under a `fable` condition in force
until the weekly reset, a round on another model runs (D7), meets the five-hour hold, and the
recorder (`ProviderHoldRecorder.next`, the branch for a time that has not come) rewrites the
one record as every model until the weekly reset: every stage on every model idles for days,
the outcome the operator rejected in D7. And the closer cannot honour FR10's "not on a round it
does not cover": the fold keeps the unioned scope only, so a round with no configured model
closes a `fable` task folded beside an all-model one.

So a condition is one limit: its identity is the key of D5 and the model scope, one value in
the plugin API beside `ConditionKey(String executor, String account)` —
`ConditionIdentity(ConditionKey key, ModelScope scope)`, a glossary term — read off a
`ConditionRecord` (which already carries both, so the condition task's record does not change).
Everything that named a condition by its key names it by that value:

- the fold groups the open tasks by it; tasks of one key with different scopes are different
  conditions, and `ConditionFold.union` goes;
- the recorder updates the open condition of the hold's own identity or creates one; the due
  test and the strike are that condition's, so a weekly hold of a family behind a five-hour one
  is a second condition with no strike, and a weekly hold of every model is the same condition
  with one;
- the gate refuses on any condition in force for the round's key whose scope covers the model,
  and names that one; the feed's claim hold is unchanged, an all-model condition in force;
- the closer closes the conditions of the admission that cover the round's model — each by its
  own scope;
- the held fact names the identity: `ConditionTracker.markHeld(TaskRef, ConditionKey, String
  note)` and `ReadyTask.heldBy` (`@Nullable ConditionKey`) take the identity instead of the key,
  and the GitHub held marker (`GithubMarkerFields`, fields `executor`, `account`) gains the
  scope, written and read (`GithubHeldFact.of`, into `ReadyTask.heldBy` at `GithubFeedQuery`)
  through the one function `GithubConditionRecord` renders and parses its record's scope with. A held task is skipped while *its* condition is in force, not while any condition of
  its account is: a task held by the five-hour limit is taken again when that ends, whatever
  the weekly one says.

No migration: nothing of this change is released, so no record or marker of the old shape
exists. *Alternative zero:* keep one condition per key and the union — the cost is the idling
above, until a human closes the condition, and then one rejected round and a lost strike count
when the narrower limit is met again. *Alternative rejected:* keep each task's own scope inside
the one folded condition and close task by task (the implementer's option B) — it settles the
closer, and leaves the recorder writing "every model until the weekly reset" into one record,
which is where the wrong hold is made. *Alternative rejected:* the identity at the fold only,
the held fact still naming the key — a task held by the five-hour limit stays skipped while a
weekly limit of the same account is in force, the idling again for every task that was running
when the limit hit; and the held fact would hold half an identity
(`crash-consistency.md`, item 14).

**D21 — The head-zone pick stays inside its group.** (FR19, FR9, M3, M4; added 2026-12-09 from
the blocker of task 12.1) `FeedPolicy.selectClaimCandidates(List<ReadyTask>, FeedSelection,
ProviderConditionView, Instant, int)` orders the candidates returned first, then fresh, and
then `headZonePick(List<ReadyTask>, Random)` draws one of the first five of the combined list
and moves it to the front. With one returned task and four fresh ones the returned task leads
one time in five. The `serve/factory-serve` capability says otherwise — "returned tasks SHALL
be claimable always — outside the limit and ahead of fresh ones" — and so do M3 and M4 here; the
defect is older than this change and stayed unseen because the one existing scenario has the
limit reached, where fresh tasks are dropped before the pick, and because the specs of this
change's own scenarios drew with a fake that always answers 0. So the pick is drawn inside the
group that leads: among the first five returned candidates when any is eligible, among the
first five fresh ones otherwise; the rest follow in order, returned before fresh. D4 of
`add-factory-serve` keeps its purpose — instances do not all reach for one head — where it is
needed most: when a condition ends, every task it held returns at once and every slot of every
factory of the account wakes. *Alternative zero:* no pick, strict order — every slot claims the
same head and the losers fall through one tracker write at a time, the herd D4 exists to
avoid. *Alternative rejected:* strict order among the returned and a pick among the fresh (the
implementer's option) — it meets the promise and brings the herd back exactly at the end of a
hold. *Alternative rejected:* keep the pick and soften M3, M4 and the scenarios to a preference
— it narrows a promise the main spec already makes, to fit a defect.

### Flow

```mermaid
sequenceDiagram
    participant S as Slot (account A)
    participant T as Tracker
    participant F as Feed of another instance (account A)
    participant G as Feed of an instance (account B)
    S->>S: round answers quota, until 15:00
    S->>T: record condition (executor, A, until 15:00)
    S->>T: mark task as held, note
    S->>T: release claim
    F->>T: list conditions
    F->>F: in force for A: claim nothing
    G->>T: list conditions
    G->>G: not its account: claim the returned task
```

### Condition lifecycle

```mermaid
stateDiagram-v2
    [*] --> Holding: a round met a hold
    Holding --> Due: its time has come
    Holding --> [*]: a human closes it
    Due --> [*]: a covered round succeeds
    Due --> Holding: a covered round meets a hold (strike +1)
    Due --> CalledHuman: third strike
    CalledHuman --> [*]: a human closes it
```

A condition with no reset instant is `Holding` until a human closes it; it never becomes `Due`
and counts no strike.

### Kill windows (crash-consistency.md, items 1–3)

| Killed after | Frozen state | Shape | Recovery |
|---|---|---|---|
| the round's rejection, before step 1 | task `Working`, claim beating stops, no condition | a stale claim — the `claim-heartbeat` capability's | the reaper returns the task; the next round meets the hold and records it |
| step 1, before step 2 | condition open, task `Working`, unmarked | the same stale claim | the reaper returns it; a same-account factory is held by the claim hold or the round hold of D7, which marks it |
| step 2, before step 3 | condition open, task marked, `Working` | the same stale claim | the reaper returns it; it is skipped while the condition is in force |
| a close of several folded conditions, part-way | some conditions of the key still open | an open condition whose time has come | the next successful covered round closes what is open. A human who closes one of two duplicates of the D10 race leaves the other holding: the port lists open condition tasks only, so the factory cannot see the close and repeats nothing. The held line and the condition task's text name every task of the condition, and the human closes each (tasks 10.1, 10.2) |

No window freezes a branch shape of its own: the round is not recorded (D3). On the host the
branch is at the shape the round's start left; in a box the register names the held round's
unverified snapshot (D14) — the shape "killed during the stage executor", whose owner is the
ordinary resume. Both are named by the `task-branch-contract` capability already.

The round that asks (D13) adds one step before an existing durable one, and no window:

| Killed after | Frozen state | Shape | Recovery |
|---|---|---|---|
| the answer file is written in the box, before the snapshot's ref transaction | register on the previous closing commit; the file only in the box's working copy | killed during the stage executor | the ordinary resume runs the round again |
| the snapshot's ref transaction, before the round's record (a kill, or a hold met by the consult) | register on a verifiable snapshot whose tree holds the request | an interrupted verification | its one owner re-raises the question and runs no stage executor; a second pickup after the record changes nothing |

### Writers from different processes (lock-scope.md)

| Step | Lock it takes | What decides |
|---|---|---|
| create a condition | none | nothing: duplicates are equal records, folded by every reader |
| update a condition's record | none (last write wins) | the fold takes the latest time and the highest strike count across the key, so a lost update is repaired by the next report |
| close a condition | none (idempotent) | closing a closed one is a no-op |
| mark a task as held | the task's claim: only its holder writes | the claim |

No step has a compare-and-swap behind it and none needs one. Race spec:
`ConditionRecordRaceSpec`, two recorders of one key on real threads against the in-memory
adapter and the GitHub stand-in, asserting one folded view and that one close ends both.

## Single-owner mechanisms (mandatory)

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| The dialect's hold reading (D1) | `RoundStatus.ProviderHold` | the round's parsed events | `AgentRound` through `RoundJudgement` | the subtype-only status: a `success` line with `is_error: true` read as `Completed` | the sealed `RoundStatus` (an unhandled variant fails compilation); `ClaudeHoldReadingSpec` over the reference stream |
| The contract-to-engine result mapping (D3) | `ProviderHoldRefusal` (exception, a `RunEndingRefusal`) | a contract `ExecutorResult` | `ProgramResultMapping.failed` is the one raise of a hold an executor reported; `ProviderRoundGate` is the one raise of a refusal by a recorded condition (`ProviderHoldRefusal.byCondition`, D7), whose flag has one reader, `ClaimOutageRelease.held`; `RunExitCodeMapper` maps both to 17. The mapping's callers `ProgramStageExecutor.java:128-144`, `CheckRound.java:197`, `ResumeVerificationStageExecutor.java:113`, `ConsultResultMapping.java:64,122` take the refusal from it | none exists; the sweep greps every site that reads `ExecutorResult.failureClass()` and shows each goes through the mapping | `ProviderHoldOwnerSpec` in `:bootstrap`: `InfrastructureReason.QUOTA` and `.CREDIT` are spelled only in the dialect, the result reading, the mapping, the wire spec, the conformance kit's `QuotaHoldCase` (it judges a candidate's wire answer under the hold settings and reads no run's result) and the fold's one reading of a record's reason (D10) — never in the gate; `ProviderHoldRefusal.byCondition(` is called from `ProviderRoundGate` only and the refusal's public constructor from `ProviderHoldMapping` only, which `ProgramResultMapping` alone reaches; scan asserted reached |
| The run-ending refusal pass-through (D3) | `RunEndingRefusal` (abstract, `:domain`) | — | the eight pass-through sites task 4.1 lists, four of them `catch` clauses, `ProgramStageExecutor.inRound` and `DecisionTransition.consult` among them | the concrete type at those sites, replaced by the supertype (the classifier `OperatorPreconditionRefusals` keeps it) | `RunEndingRefusalPassThroughSpec` in `:bootstrap`: every `catch (RuntimeException` in the engine, the bindings and the stage executors is preceded by the supertype's rethrow, or is listed with its reason |
| The folded view of conditions (D5, D6, D10, D20: one condition per key and model scope) | `ProviderConditions` (the in-force question and the fold) | a tracker; the factory's accounts; a clock | the feed's selection, the round gate, the recorder, the closer | none exists | the port returns raw condition tasks only; `ProviderConditionOwnerSpec`: the port's condition operations are called from the owner's files only |
| The model-scope match (D2) | `ModelScope.covers(String modelId)`, a blank id covered by the all-model scope only | — | the round port of D18, before and after a round | none exists | the type: the port takes a `ModelScope`, never a list of strings |
| The configured model of a round (D18) | a `String`, blank when none is configured: the `model` key of the settings the round's request carries | a settings map; or a round's kind, its executor block and the executor's declaration, if any | `ClaudeDialect.java` (the launch's model, from the request's settings); the round port's implementation (from the round's kind and block) | the `instanceof String` read of the `model` key at `ClaudeDialect.java:122`, routed through the normalising side; the sweep greps `MODEL_KEY` and lists each remaining hit as a writer of the key | `RoundModelOwnerSpec` in `:bootstrap`: a read of `ExecutorSettings.MODEL_KEY` from a settings map appears in the owner only, scan asserted reached. Identity spec: for a stage round, a check and a consult — of a program executor whose declaration names a model, and of `claude` — the model the port was asked about equals the `model` key of the request the executor received |
| The round port: gate and closer (D7, D18) | before a round: a `RunEndingRefusal`, or an admission holding the open conditions read; after it: nothing | the folded view; the round's executor block and settings; the round's result | the engine's three sites that start an executor — the stage round (`TransformRound`), an executor check (`CheckRounds`), the consult (`DecisionTransition`) — each asking before the start and telling at the final result; a stage request its executor answers from the record (D19: asked of the engine's port `CheckRoundRoute`, which forwards a stage request's question to the stage chain, answered yes by `ResumeVerificationStageExecutor` alone; `SnapshottingStageExecutor` below it forwards too) and a continued pending round ask nothing | none exists | `RoundGateFlowSpec` (identity spec): under a condition covering the stage's model the fake agent's launch log stays empty, under one covering another model the round runs, a due condition is closed by the first round it covers and by no resumed verification, `RoundGateResumedVerificationSpec` (D19): under a condition covering the stage's model an interrupted verification is resumed and verified in a box and on the host, the program gets no new start, no condition changes and the run does not end on the refusal by a condition — the only road to the held marker (the D3 row's one reader) — and the stage round after a failed resumed verification is refused; `DelegatingDecoratorCompletenessSpec`: every relay of `StageExecutor` forwards the question; `ProviderConditionOwnerSpec`: `closeCondition` is called from the owner's files only; the closer asks `ExecutorOutcomeClassifier` whether a result is completed and never reads the status itself (`OutcomeClassifierOwnerSpec`) |
| The skip of a held task (D7) | the held fact of `ReadyTask` | a ready listing; the folded view | `FeedPolicy.selectClaimCandidates` (`FeedSelection`, `BareTakeClaimWalk`), the board's `EligibilityPolicy` | none exists | the claim filter and the board share one predicate, as they share `BackoffPolicy.isBackedOff`; `HeldTaskEligibilitySpec` drives both over one table |
| The round's answer file, from the factory's side (D13) | the answer document at the round's answer path (the owner takes the environment, the path and the document; it returns nothing a consumer could obtain elsewhere) | a materialized environment of an open round | the round's close in `ProgramStageExecutor.java` (a completed result whose answer reads as a decision request, before `closeRound`); the schema-enforced reply in `RoundJudgement.java` | the direct `environment.putFile(answerFile, …)` at `RoundJudgement.java:172`, routed through the owner; no other factory-side write of an answer file exists (`grep -rn "putFile(" --include='*.java' adapters/agent/src/main`: that line and `IsolationArgv.java:118`, the isolation settings file, which is listed in the gate with that reason) | `RoundAnswerOwnerSpec` in `:bootstrap`: `putFile(` in `adapters/agent/src/main` appears in the owner and the listed file only, scan asserted reached. Identity spec: the box consult row of `ProviderHoldResumeSpec` — the question the pickup re-raises equals the one the live round raised, with no second run of the program |
| The loopback WireMock of the specs (found by task 12.4) | a WireMock server bound to `127.0.0.1` on a dynamic port | — | every spec and fixture that starts a WireMock server, 67 construction sites | the default construction, which binds the wildcard address with `SO_REUSEADDR`: on macOS that bind succeeds on a port another process already listens on at `127.0.0.1`, and a localhost client then reaches that process — random "Connection reset" and stray 404s under PIT's parallel minions, more of them with this change's WireMock specs | `WireMockLoopbackOwnerSpec` in `:bootstrap`: a WireMock server is constructed in `LoopbackWireMock` (`:githubapi` test fixtures) only, scan asserted reached; the rule is `testing.md`'s |
| The feed's hold question | "may this cycle claim" | `DaemonConditions`; the folded view | `FeedCycle.held`, `FeedCycle.claimOrAbandon` | the direct read of `DaemonConditions.anyOpen` in the feed | one method composing both; `FeedHoldOwnerSpec`: `anyOpen` is called from that method only |

## Sync surfaces (mandatory)

- **Touched pair — the status taxonomy** (`ExecutionResult` ↔ the contract's `Status` and
  `FailureClass`): unchanged. D2 adds no status and no class, and the two reasons stay on the
  contract side; the registry row needs no edit.
- **Touched pair — `KitCase` ↔ `executor-run.sh`**: the conformance kit gains a case for a
  result carrying `quota` with a reset instant and a scope; both ends change in one task.
- **Touched pair — `TakeEngineExecution` ↔ `TakeContainerEngineExecution`, and the resume
  twins**: no mirrored edit. The hold leaves both media as an exception before either builds an
  outcome (D3), and the one classification is `ClaimedRunFailureDispatch`'s.
- **Touched pair — `TaskSummaryAssembler` ↔ `SummaryAccumulatorListener`**: `ProviderHeld` has
  no summary, as the two released-claim variants have none; both ends return nothing for it.
- **Touched pair — the ledger and snapshot mappers**: not touched (NG10: no ledger line, no
  snapshot section).
- **New parallel implementation — the two tracker adapters**: the condition operations are
  written twice, in the GitHub adapter and the in-memory one. They share no classpath by design
  (`:adapters` and `:adapters:github`), and their binding is the port contract suite, which
  gains one link, `TrackerConditionContract`. No `Kept in sync with` marker is owed: the suite
  is the shared abstraction of a port's adapters.
- **The held fact, read twice** (D17): the in-memory adapter reads "no claim followed" from the
  claim entry its thread keeps, the GitHub adapter from claim epochs, since its claim comments
  are deleted. One rule on two media with no shared classpath; the binding is the contract
  suite's held-marker link, whose fixture returns a task as production does (a claim through the
  port, a release, a stale-claim removal), so the GitHub rule is exercised on the thread it
  really meets.
- **New second medium for a hold on the feed**: daemon conditions (memory, probe-closed) and
  provider conditions (tracker, time- or human-closed) both answer "may the feed claim". They
  are two rules, not one rule twice: different truth owners (the daemon's setup, an account),
  different closing rules. The shared part — the feed's one question — has one owner (the last
  row above).
- **Second writer of a round's answer file** (D13): the runner writes a schema-enforced reply to
  the round's answer path, and the round's close now needs the same write for a request stated in
  a result. Shared abstraction, by the rule of two: one owner in `:adapters:agent`, which both
  call; no declared pair.
- **Touched pair — the two round-close rules** (`ProgramResultMapping.closeOf` in a box,
  `SnapshottingStageExecutor` on the host): left as they are, and they differ by design — the
  host snapshots a completed round with no question only, so a host round that asked is run
  again after a stop before its record. D13 does not move the host onto the box's rule: a host
  round's answer path lies outside the working copy, and committing it is the work NG1 defers.
- **Third skip-by-fact filter**: abort backoff, the WIP limit, and now the held fact, each in
  the claim filter and the board. The held predicate is written once and called by both, as the
  backoff predicate is.

## Risks / Trade-offs

- A factory that left the account at `default` while sharing a tracker with a factory of another
  account is held by the other's condition → the condition task's text names the setting; the
  cost is idle time, never wrong work.
- A condition task can be created or closed by anyone who may edit issues and labels → the same
  trust as the ready label; a forged one only holds (NFR-S1), a wrongly closed one costs one
  rejected round and a strike.
- A rejected event may be wrong (the vendor fixed one such report) or the limit may be lifted
  early → a human closes the condition; nothing probes.
- The usage of a cut round is not on the branch (D12) → it is in the log and the ledger line.
- A hold on a subagent's model, or on a round with no configured model, is met reactively: one
  rejected round, then the condition holds the rest (NG11).
- Mixed versions: an instance older than this change does not read conditions and ignores the
  held marker → it claims the task and escalates as today; upgrade the instances of one tracker
  together.
- On the host a stage round that asked is not snapshotted, so a hold met by its consult costs
  one more run of that stage round at the next pickup (once per hold: the held task is skipped
  while the condition is in force) → accepted with NG1; in a box D13 re-raises the question
  instead.
- A held round's unverified snapshot is local until the next closing push (D14) → another clone
  resumes from origin and runs the round again, as after any round killed in its executor.
- A held task waits for the reaper before another account's factory can take it (NG13). How
  long is the `claim-heartbeat` capability's, not this change's: `Tracker.release` drops the
  claim and moves no state, and the reaper times what is left by its shape
  (`StalenessMemory.thresholdNanos`) — a live claim going stale after the claim TTL where the
  release writes nothing (GitHub, `GithubCorrespondence.release`), a dead claim after the window
  grace where it drops the marker (in-memory, `InMemoryWriteOps.release`). M4 was first worded
  "after the claim TTL", which is one of the two; the flow spec of task 12.2 runs on the
  in-memory adapter and measured the other. *Alternative rejected:* make the in-memory release
  keep a live claim — it changes the shape a released task freezes in, which the kill-point
  matrix pins as `ClaimAbandoned`, to fit one metric's wording. The two adapters ending a
  release in different shapes is `add-claim-return`'s to remove, with the release's return.
- A condition task's title shows the reset time in the zone of the factory that recorded it,
  with UTC beside it → factories of one account in different zones rewrite the title in their
  own zone; the record's instant is the same, and nothing reads the title.
- The plugin API changes a record (`ReadyTask`) → a pre-1.0 MINOR bump with the baseline
  regenerated and the break named in the module's build script, as fifteen earlier moves were.
- The size of the change. Cut line if it overruns: the model scope (the round gate for a
  model-scoped condition, the held fact and its skip) can follow as its own change; without it
  every condition is treated as covering all models, which the claim hold alone serves.

## Migration Plan

Additive on every wire: an older reader ignores the two result fields and reads the new reason
tokens as no reason (the contract's rule). The GitHub adapter provisions one more label at
startup, as it does the four. No stored state is migrated. Rollback is the previous build:
open condition tasks are then ordinary issues nobody reads, and may be closed by hand.
