# Proposal: add-subscription-limit-gate

## Why

A round that ends because the model provider's account ran out of quota is not recognised, and
it ends in one of two wrong ways. Facts verified in code on 2026-12-06:

- The Claude Code CLI reports a subscription limit as a stream line `rate_limit_event` with
  `status: "rejected"`, a reset instant and a limit type, and ends the stream with a result line
  `subtype: "success"`, `is_error: true`. The adapter reads neither: `StreamJsonLine` has no
  `is_error` field, an unknown line type is skipped at DEBUG, and `ClaudeDialect.status` reads
  the subtype only.
- When that result line carries a `result` key, a stage round counts as completed with a
  malformed answer: every attempt of the stage burns against the same limit, and the limit
  sentence is fed to the gnome as a finding. When it carries none, the round is
  `failed/infrastructure` and the task parks for a human. A judge check ends "cannot verify" and
  parks in both shapes.
- Nothing returns such a task to work. The operator who is away for eight hours finds every
  task the daemon claimed during a two-hour limit parked, each waiting for a hand.

The limit is a fact about a provider account, shared by every round of every factory instance
that runs under it. It is neither a property of the task nor of one process, and several
instances — on one account or on several — must agree on it by simple rules.

## What Changes

- **ADDED**: recognition of a **provider hold** in the Claude dialect — a quota with its reset
  instant and the models it covers, from the CLI's typed event; and a result line flagged as an
  error is a broken round, whatever its subtype.
- **ADDED**: two infrastructure reasons in the executor contract, `quota` and `credit`, with an
  optional reset instant and an optional model scope, so any executor can report a hold in the
  factory's terms.
- **ADDED**: a provider hold is not a verdict — no attempt burned, no escalation, the round not
  recorded; the run ends on a typed result and the task goes back to the queue with a note.
- **ADDED**: the **condition task** — one factory-written record in the tracker per provider
  account, saying what is held, for which models and until when. Factories of that account read
  it before a claim and before a round; factories of another account ignore it. It is closed by
  the first successful round after its time, or by a human at any moment.
- **ADDED**: a round a box closes as completed keeps the question it raised on the branch,
  whichever executor ran it — so a hold met by the consult on that question, or a kill there,
  loses no question (found by this change's own resume specs; the loss predates it).
- **ADDED**: three consecutive resumptions that meet a hold again call a human, once per
  account.
- **ADDED**: tracker port operations for condition tasks, their GitHub and in-memory adapters,
  and a fact on the ready listing naming the condition a task waits on.
- **ADDED**: exit code 17 for `take` and `run`, an optional operator setting naming the account
  of an executor, the glossary terms **provider hold** and **condition task**.

No provider request is ever made to learn whether a hold has ended.

## Goals

- G1: no stage attempt is burned by a provider hold, in any role.
- G2: no task waits for a human solely because a provider account hit a limit that resets by
  itself.
- G3: a hold is recorded once per provider account, and every factory instance of that account
  acts on the same record without a request to the provider.
- G4: a task stopped by a hold is resumed by any instance whose account is not held, and by the
  held account's instances once the hold ends.
- G5: a human ends a hold for every waiting task with one action in the tracker.

## Non-Goals

- NG1: committing and pushing the work of a broken round on the host. A host round that fails
  leaves the gnome's work uncommitted in the worktree; another instance cannot continue it, and
  the loss of the host loses it. Pickup condition: the first change that must resume a
  host-mode task stopped mid-round on another instance, or the first reported loss of such work.
  The operator has queued it as its own change after this one.
- NG2: keeping the partial work of an interrupted verification — a judge's notes on what it has
  checked, the results of checks that passed before the cut. The `verdict` role is read-only by
  specification, and reusing a previous judge's notes is a trust decision. Pickup condition: the
  first change that lets a check or a judge round write a durable intermediate result, or a
  measured stage whose attempts were lost to a judge's own bound a second time.
- NG3: keeping a task taken by hand on the factory that took it. A task claimed through
  `take <ref>` without the ready label is invisible to `serve`, but every return the factory
  makes itself adds that label. Pickup condition: the first change that adds a way for the
  factory to return a task to the queue (this one adds none: the return is the existing release),
  or the operator's decision on tasks taken by hand.
- NG4: letting the CLI wait out a limit by itself (`CLAUDE_CODE_RETRY_WATCHDOG`). Pickup
  condition: a measured loss of a round's context to a hold shorter than the round's own bound.
- NG5: a durable waiting state for a condition the task itself owns (a dependency on another
  change's merge, a long external check). Pickup condition: the first pending wait that holds a
  slot longer than the pending ceiling.
- NG6: provider outages, overload and expired credentials as conditions. They stay broken
  rounds and escalate; after FR2 they no longer burn attempts. This re-defers the outage half of
  NG6 of `add-decision-arbiter`. Pickup condition: the first dialect that reports a typed outage
  or credential category the factory can act on without a probe.
- NG7: automatic return of a task parked on a `describe` failure (NG15 of
  `define-executor-contract`). This change returns no parked task: a held task is never parked.
  Its pickup condition is restated unchanged: the first change that returns a parked task to
  work without a human, for any cause, or an operator returning such tasks by hand after one
  image fix for the second time.
- NG8: learning the account from the provider. No executor can report it today, and `describe`
  runs only inside a claimed run (NG11 of `define-executor-contract`). Pickup condition: the
  first executor that can name its account before a claim.
- NG9: tracking or stopping paid usage beyond the plan ("extra usage"). It is the account
  owner's setting and ends at the prepaid balance.
- NG10: a snapshot or dashboard section for provider conditions. The condition task in the
  tracker is the operator's view. Pickup condition: the first report of an operator who could
  not tell from the dashboard why the feed was idle.
- NG11: limits hit by a subagent on another model than the round's configured one, and a round
  whose model is not configured: the factory acts on the configured model only.
- NG12: the egress refusal of a verdict built-in's operator connection as a typed run-ending
  result (NG9 of `migrate-verify-to-executor-contract`). This change builds that road for a
  provider hold only. Its pickup condition is restated: the first operator report of several
  tasks escalated by one refused check connection.
- NG13: an immediate return of a held task. The claim is released as today and the task is
  claimable once the reaper has returned it — after the claim TTL on a tracker whose release
  writes nothing (GitHub), after the reaper's window grace on one whose release drops the claim
  marker (the in-memory adapter). Pickup condition: `add-claim-return`, whose release owner
  already covers the typed-result arm.
- NG14: budgets declared in the law (NG12 of `define-executor-contract`, `add-usage-budgets`),
  and recognition of a hold in dialects other than Claude's: the contract carries it, each
  dialect maps its own format when it is written.

## Users & Scenarios

- U1: an operator away from a `serve` daemon. The account hits its five-hour limit; the daemon
  stops claiming, the interrupted task keeps its work, and after the reset the daemon continues
  by itself. The tracker shows one condition task saying which account, until when.
- U2: a team with two accounts and two daemons. One account is held; the other daemon takes the
  interrupted task at once and finishes it.
- U3: an operator whose weekly limit covers one model. Stages on other models keep running; a
  task whose next round needs the held model waits.
- U4: an operator who resets the limit by hand, or tops up an API key. They close the condition
  task; every waiting task of that account continues.
- U5: an operator running `take <ref>` or `run`. The command ends with its own exit code and a
  message naming the account, the limit and the reset time.

## Requirements

### Functional

- FR1: the Claude dialect reports a provider hold when the CLI's stream carries a rejected
  rate-limit event: reason `quota`, the event's reset instant when present, and the model scope
  its limit type names (none for an account-wide limit); and reason `credit` when the stream's
  typed error category is the billing one.
- FR2: a result line flagged as an error is a broken round whatever its subtype — never a
  completed round.
- FR3: the executor contract's infrastructure reasons gain `quota` and `credit`; a result with
  either may carry a reset instant and a model scope; an executor may report them in its own
  result file.
- FR4: a provider hold is not a verdict, in the roles `transform`, `verdict` and `decision`: the
  round is not recorded, no attempt and no decision budget is spent, nothing escalates, and the
  run ends on a typed result.
- FR5: the factory that meets a hold records a condition task for the executor and its account
  — reason, model scope, reset instant, the instance that recorded it — or updates the open one.
- FR6: a condition is in force for a factory while it is open, names an executor the factory's
  pipeline uses and the factory's account for it, and its time has not come; one with no time,
  or with a called human, is in force until it is closed.
- FR7: `serve` and bare `take` claim nothing while a condition covering every model is in force.
- FR8: before a round starts, a round whose executor, account and configured model an in-force
  condition covers is not started; the run ends as FR4 states and the task is marked as held by
  that condition.
- FR9: a ready task held by a condition is skipped by a factory for which that condition is in
  force, and is claimable by every other factory; an interrupted task is still taken before a
  fresh one.
- FR10: a condition task is closed by the factory after a round it covers completes, and by a
  human at any time; the factory makes no provider request to learn whether a hold has ended.
- FR11: when a resumption after a condition's time meets a hold again, the condition is updated
  and counts one strike; at three strikes with no success between, the condition calls a human
  and stays in force until a human closes it.
- FR12: the account of an executor is named by an optional operator setting and is `default`
  otherwise; a condition task carries no credential and nothing derived from one.
- FR13: an explicit `take <ref>` consults no condition; a hold its rounds meet is recorded as
  FR5 states, and a covered round it completes closes the condition as FR10 states.
- FR14: `take` and `run` exit 17 when a provider hold ends the run; `run`, which has no tracker,
  records no condition.
- FR15: a condition task is never a task: no listing reports it, no claim takes it, and
  `take <ref>` naming one refuses.
- FR16: the tracker port offers condition tasks to every adapter — list the open ones, record
  one, close one, call a human on one, mark a task as held — and the ready listing reports the
  condition a task is held by.
- FR17: a round a box closes as completed carries the decision request it raised on the branch,
  whichever executor ran it and however that executor stated the request: a pickup that finds
  the round's snapshot raises the same question without running the round again.
- FR18: the list of exit codes `run` and its sibling commands may return names every code they
  return, and its test fails on a code outside the list — 9, 15 and 16, returned since
  `harden-verification-integrity`, join 17 in it.
- FR19: a returned task is always the feed's first claim candidate while one is eligible: the
  head-zone pick is drawn among the returned candidates when any exists, and among the fresh
  ones only when none does. The pick crossed that boundary before this change, so a returned
  task led only by chance; M3 and M4 rest on it.

### Non-Functional Reliability

- NFR-R1: the hold follows the crash-consistency ordering: the condition is recorded before the
  task is marked and released, every kill window freezes a state the next pickup names, and a
  second recording of the same hold changes nothing.
- NFR-R2: two instances recording one hold at the same moment converge: every open condition of
  one executor and account is read as one, and closing closes them all.
- NFR-R3: a task stopped by a hold resumes from its branch on any instance, with the attempt
  number it had and, when the stopped step was the consult on a round's question, with that
  question; a pickup still under the hold records nothing — no attempt, no stop, no consult.
- NFR-R4: a condition's time is compared with the factory's clock plus a fixed margin, so a
  clock that runs behind does not resume early.

### Non-Functional Observability

- NFR-O1: an instance writes one operator line when a condition first holds it, naming the
  executor, the account, the limit, the models and the time, and one line when it stops being
  held; no line per feed cycle.
- NFR-O2: a task stopped by a hold carries a note a human can read: what held it and until when.

### Non-Functional Security

- NFR-S1: a condition task's content and the CLI's limit text are untrusted text; a condition
  can only hold work, never grant it: no field of it reaches a prompt, a command or a claim
  decision other than "wait".

### Non-Functional Cost

- NFR-C1: no round is started, and no provider request is made, for a round a condition in force
  covers; zero requests are made to probe a hold.

### Non-Functional Performance

- NFR-P1: reading the conditions costs one tracker read per feed cycle and none per ready task.

## Operator Experience Criteria

- UX1: the tracker shows one open condition task per limit that holds an account, whose title
  names the executor, the account, the limit, the models it covers and the reset time, and whose
  text says how to end it.
- UX2: closing that condition task is the whole action that tells every factory the hold is
  over.
- UX3: a stopped task shows a note, not a park: its label is the ready one, and no escalation
  comment asks for a decision.
- UX4: `take` and `run` print the account, the limit and the reset time in the operator's time
  zone and in UTC.

## Success Metrics

- M1: in a scripted scenario where the fake agent reports a quota on every round, a stage with
  an attempt limit of 3 ends with 0 attempts burned and 0 escalations.
- M2: with two factories on one account and ten ready tasks, a recorded hold costs 0 claims on
  the second factory and 0 agent launches on either until the condition is closed or its time
  comes.
- M3: after the condition is closed, the interrupted task is the first one claimed and reaches
  its next round with the attempt number it had.
- M4: a factory on another account claims the interrupted task on its first feed cycle after
  the reaper has returned it (NG13 names when that is).
- M5: 0 provider requests are made by the factory while a condition is in force (counted on the
  fake agent's launch log).

## Open Questions

None that changes the specifications. One measurement is a task: the stream the CLI writes for an
API key with an exhausted balance, to confirm the billing category FR1 names.

## Capabilities

### New Capabilities

- `lifecycle/provider-conditions`: the condition task — what it records, when it is in force and
  for whom, how it holds claims and rounds, how it is closed, the strikes and the call to a
  human.

### Modified Capabilities

- `executor/wire-contract`: the infrastructure reason vocabulary gains `quota` and `credit`, with
  a reset instant and a model scope.
- `executor/claude-dialect`: recognition of a provider hold; an error-flagged result is broken.
- `pipeline/stage-engine`: a provider hold is not a verdict; a covered round is not started.
- `git/git-task-persistence`: a verifiable round close in a box carries the round's decision
  request.
- `tracker/tracker-port`: the condition-task operations, the held fact of the ready listing, and
  "a condition task is never a task".
- `tracker/github-tracker`: the condition task as an issue with its own label and record.
- `tracker/tracker-take`: exit 17; explicit and bare `take` under a condition.
- `serve/factory-serve`: the feed holds claims and skips held tasks.
- `observability/tracker-board`: the Ready column's held annotation, its count and JSON fields,
  and the third list call that reads the open conditions.
- `cli/manual-run`: `run` ends on a provider hold with exit 17; the list of codes names 9, 15
  and 16, which the commands already return.

## Impact

- `adapters/agent` (the Claude dialect's line binding, status and result mapping),
  `executor-contract` (two reason tokens, two optional result fields), `domain/engine` (a
  run-ending refusal shared with the runtime-disk one, a gate before a round),
  `gnomish-plugin-api` (five port operations and one `ReadyTask` component — a breaking record
  change, so a MINOR bump with the baseline regenerated), `adapters/github`, the in-memory
  tracker, the port contract suite in `test-fixtures`, `application` (feed selection, take
  result and its five sinks, exit codes), `bootstrap` (wiring, architecture specs), the fake
  agent's scenario library.
- Builds on `add-decision-arbiter` (archived 2026-12-08): FR3 extends the vocabulary its FR11
  introduces, the `executor/wire-contract` delta modifies the requirement it added, and the
  `decision` role of FR4 exists only with it. This change takes up its NG5 for a provider hold
  (a stage round resumed without a human) and the limit half of its NG6; the placeholder's Q7,
  which that NG6 cites, is answered by FR1 and FR3.
- `add-claim-return` (unarchived): no ordering is required; NG13 names what it brings.
- `add-tracker-task-hierarchy` (unarchived) also adds a fact to the ready listing and an issue
  creation to the GitHub adapter; whichever lands second reuses the first one's issue-write
  code and extends the same contract-suite chain.
- Documentation: `docs/glossary.md`, the operator guides for `serve` and for the tracker labels,
  the adapter author guide (whose operation count is already stale).
