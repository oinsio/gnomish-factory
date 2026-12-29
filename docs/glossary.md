# Glossary

The normative dictionary of the project's ubiquitous language. If a term is
here, code, specs, docs, and discussions use it with exactly this meaning and
name — a domain class, port, or field carrying a different name for a glossary
concept is a bug. Terms are grouped by bounded context: a term's definition
holds within its context. The usage rules ("No jargon" invariant, adding new
terms) live in `.claude/rules/process-invariants.md`.

## How to read an entry

**Term** — definition. Optional parts: *Not:* — a boundary or counter-example;
*Never:* — banned synonyms that must not appear anywhere, discussions included;
*Legacy:* — a name the code or an older document still carries for this
concept, with where it stands. A reader who meets it reads the term. New text
never uses it, and the change that renames the last holder deletes the part.

## Core

- **Factory** — the orchestrator process: takes tasks from the tracker, runs
  pipeline stages, pushes results. Instances are stateless and interchangeable.
- **Gnome** — the AI agent working on one task inside the factory's pipeline.
  *Not:* the agent CLI tool itself (that is a mechanism the gnome runs on).
- **Task** — the unit of work taken from the tracker; owns a task branch and a
  state file. *Never:* issue, ticket (those are tracker-adapter internals).
- **Tracker** — the external task coordination system behind the tracker port
  (GitHub built, in-memory reference for tests, Jira planned).
- **Instant source** — the one source of the current instant every component
  reads "now" through: the JDK's `java.time.InstantSource`, never a
  project-owned type. Production builds exactly one, in the composition root
  (it is the clock of the **time equipment**); specs build the virtual one
  (`VirtualClock`). A component that stamps state and measures an interval
  about that state does both on the same instant source. Wall time only:
  elapsed time measured for its own sake reads the monotonic source
  (`System.nanoTime()`, `MonotonicTime`). Introduced by
  `supervise-daemon-loops-and-embed-dashboard` (design D16, D17); the
  reasoning is ADR 0014. Type: `InstantSource`. *Not:* `java.time.Clock`,
  whose zone and tick surface no component needs. *Never:* clock port,
  domain clock.
- **Time equipment** — real time's two seams as one value: the current instant
  (a `java.time.InstantSource`) and waiting (the `Sleeper` port), with the two
  computations only the pair can do — the time *remaining* until a deadline and
  a sleep *until* one. Every policy built from time (a retry, a loop's wait, a
  poll deadline, a box's exec stamp) takes it whole. The composition root builds
  the real one exactly once, and only `:bootstrap` can construct the real
  sleeper; specs build the virtual one (`VirtualTimeEquipment`), whose sleeper
  advances its clock. Introduced by `supervise-daemon-loops-and-embed-dashboard`
  (design D20); the reasoning is ADR 0014. Type: `TimeEquipment`. *Not:* a clock alone — a component that
  only reads the instant and never waits takes the `InstantSource`. *Never:*
  clock and sleeper pair, system defaults.

## Task coordination

- **Claim** — the tracker-visible record that a factory instance holds a task.
- **Instance id** — the identity of one running factory process,
  `<project>-<instance name>-<suffix>`: the registered clone's project, the
  configured `factory.instance-name`, and a random six-character suffix that
  keeps two processes under one name apart. One per process: a single bean
  generates it once, and every reader of the process — the claim and every
  tracker marker, the board and dashboard readers, the **box stamp** of every
  box the process creates, and the sweep's **ownership verdict** — reads that
  same value through `ProjectScope.instanceId()`. A restart is a new instance,
  so the claims of an earlier process are never adopted. Type: `InstanceId`,
  built by `ProcessInstanceConfiguration` (one id per process since
  `harden-verification-integrity`, design D14; it was minted per command
  before). *Not:* a lock or a registry entry — claim races are decided by the
  tracker, never by the id.
- **Lease** — the claim's liveness contract: it must be re-asserted by beats
  or it goes stale (ADR 0002).
- **Beat** — one heartbeat: a PATCH to the instance's own claim comment,
  carrying human-readable progress.
- **Beat timing** — the two durations one heartbeat runs on: the beat
  interval and the lost-detection threshold, how far the claim's last
  confirmed beat may fall behind before its holder stops writing. The
  threshold is a multiple of the interval and means nothing without it, so
  the two travel as one value that refuses a threshold shorter than the
  interval. Type: `BeatTiming`, derived from configuration in one place,
  `LeaseThresholds.beatTiming`. *Not:* the reaper's stale-claim TTL, which
  an observer measures on another instance's claim.
- **Stale claim** — a claim whose version stayed unchanged for a TTL measured
  on the observer's own clock; eligible for takeover. *Not:* judged by
  comparing timestamps across instances.
- **Reaper** — the standing duty that finds stale claims: each tick it lists
  the open tasks, checks every `Working` claim against the TTL, and returns
  stale-claimed tasks to `Ready`. It never claims a task for itself.
- **Zombie** — a former claim holder whose lease went stale (or was reaped)
  while its process may still be running; its writes are stopped by the fence,
  not by asking it to stop.
- **Fence** — a mechanism that stops a stale holder's writes. Two of them, one
  per medium: on the branch, the **fast-forward-only push** — the task branch
  is never force-pushed, so a push from a tenure a newer one has superseded is
  refused by the remote; at the tracker, the **round-boundary revocation
  check** — a holder re-verifies its claim at each round boundary and writes
  nothing past it while the claim cannot be confirmed as its own. *Not:* a
  reader comparing a **claim epoch** it finds on the branch against the one it
  was just issued — artifacts of earlier tenures are history, and that
  comparison yields false positives, never a fence.
- **Delivery fence** — the check that the task branch tip is on `origin`
  before a signal that depends on it is sent: verify the remote tip, push,
  one bounded re-attempt, then a delivered/undelivered verdict. Used before a
  park's tracker write and before an external check's poll loop. *Not:* the
  **Fence** above — that one stops a zombie's writes, this one makes sure a
  reader on another machine can see what a signal refers to. A delivery fence
  never blocks the thing it guards: an undelivered verdict is surfaced, not
  raised.
- **Touchpoint** — a point where an instance already has a task in hand and
  can therefore reconcile its replication for free: resume start and a run's
  terminal boundary. Deliberately not a timer or a daemon — the next instance
  to touch the task is the delivery vehicle for a push an earlier one lost.
- **Park** — stop a task for a human (escalation or a manual checkpoint) and
  record the stop durably: `take` and `serve` record the outcome on the task
  branch and set a waiting tracker status; `run`, which has no tracker, parks
  on its branch only — the recorded outcome, no tracker status — and exits 10
  or 11. Either way any instance resumes from the branch. **Release** — give the claim up without moving the task's status; the reaper
  returns it to Ready once the claim is stale, and only then may any instance take
  over.
- **Escalation** — handing a task to a human via tracker status, with the
  findings history attached; in `run`, via exit code 10 and the report on
  stdout, answered by `--resume --decision`.
- **Decision** — a reply, a human's or the **arbiter**'s, recorded for a task
  on its task branch: a free-text body, carried verbatim, with the stage it
  pertains to, its author and its time. A decision that answers a
  `decision-request` answer also records the question it answers and that
  question's options, in the decision commit that carries the reply, so every
  later round's briefing renders the question, the options and the reply
  through the one briefing renderer, from the branch record alone, on any
  instance. A decision that answers no request (a reply to another escalation,
  or one recorded before decisions kept their question) renders as author and
  body. Type: `Decision` (its question: `answers`). The question introduced by
  `extract-agent-round-runner` (design D4 as amended 2026-11-21). The
  **arbiter** tier authors decisions too, built by the same one builder
  (`DecisionBuilder`) and appended through the same port: the author value of
  such a decision is the registry name of the executor the consult ran on
  (`claude@built-in`), never the word "arbiter" — a report that prints
  "arbiter" derives it from the participant's role `decision`. Every decision
  carries a **decision scope** and may name the earlier decision it supersedes
  by its *number*: its position in the task's append-only decision list,
  counted from one, which the text of `gnomish status` prints at the head of
  each decision's line. A human's reply whose first non-blank line, the
  whitespace around it dropped, is `Supersedes: #<n>` is recorded superseding
  record `n` (the body stays the whole reply, the line included); any other
  such line beginning with `supersedes`, letter case ignored — a number naming
  no earlier record, `#0`, `Supersedes:#3`, text after the number — is recorded
  superseding nothing, with one `[GF202]` warning naming the task and the line.
  An arbiter's decision supersedes nothing. A decision may also give a
  **signal**: a human's by the first line of the reply, an arbiter's by its
  choice of a law's **consult option**. No other text of a body is read as a
  directive. A superseded decision stays on the record, is no longer rendered
  into briefings, and is marked `superseded by #<m>` in the status text, `m`
  the earliest record that names it. Arbiter authorship, scope and supersede
  introduced by `add-decision-arbiter` (design D7, D8; FR9). *Not:* an
  **approval**, which consumes a gate; nor a command to the gnome — decisions
  are context.
- **Decision scope** — how far a **decision** reaches into later rounds'
  briefings: `stage` (only the rounds, checks and consults of the stage it
  was made in) or `task` (every later round of the task). An **arbiter**
  decision takes the scope its stage's `decisions.scope` key names (`task`
  when the key is absent), read when the consult is issued; a human's
  decision is always `task`. A record with no scope, or with a scope token
  the reader does not know, reads as `task`, so decisions recorded before the
  field existed keep their meaning and a decision is shown too widely before
  it is lost. The briefing renders only in-scope, not superseded decisions.
  Introduced by `add-decision-arbiter` (design D8 as amended 2026-12-07;
  FR9). *Not:* a permission scope or a tool policy — it bounds where a
  decision is shown, never what an executor may do.
- **Advisory decision** — a **decision** the **arbiter** authored: work
  continues on it at once, without a park or a tracker status change, unless
  the decision gives a **signal** whose transition is refused (see **refused
  transition**), and one attributed tracker note, the **advisory note**,
  announces it (the decision, its number, its author, its stage and scope, its
  rationale, the decision commit that recorded it, and the `Supersedes: #<n>`
  line that overrules it); a pickup that finds the note lost to a kill posts it
  again before the next round. The human's veto is the existing escalation
  flow: park the task and reply with a first non-blank line `Supersedes: #<n>`,
  where `n` is the advisory decision's number (its position in the task's
  decision list, counted from one); the reply is recorded as a decision that
  supersedes it. Every arbiter decision is advisory; a human's decision never
  is. Introduced by `add-decision-arbiter` (design D9; FR8). *Not:* a pending
  state — nothing waits for the human's acknowledgement, and no tracker status
  names it.
- **Recorded consult** — the outcome of one **arbiter** consult as the asking
  round's record carries it, on the round's decision-request stop: who answered
  (the registry name of the consult executor), when, and the outcome's kind
  with its texts — decided (the chosen option, the **signal** it gives when it
  is a rule's, and the rationale), could not decide (the reason) or could not
  be consulted (the reason). A choice outside the offered options is recorded
  as could not be consulted when the answer's schema refuses it, and as could
  not decide when it reaches the factory's own reading. A consult that could
  not be consulted leaves the stage's consult count unchanged. The outcome lands in the
  asking round's commit together with the round's `decision` participant entry
  and the stage's consult count, so the verdict is durable with the budget it
  spent. Recovery reads it — a pickup that finds a decided one records that
  **decision** without consulting again — and so does the escalation report,
  which lists it as the request's consult history. Absent when no consult was
  issued (no arbiter, or the cap was reached). Type: `RecordedConsult`.
  Introduced by `add-decision-arbiter` (design D12 as amended 2026-12-07; FR5,
  FR6, NFR-R1). *Not:* the consult's usage — the `decision` participant entry
  is its one carrier; nor a **decision**, which only a decided consult
  produces.
- **Consult option** — one answer the **arbiter** may choose, with its origin.
  The gnome's options are the texts of its `decision-request` answer. The law's
  options are added by the stage's transition rules that list `arbiter` as a
  source: the rule's option text, and the signal that choosing it gives. A
  gnome's option that reads like a rule's is the rule's, and the list keeps it
  once. When every option of the gnome repeats one rule's, the repeats stay,
  because a request holds at least two options, and choosing that text still
  gives the rule's signal. The list is made once, when the round's request is routed at a stage with
  an arbiter, and the consult, the round's record, the decision and the park
  report all carry that one list. Types: `ConsultOption` (`Gnome`, `Law`) and
  `ConsultOptions`; on the branch and in the status document the law's options
  are the array `lawOptions` beside `options`. Introduced by
  `add-signal-transitions` (design D8, D16; FR9, UX3). *Not:* a signal a human
  may give, which the park report prints as a `Signal:` line.
- **Refused transition** — a **signal** whose **signal transition** was not
  taken, because it would exceed the **rule limit** or the **task limit**, or
  because the **no-progress exit** stopped it. The record holds the rule, the
  **signal source** and the findings the signal carried. A **decision**'s
  signal carries no findings, so only a limit can refuse it. The commit that
  records the signal, the round's or the decision's, records the refusal with
  the position unchanged, and it stands until the task's next round or its next
  stage visit. The task then parks with the escalation `TransitionStopped`,
  which names the reason. A pickup before the park asks the law again from this
  record, so under an unchanged law it raises the same stop with no second
  round and no second consult. Type: `RefusedSignal`. Field:
  `refusedTransition` of `state.json`. Introduced by `add-signal-transitions`
  (design D11; FR7, FR9, NFR-R2). *Not:* the **pending signal** of a gate,
  which waits for an approval.
- **Abort fuse** — the bound on infrastructure aborts a task may accumulate
  before it is quarantined: the abort protocol (the handler that releases or
  parks an aborted task) together with its threshold *K*, carried as one
  value because the protocol is never run without the threshold. Type:
  `AbortFuse`, a member of the **slot wiring**. *Not:* the
  stage attempt limit, which counts quality failures.
- **Abort trigger** — what tripped one infrastructure abort, as one value: the
  recovery-cause category the attempt spends from, and the live exception
  when the trigger still holds one (an uncaught take-run crash) or none (an
  engine `Aborted` outcome, whose cause is a string the domain already
  rendered). Built only through its two factories, so no caller assembles
  the nullable by hand; handed whole to the **abort fuse**, the one entry into
  the abort protocol from a take run. Type: `AbortTrigger`. *Not:* the
  abort's outcome (release or park) — that is the protocol's decision.
- **Terminal transitions** — one run's park and finish steps as one value: the
  branch-side steps of a park and of a completion, built together by the
  run's engine execution from that run's closures and handed together to the
  slot's outcome dispatch, which routes each terminal outcome into one of
  them. Valid for one dispatch; the dispatch never keeps it. Introduced by
  `supervise-daemon-loops-and-embed-dashboard` (design D22). Type:
  `TerminalTransitions`. *Not:* the dispatch itself, which is fixed for the
  slot's lifetime.
- **Resume** — any instance continuing a task from its branch and state file;
  requires no hand-off from the previous holder.
- **Pickup** — one handling of a task by one factory process, from taking it
  (a claim under `take` and `serve`, the start of `run`) to its terminal
  result. It is the middle of the three scopes an operator-facing number
  belongs to: a **stage visit** (the **attempt** counter), a pickup, or the
  task.
  A task delivered after an escalation and a resume has had two pickups, and
  each spends its own part of the task's usage: the task's totals at the
  terminal result less the totals the pickup's first engine run started from
  (a pickup in which no engine ran has spent nothing). A field or a log key
  names its scope: `stageAttempts`, `pickup…`, `task…`. Introduced by
  `fix-untruthful-operator-reports` (design D1). *Not:* a **claim tenure**,
  which is defined by a claim that `run` lacks. *Never:* run (the `run`
  command and the ledger's drain run own it), tenure, visit (the visit of a
  stage).
- **Order** — the resolved description of the work one invocation performs,
  handed to the runners as one value. Built by each entry point from its own
  parsed arguments plus the loaded pipeline definition; two kinds, **run
  order** and **take order**. *Not:* the parsed command line (`RunArguments`,
  `TakeArguments`) — those are flags before validation, an order is the
  instruction a runner acts on.
- **Run order** — the order both manual `run` and tracker-driven `take` /
  `serve` carry: the clone directory, the `--base` override (if any), the
  pipeline definition and the discard-work flag. Type:
  `RunOrder`. Carries no tracker, task or instance identity — manual runs have
  none.
- **Take order** — the tracker-driven order: a run order plus the claimed
  task, the tracker it was claimed through and this instance's identity. The
  one place the claimed task's identity (its ref and task id) is derived.
  Built only after the claimed task is fetched. Type: `TakeOrder`.
- **Slot wiring** — the equipment one take slot works with: the run assembly,
  the task-git capability set, the registered clone, the task-id MDC key, the
  **abort fuse**, the credential variable names to scrub, the container
  support seam, the **claim tenure**, the trusted base tier and the root's
  terminal-write retry. Its one method beyond accessors,
  `outcomeDispatch()`, builds the slot's outcome dispatch (`TakeOutcomeDispatch`)
  over its own retry and abort fuse — the dispatch's only construction site,
  shared by every run of the slot, which hands it its **terminal
  transitions** per run (`supervise-daemon-loops-and-embed-dashboard`,
  design D22). Type: `SlotWiring`. Its lifetime is what separates it from the order: an order
  describes one invocation's job and is passed as a parameter, while the
  wiring is fixed for as long as the slot exists — built once per `take`
  invocation, or once per `serve` daemon and shared by all its slots — and is
  held as fields by the components that use it. *Not:* the order, and not a
  composition root's argument list — it is built only after the tracker is
  provisioned.
- **Bound tracker** — what one `take` or `serve` invocation has bound once its
  tracker is provisioned: the pipeline definition, the trusted base tier, the
  tracker configuration, the adapter factory, the live tracker (in `serve`,
  the health-wrapped one) and this instance's identity. Type: `BoundTracker`.
  Membership rule: a member exists only once the tracker is provisioned and
  stays fixed for the whole invocation; it constructs no collaborator. It sits
  between the other two values: unlike the **take order** it holds no fetched
  task, so it exists before any task is claimed; unlike the **slot wiring** it
  is not equipment — it is what the wiring and the dispatch chain are built
  over. *Not:* the order, and not the slot wiring.
- **Feed assembly** — the serve feed's assembly object: holds the feed's
  timing equipment (the **time equipment**, idle timing, WIP limit) as fields and
  builds one feed automaton per `serve` daemon from the per-daemon values
  (tracker, instance id, slot ledger, slot runner, dirty notifier, outage
  gate), constructing the feed's cycle and view tracker on the way. The one
  door into the automaton: its constructor is package-private and takes the
  cycle and view tracker built. Carries no decision, so it has no spec of its
  own and is exercised through the serve wiring. Type: `FeedAssembly`.
  *Not:* the automaton itself, which runs the feed cycle.
- **Eligibility inputs** — the values the feed evaluates one ready task
  against when deciding whether it would claim it now: the backoff shape
  (base and cap), the open-front count and the WIP limit. Backoff is measured
  at the board's own observation instant, which is not part of the inputs.
  Resolved once per invocation and handed whole to the board's
  model and the eligibility policy, so the board answers exactly as the take
  feed would. Type: `EligibilityInputs`. *Not:* the task's own facts (abort
  count, last abort) — those are what the inputs are evaluated against.
- **Claim tenure** — as a type, the liveness view of one tenure (one holding
  of a claim, identified by its **claim epoch**): the claim beat that keeps the
  claim alive and the claim-loss flag the beat sets when the claim is lost.
  Type: `ClaimTenure`, built only from the run's heartbeat, which owns both
  and requires the flag to be the one wired as the beat's sink. Lives as long
  as the slot wiring that carries it. It deliberately does not carry the
  claim epoch itself: the task-git capability set's epoch book is that
  value's single owner.
- **Task branch** — the git branch holding the task's artifacts and state
  file; the single source of truth for task progress. Its configuration lives
  under the `task-branch:` section of `.gnomish/config.yaml` — the `base`
  subsection (see **Allowed bases**, below) is its first member, and later
  settings of the same branch (a name-prefix override is the first named
  candidate) join it rather than becoming new root keys (D16 of
  `add-base-ref-resolution`).
- **State file** — the machine-readable task state committed to the task
  branch after every **round**.
- **Provider hold** — what an executor reports when its model provider refuses
  the request for the account itself: a `failed/infrastructure` result whose
  reason is `quota` (a usage limit reached) or `credit` (no balance left),
  with the instant the provider said the hold ends when it named one and the
  model scope it covers (empty for every model). The Claude dialect reads it
  from the CLI's typed rate-limit event, never from text. A hold is not a
  verdict: no attempt is burned, no escalation follows, the round is not
  recorded; the run ends with exit 17 and, under a tracker, the hold is
  recorded as a **condition task**. Types: `ProviderHold` (the contract's
  wire detail, and the run's facts of one hold), carried out of the run by
  `ProviderHoldRefusal`. Introduced by `add-subscription-limit-gate` (D1–D4).
  *Not:* a provider outage, overload or an expired credential — those stay
  ordinary infrastructure failures (NG6 of `add-subscription-limit-gate`).
  *Never:* quota error.
- **Provider condition** — one limit of one executor's **provider account**,
  as the factory reads it: the open **condition tasks** of one **condition
  identity** folded into one (the latest reset instant, the highest strike
  count, a called human when any called one). It is in force for a factory
  when its executor is one the factory's pipeline declares, its account is
  the factory's account for that executor, and its reset instant plus a
  60-second margin is still ahead, or it names no reset instant, or it has
  called a human. No request probes it: once its time has come it stays open
  and stops holding, and the first round it covers decides — a completed
  round closes it, a hold of its own scope renews it with one more strike,
  and the third strike calls a human. A human closing its condition tasks
  ends it at any time. One in force over every model holds every autonomous
  claim; any one in force holds a round it covers. Type: `ProviderCondition`,
  built by `ConditionFold`; whether one is in force is answered by
  `ProviderConditions` alone. Introduced by `add-subscription-limit-gate`
  (D5, D6, D7, D10, D20). *Not:* a **daemon condition** (Base ref
  resolution). *Never:* quota condition.
- **Condition task** — a tracker item the factory writes to record a
  **provider hold**: that one executor's account is held by its model
  provider. Its record names the
  executor, the account, the reason, the model scope, the reset instant, the
  strike count, the instance that wrote it and when; it is keyed by the pair
  (executor, account) and named by its **condition identity**. A human ends
  the hold by closing it. Never a task: no
  task listing reports it, no claim takes it, and a fetch of its reference as
  a task answers `Gone`. The tracker port lists, records, closes and calls a
  human on condition tasks raw (`ConditionTracker`, `ConditionTask`,
  `ConditionRecord`, `ConditionKey`, `ConditionIdentity`); folding the
  condition tasks of one identity into one condition, and judging whether it
  is in force, is core policy (`add-subscription-limit-gate`, D5, D10, D20);
  the result of that fold is a **provider condition**.
  *Not:* a **daemon condition** — that one lives in one daemon's memory and
  is closed by a probe.
- **Condition identity** — what names one provider condition: the key of a
  **condition task** (executor, account) and the model scope of the limit.
  A provider holds an account by several limits at once — a five-hour one
  over every model, a weekly one over a family — and each is its own
  condition, with its own reset instant and strikes: the condition tasks of
  one identity fold into one condition, and tasks of one key with different
  scopes are different conditions. The held fact of a task names it, so a
  task held by one limit is told apart from one held by another limit of the
  same account. Type: `ConditionIdentity`, read off a `ConditionRecord`
  (`identity()`). Introduced by `add-subscription-limit-gate` (D20).
  *Never:* condition key for the pair with its scope — the key is the
  (executor, account) half alone.
- **Provider account** — the account an executor runs under at its model
  provider, the second half of a **condition task**'s key. Named by the
  operator setting `factory.provider-accounts.<executor name>` and `default`
  when the operator named none; no executor reports it (NG8 of
  `add-subscription-limit-gate`), and no value derived from a credential is
  ever one. A condition token (`ConditionKey.isToken`); graded at startup
  against the startup law, where a name no built-in has and the law does not
  declare is a located configuration error. Type: `ProviderAccounts`, the one
  owner of the default and of the resolution (`keyOf`). Introduced by
  `add-subscription-limit-gate` (FR12, D5).
- **GitHub marker fields** — the wire form of a GitHub structural marker: the
  hidden JSON a marker comment carries, as data alone (kind, instance,
  timestamp, format version, and the optional park reason, content identity
  and claim epoch), with the codec that renders and parses it kept apart.
  Type: `GithubMarkerFields`, a Jackson record; `GithubMarkerJson` is the
  codec. *Not:* the marker itself, which is the comment on the tracker.

## Crash consistency

The vocabulary of recovery from a crash inside a multi-step transition. The
principle and the mechanisms live in `docs/adr/0003-crash-consistency.md`; the
checklist for new transitions lives in `.claude/rules/crash-consistency.md`.

- **Envelope** — the factory-owned files under `.gnomish-task/` on a task
  branch that record a task's identity (`task.json`) and pipeline position
  (`state.json`); read at the branch's **registered commit** in every medium,
  never at a tip the gnome may have written above it, and written to a working
  copy only as the staging step of the next commit. *Never:* "state directory" for
  the concept (that names the path), "worktree state" (a working copy holds no
  envelope, only a staged copy of one).
- **Branch shape** — the outcome of reading a task branch: either a reason
  the branch cannot be read as a **task run** (`Bare`, `Unregistered`,
  `ForeignRange`, `UnsupportedVersion`, `Corrupt`, `Unknown`), or `Delivered`,
  or a readable run, which then carries its **run state**. Classified at the
  **registered commit**, never at the tip; the tip contributes one fact, its
  relation to the register (at it, above it, diverged from it, or no register
  at all — type `TipRelation`). A diverged tip classifies `Unknown` with a
  diagnosis; a missing register over an envelope classifies `Unregistered`,
  and over no envelope `Bare`; a tip above a register whose run is `Parked`,
  `Aborted` or `AwaitingApproval` classifies as a **foreign range**.
  Classified by content alone — the claim epoch is provenance, not an input.
  Total by construction — every combination classifies, `Unknown` included,
  and classification never throws on content. The closed sets and the meaning
  of each name are owned by the `task-branch-contract` capability, in its
  "Total branch-shape classification" requirement
  (`openspec/specs/lifecycle/task-branch-contract/spec.md`); it is the only
  place the table lives. Recovery owner and roll-forward/discard disposition
  live in `docs/adr/0003-crash-consistency.md`. *Never:* "the shape is
  `Parked`" in a new text, for a **run state**: the shape is a readable run,
  and the run is parked. *Not:* a run state.
- **Unregistered** — the **branch shape** of a task branch whose tip carries a
  factory **envelope** while this clone holds no **factory register** for the
  task, as an operator's or an IDE's `git fetch`, or a `git clone`, leaves one.
  A state of the clone, not of the branch: nothing is read at a register that
  is not there, its **recovery owner** is the touchpoint fetch, which lands the
  register beside the branch, and the branch then classifies by its content. A
  branch still `Unregistered` after a reader's own read is quarantined like
  any shape no register can roll forward from. Only a branch the clone holds
  as a remote-tracking ref is fetched that way; a local head without its
  register is not, and stays `Unregistered` (a deferral of the same change,
  its proposal NG5). Type:
  `BranchShape.Unregistered(register, tip)` (introduced by
  `fix-terminal-receipt-convergence`, design D13). *Not:* `Unknown`, which is a
  present and diverged pair (or a legal but unrecognized combination); *Not:*
  `Bare`, whose tip carries no envelope at all.
- **Foreign range** — the **branch shape** of a task branch whose tip stands
  above a **registered commit** that awaits a human (`Parked`,
  `AwaitingApproval`): while a task waits for a human no factory writer moves
  the branch without its register, so the commits above it — an operator's
  edits, a reviewer's commit, a pull request's "update branch" — are someone
  else's by the factory's own record, never by a commit's author or message.
  Both modes. A claimed pickup reads the shape again after its reconcile with
  origin and parks the task once, with no lifecycle commit and no abort
  counted; `run --resume` stops with exit 9. Its one recovery owner is the
  **operator admission**, or the range removed at origin, which a container
  clone follows back. A task parked by the abort fuse or by a quarantine while
  its registered commit records an open round is not in this shape: a push
  there is a push onto an open round, judged by content. Type:
  `BranchShape.ForeignRange(register, tip)` (introduced by
  `harden-verification-integrity`, design D28). *Not:* `Unknown`, whose
  register is not an ancestor of the tip; *Not:* an open round's gnome range,
  above a register that awaits no human (`Answered` included).
- **Operator admission** — `gnomish admit <task>`: the factory's commit that
  closes a **foreign range**, written after the operator reviewed it. The
  command reconciles as a resume of the task does (through the task's
  worktree when the clone has one, the clone's refs otherwise), judges the
  range under the gnome range rule, and writes one lifecycle commit on the tip
  (`gnomish: task admitted`) with the tip's tree and a trailer
  `Gnomish-Admitted-Range: <register>..<tip>`; the branch and the register
  move to it in one ref transaction, and the pair is pushed atomically. The
  record is untouched, so the branch then classifies as the parked shape it
  had. It holds no claim. Owner: `GitOperatorAdmission` behind the port
  `OperatorAdmissionGit`; event `TaskLifecycleEvent.ADMITTED` (introduced by
  `harden-verification-integrity`, design D27). *Not:* a **harvest
  admission**, which takes a box's content in; *Not:* a decision, which is
  text recorded in the envelope.
- **Branch adoption** — making a task branch that a clone holds only as a
  remote-tracking ref (`refs/remotes/origin/gnomish/<task>`) a local branch,
  by one compare-and-swap ref create: one `git update-ref --stdin` transaction
  creates `refs/heads/gnomish/<task>` at the tip the touchpoint fetch observed,
  only if no such head exists yet. The factory register is not moved: the
  touchpoint fetch that located the branch already landed it. The same
  transaction verifies that the register is still the one the location was read
  at, so no head is created beside a register the adoption did not see; when it
  is refused and no head exists, the adoption locates the branch again, a bounded
  number of times. Two adopters in one clone race only at
  that create; the loser finds the winner's head and continues on it. Nothing
  undoes an adoption. Owner: `TaskBranchAdoption`, behind the git port's
  `ensureLocalTaskBranch` and `adopt`; answer type `BranchAdoption` (`Adopted`, `AlreadyLocal`,
  `Nowhere`) (introduced by `fix-terminal-receipt-convergence`, design D9,
  D12). *Not:* a checkout (no working copy is touched, and git resolves no
  name); *Not:* a fresh task's branch creation, which makes a branch that
  exists nowhere yet.
- **Tracker shape** — the same total classification applied to the tracker
  medium: state labels, claim footprint, and boundary markers mapped to
  exactly one name, `Foreign` included for out-of-protocol combinations.
  Adapters report facts; the classification happens in core. The closed set and
  its table are owned by the `claim-heartbeat` capability, in its "Total
  tracker-shape classification with one recovery owner" requirement
  (`openspec/specs/lifecycle/claim-heartbeat/spec.md`).
- **Tenure boundary** — the kind of the last boundary marker (park, finish,
  abort, stale-claim removal) on a task's whole tracker thread, in posting
  order, whatever claim markers follow it; null when the thread has none.
  Reported by `fetchTask` as `TrackerTask.tenureBoundary`, and the one fact a
  receipt probe reads to confirm a park or finish after its own pickup has
  claimed the task again. *Not:* the claim-scoped boundary the shape facts
  carry for the reaper (`TrackerFacts.latestBoundary`), which is null once a
  claim follows the boundary.
- **Sweep universe** — the set of tasks a sweep's own listing queries
  enumerate (the union of the ready and open listings). The ordering rule that
  keeps every kill window inside it: the label write admitting a task into the
  universe comes first in its sequence, the label write removing it comes
  last, truth markers land in between. Markers are the truth; labels are the
  index. *Not:* the **Sweep** of Sandbox lifecycle below, which enumerates
  Docker objects; this universe is a set of tracker tasks.
- **Recovery owner** — the single component responsible for converging one
  shape to a clean state, and whether it rolls the transition forward or
  discards back to a known-good tip. Exactly one per shape; two owners for one
  shape is a bug.
- **Factory register** — the ref `refs/gnomish-factory/<task>`, in origin and
  in the factory clone, naming the factory's latest **closing commit** of the
  task; moved only by the factory, only together with a closing commit — one
  ref transaction in the factory clone (`git update-ref --stdin`, atomic on
  disk because the clone is on the reftable ref backend), one
  `git push --atomic` of branch and register at origin. In the clone an
  admitted gnome range moves the branch alone, over a **judged range**. Every
  push carries the pair: closing and mid-round pushes alike are one
  `git push --atomic` of the branch and the register, both unforced, through
  `ClosingPush`; a mid-round push sends the register at the closing commit it
  already names, so origin's register is never behind a closing commit
  origin's branch contains, and a register that would move backwards is
  refused by origin with the whole push (design D25 of
  `harden-verification-integrity`). `git clone` does not carry it:
  a clone receives it through the touchpoint fetch, which fetches branch and
  register together. It is the trust anchor of the branch's record in the
  container tier; in host mode the gnome can move it, so it carries no
  integrity claim there, and its anomalies are signals only. Owner in the
  clone: `FactoryRegister`; ref name: `RegisterRef`, spelled from a task id by
  `FactoryRegisterRefs` (introduced by
  `tighten-spec-contract`, design D13, D19). *Not:* a **registered clone** of
  Operator configuration, which is a clone directory listed in a project
  file.
- **Registered commit** — the commit the **factory register** names, read once
  per pickup after the touchpoint fetch; every reader of the factory's record
  takes it — the **envelope**, the position, the outcome, the **base pin**,
  the snapshot subject, and the delivery fact (`Delivered` is "the registered
  commit is the cleanup commit"). It is a commit id, never a ref or `HEAD`, so
  a reader handed one cannot be pointed at the tip. Type: `RegisteredCommit`,
  produced only by `FactoryRegisterRead` (introduced by
  `tighten-spec-contract`, design D13).
- **Judged range** — the proof, held by whoever moves a task's **factory
  register**, that the commits between the register and the tip were judged:
  made for one reading of the pair (tip, registered commit and their relation)
  and accepted by the pair's writers only for that reading. Four forms and no
  other: *inspected* (the one **gnome range inspection** ran over
  `register..tip` and passed — the only way to a judged range that holds
  commits), *nothing above* (the tip is the registered commit), *refused* (the
  range failed, and the only commit that may close it is the task's `Aborted`
  outcome), and *host undefended* (host mode judges no range when the register
  moves, since the gnome can move the register there). A register therefore
  never moves over a range nobody inspected, whatever put the range on the
  branch. Type: `JudgedRange`, whose constructor is private (introduced by
  `harden-verification-integrity`, design D26). *Not:* the gnome range
  inspection itself, which is the rule the proof records was applied.
- **Origin observation** — what one touchpoint fetch saw of origin's pair:
  *unobserved* (the fetch did not complete, for any reason other than origin
  holding no register, or it completed without reporting a ref it was asked
  for; nothing in the clone's remote-tracking refs is then evidence), or *observed* — the tip and the register landed from one
  advertisement of origin, the register absent only when origin answered that
  it holds none, in which case the fetch drops the clone's stale copy of it in
  the same step. Every decision that writes a task's branch or register from
  origin's state takes this value, never the clone's remote-tracking refs,
  which carry no date: an operator's or an IDE's plain `git fetch` moves the
  tracking branch and never the tracking register. On *unobserved* nothing is
  moved and one WARN says so. Type: `OriginObservation`, produced only by
  `TouchpointFetch` (introduced by `harden-verification-integrity`, design
  D24). *Not:* **origin contact** of Base ref resolution, which records whether
  a base refresh reached origin or answered from the clone alone.
- **Closing commit** — a commit by which the factory closes a step of the
  task's record: task started, a round's state commit, the round snapshot, a
  **pending commit**, an outcome, an approval, an appended decision, a resumed write, a salvage, the
  cleanup. Made as an object first, then landed with the **factory register**
  in one ref transaction and carried to origin by the **closing push** (the
  atomic push of branch and register). A host closing commit is built on the
  task branch's tip, never on the worktree's `HEAD`. *Not:* a gnome commit,
  which never moves the register.
- **Pending commit** — the closing commit that records an open round's
  pending checks, or its own pending `transform` round (a **pending round
  commit**), before the factory polls any of them: exactly `state.json`,
  whose list of the round's entries (one per check that answered `pending`,
  or the round's one entry, each with its key, attempt, round token and
  `since`) is the only change; its tree is the round's last registered
  commit's with that one file replaced, its only parent that commit (the
  snapshot, or the **pending-round snapshot**, for the round's first, the
  previous pending commit after), subject `gnomish: pending <stage>#<round> <token>`.
  It lands with its register in one ref transaction and is pushed. On the host
  it is built from objects in the clone's `.git` (no worktree, no index); in
  the box through a private index, then harvested and admitted. It moves the
  working copy's `HEAD` and leaves the index's and the working tree's
  `state.json` behind it — the lag the working-copy check and the host round
  close recognise by identity (the round's last registered commit), never by
  content; after a pending round commit the working copy's `state.json` is
  settled to it at once (`PendingStateLag.afterLanding`), since nothing of
  the round runs there until its terminal poll. Writers: `AttemptPersistence.persistPending`, through
  `HostPendingCommit` and `InBoxPendingCommit` (introduced by
  `migrate-verify-to-executor-contract`, design D21). *Not:* a round commit —
  it records no outcome, and a pickup of it may poll and nothing more.
- **Pending round commit** — the **pending commit** of a `transform` round
  whose `start` answered `pending`: its `state.json` list holds one entry for
  the round itself (subject `Round`, with its key, attempt, round token and
  `since`), and its only parent is the round's **pending-round snapshot** for
  the first, the previous pending round commit after a key was replaced. Its
  subject, register, push and tree are the pending commit's.
  `PendingWrite.landsOn` refuses, before any write, a `Round` entry above
  anything but a pending-round snapshot and a `Check` entry above anything but
  a verifiable snapshot, so no pickup verifies a pending round or polls a finished one. It is written once
  when the `start` goes pending and again only when a poll returns another key;
  a poll otherwise writes nothing. It closes no attempt: the position is
  unchanged, no verify check runs and no stage advances on it. A pickup whose
  register names it resumes the round through `PendingPoll` by polling the
  recorded key, never by `start`. The terminal poll's snapshot sits on the last
  pending round commit; a register naming that snapshot is an interrupted
  verification, re-verified with no poll, and the round's close drops the
  entry. Writer: `AttemptPersistence.persistPending`, as for every pending
  commit (introduced by `extract-agent-round-runner`, design D7, D11).
  *Not:* a **round commit** — it records no outcome.
- **Pending-round snapshot** — the snapshot commit that registers a
  `transform` round's working copy when its `start` answers `pending`, subject
  `gnomish: pending-snapshot <stage>#<round> <token>`, on both media (close
  `RoundClose.PENDING`; host: `SnapshottingStageExecutor` over the worktree;
  box: the round source's going-pending step, with its harvest). It is
  registered once per round, on the `start`'s result only: a poll that answers
  `pending` takes no snapshot, and going pending closes nothing — the round's
  environment, scratch area and listeners are kept. It is the bottom of a
  pending round's registered chain, the commit the first **pending round
  commit** lands on. A pickup recognises it by its subject (`SnapshotTipCheck`,
  `PendingChain`) and never verifies it: a pending commit whose first parents
  reach it with the same stage, round and token is a pending round, resumed by
  poll; alone at the register (killed before the pending round commit was
  pushed, window K1 of design D11) it is a round whose `start` is re-driven,
  with a line saying so (introduced by `extract-agent-round-runner`, design
  D11, D14). *Not:* an **unverified snapshot**, which closes a round that did
  not complete; nor the snapshot the terminal poll takes above the round's
  pending round commits, which carries the ordinary snapshot subject.
- **Harvest quarantine** — the ref `refs/gnomish-quarantine/<task>`, in the
  factory clone only, that every harvest of a box's task branch fetches into;
  what the gnome committed exists factory-side as objects and this one scratch
  ref until the **harvest admission** moves the branch to it. Type:
  `QuarantineRef` (introduced by `tighten-spec-contract`, design D18).
  *Not:* the **quarantine** below, the park of a task whose shape recovery
  cannot converge.
- **Harvest admission** — the one way gnome content from a box enters the task
  branch: it inspects the range from the **registered commit** to the
  **harvest quarantine** with the **gnome range inspection**, requires it to
  descend from the branch tip, and only then moves the branch to it (with the
  register, in one transaction, when the top is the factory's own in-box
  closing commit). A refused or unverifiable range moves nothing, so it never
  becomes durable; a refusal is a boundary violation of the box. Type:
  `HarvestAdmission`, its result `AdmittedRange` (introduced by
  `tighten-spec-contract`, design D18).
- **Gnome range inspection** — the one rule a range of gnome commits must pass
  before it may enter the task branch: the base an ancestor of the top, no
  commit with a second parent, no commit whose subject is in the `gnomish: `
  namespace, no change to a factory-owned path the round's rule does not
  permit (the gnome's own decision requests). Two callers: the **harvest
  admission** in container mode, and the host round close over its own range,
  which also restores the factory-owned paths from the registered commit
  before staging. Type: `GnomeRangeInspection`, under an `AdmissionRule`
  (introduced by `tighten-spec-contract`, design D18; it replaced the declared
  pair of the host and container round-boundary checks).
- **Claim epoch** — the monotonically increasing token issued with every
  (re)claim (the tracker-assigned claim comment id), recorded with the claim
  and stamped into every commit and tracker write of that tenure. It carries
  only task identity and counters. On the branch it is **provenance**: it names
  the tenure that wrote a commit, and a reclaim resumes from commits of earlier
  tenures rather than treating them as suspect. At the tracker it is the
  holder's **identity**, which a fenced claim operation compares against. It is
  not itself a fence — see **Fence** for the two.
- **Intent / receipt** — the two durable records bracketing an external
  effect: the intent is written before the effect, the receipt after it.
  Recovery finding an intent without a receipt probes the target to see
  whether the effect happened before re-driving it.
- **Quarantine** — the automatic-recovery kind of **park**: a task moved to
  the needs-human status because recovery cannot proceed — a non-recoverable
  shape on first classification, or an exhausted recovery budget. Its report
  names the shape, the diagnosis, and the attempts consumed. *Not:* an
  escalation raised by the gnome's own work, which reports findings rather
  than a shape; nor the **harvest quarantine** above, a ref where a box's
  commits wait for the harvest admission.
- **Gate** — a stop that a durable write records and only a later durable
  write may open: whatever the **registered commit** of a task branch
  records, a pickup may do no more than that commit allows, so the gate lives in the record of the step
  that reaches it, never in the step that follows. The **checkpoint** is
  the gate this vocabulary was introduced for: its passing round commit already
  records **awaiting approval**, and only the **approval** moves past it
  (`.claude/rules/crash-consistency.md`, item 12; introduced by
  `make-checkpoint-gate-durable`). *Not:* the park — the park reports a gate
  to a human; the gate holds even when the park was never written.
- **Awaiting approval** — the pipeline position a passing `manual` stage
  leaves on the task branch, naming that stage: the round commit itself
  records it, so a pickup that finds it pauses without running anything,
  however many times it runs. Type: `Position.AwaitingApproval`; the run
  state of such a tip is `RunState.AwaitingApproval`, carried by the branch
  shape `BranchShape.Run` (introduced by `make-checkpoint-gate-durable`; the
  run state by `model-task-run-aggregate`, design D19). *Not:* the `Paused` task outcome, which is
  the run's report that it stopped at the gate.
- **Approval** — the pivot write that opens a gate: one commit that moves the
  position from **awaiting approval** to the target of the **pending signal**'s
  rule, or to the **exit** of the gate's stage when no signal is pending, and
  clears the recorded outcome together, leaving the attempt history untouched.
  A human's reply at the gate is optional and is recorded as a **decision** by
  the same commit; when its first line gives a **signal**, the task follows
  that signal's rule in place of the pending one. It is the only writer past a
  gate and refuses, writing nothing, when the tip is not at the gate it names.
  Method: `TaskRepository.approveCheckpoint`; refusal:
  `CheckpointApprovalRefusedException` (introduced by
  `make-checkpoint-gate-durable`). *Not:* the human's answer to a decision
  request, which is recorded by `appendDecision`.
- **Resumed write** — the one commit by which a continuation consumes a
  recorded outcome without a human answer (a bare return after an exhausted
  attempt budget, an infrastructure-class return, `run --resume` without a
  decision): it records the reset state and clears the outcome together, so the
  budget a return grants is granted once. Refuses when the tip records no
  outcome. Method: `TaskRepository.resumeFrom`. Together with `appendDecision`
  and the **approval** it is one of the only three writes that clear a
  recorded outcome (introduced by `make-checkpoint-gate-durable`).
- **Round token** — the identity of one **round** in a branch mode, host git
  or container (an in-place run has no task branch and records none): the commit the task branch's tip pointed to when the
  round opened. No later round of the task repeats it, because every round
  lands at least its record commit and every reset rides a commit of its own.
  It names the round's decision request
  (`decisions/<stage>-a<attempt>-<token>.json`, the only path read for that
  round), rides the snapshot commit's subject in both branch modes (a host git
  round's snapshot since `migrate-verify-to-executor-contract`, design D22), and is stamped
  on the round's record
  (`roundToken`, beside `taskId` and `stage`); the **usage snapshot** names the
  last round it folded by it (`through`). A fresh round mints it from the tip it
  opens on; a resumed round never mints — it reuses the token its record
  carries. Two producers, both through the one parse `RoundToken.of`: the one
  minting step `RoundTokenMint` (`adapters/git`), called by
  `SandboxRoundEnvironmentSource` in container mode over the task branch's tip
  and by `MidRoundPushRounds` — the git-mode decoration of the host round
  source, the one piece of the host wiring that holds git — in host git mode
  over the task worktree's tip, and `SnapshotTipCheck`, which reuses the
  recorded one on the resume path; the engine takes it through the domain port `RoundIdentity` and
  stamps it on the round's record. `RoundToken` lives in `domain/engine`.
  Type: `RoundToken` (introduced by `make-checkpoint-gate-durable`, D10; host
  mode by `define-executor-contract`, design D14; ADR 0020, decision 8).
  *Never:* "attempt" for it — the attempt is the counted try, and its number
  repeats.
- **Current round** — the per-run cell that holds the identity of the round in
  flight, whole: open (its **round token**), then closed by its snapshot (the
  token and the snapshot commit together). Filled either by the live round
  opening or restored from the snapshot's record on the resume path — the same
  two transitions in both cases. It exists only because the engine's ports
  cannot carry a round identity without learning about commits. One per run:
  in host git mode the run preparation builds it (with the interrupted
  verification a resume passed in, `RunRound`) before the round source and the
  persistence that both read it. Types: `CurrentRound`; a closed round is
  `ClosedRound` — its snapshot, its last registered commit and its close
  (introduced by `make-checkpoint-gate-durable`, D10; per-run owner and the
  host snapshot by `migrate-verify-to-executor-contract`, D22). *Never:* "ref" or "holder" for it in
  docs.
- **Round commit** — the commit that records one round in `state.json` (its
  record commit). Its subject, `gnomish: round <stage>#<round>`, is rendered
  from the recorded round by `ServiceCommitMessages`, the one owner of the
  factory's service commit messages, so the subject and the record cannot name
  different stages (introduced by `add-git-workflow`; rendered from the record
  by `define-executor-contract`, design D13). *Not:* a parsing contract —
  readers take a round's identity from its record, never from the subject.
- **Unverified snapshot** — the snapshot commit of a round whose executor did
  not complete (a program that answered `failed`), subject
  `gnomish: unverified-snapshot <stage>#<round> <token>`. The round's close names
  its outcome (`RoundClose`: `VERIFIABLE`, `UNVERIFIABLE`, or `PENDING` for a
  **pending-round snapshot**) and the one round snapshot step chooses the
  subject by it. A registered unverified snapshot is
  not an interrupted verification: `SnapshotTipCheck` does not read it, and a
  pickup re-runs the round's stage executor with no attempt burned. It is still
  in the `gnomish: ` namespace, so a gnome commit carrying it is a boundary
  violation (introduced by `migrate-verify-to-executor-contract`, design D22).
  *Not:* a **round commit**; nor a snapshot the admission refused, which keeps
  its subject and is never registered.

## Pipeline execution

- **Pipeline** — the stages a task may pass through, defined declaratively in
  the target repo under `.gnomish/`. The ordered list `stages` of
  `pipeline.yaml` is the *main line*, and a task starts at its first stage. A
  **side stage** stands apart from it. A task leaves a stage by the stage's
  **exit** or by a **transition rule**.
- **Stage** — one pipeline step, described as IDEF0/ICOM + Quality Control
  (see `.claude/rules/stage-description.md`).
- **Checkpoint** — a **stage** with `manual` **advancement**. When it passes,
  the task stops there, and that stop is a **gate**: the passing round commit
  records the **position** **awaiting approval**, and only the **approval**
  moves past it. Introduced by `model-task-run-aggregate` (design D10).
- **Position** — where a task stands in its pipeline: at a stage, awaiting
  approval of a stage, or at the pipeline end. The task branch records it in
  `state.json`, and the transitions of the **task run** are the only writers
  that move it. Type: `Position` (`AtStage`, `AwaitingApproval`,
  `PipelineEnd`). Introduced by `model-task-run-aggregate` (design D10).
  *Not:* a round number or a visit number.
- **Stage visit** — one run of a stage's **attempt** counter from zero. It
  begins at the commit that opens it and ends at the next commit that opens a
  visit. It is identified by its visit number, which counts from one for the
  task and grows by one at each opening, so no later visit repeats it. Each
  **round** record names the visit it ran in. The **visit opening** says which
  event began it. Recorded in `state.json` as `visit` (`number`, `openedBy`); a
  `state.json` without `visit` is refused as unreadable (format version 2). At
  a stage a **signal** sent the task to, the visit also records the **entry
  reason** (`reason`), the number of the **decision** that gave the signal when
  the arbiter or a human gave it (`decision`, counted from one as `Supersedes:
  #<n>` counts), and the findings the round gave with the signal (`findings`).
  Introduced by `model-task-run-aggregate` (design D1, D2, D3, D10); the
  reason, the decision and the findings by `add-signal-transitions` (design D7,
  D13). Type: `StageVisit`. *Not:* a **pickup**, since one pickup may visit
  several stages and one visit may span two pickups. *Not:* a **round**, since
  one visit holds every round its stage ran until the next opening.
- **Visit opening** — which of six events began a **stage visit**: `started`
  (the task started), `advanced` (the previous stage passed and the task took
  its **exit**), `approved` (an **approval** opened a gate that held no
  **pending signal**), `decided` (a **decision** was recorded, by a human or by
  the **arbiter**, and no signal of it moved the task), `resumed` (a **resumed
  write** returned the task with no reply) or `signalled` (a **signal
  transition** reached the stage). Recorded in `state.json` as
  `visit.openedBy`. A `signalled` visit also records the rule followed and the
  **signal source**, and a `resumed` or `decided` visit at the same stage keeps
  them. They stand in `state.json` in `visit.reason`, and in the status
  document as `visit.rule` and `visit.source` of `currentStage`. So their
  presence does not say that a signal opened this visit; the opening does.
  Type: `VisitOpening`. Introduced by `model-task-run-aggregate` (design D1,
  D3, D10); `signalled` by `add-signal-transitions` (design D7, D13).
- **Signal** — a name from a closed set the law declares, by which a stage, the
  **arbiter** or a human says how a stage ended. The stage's **transition
  rule** for the signal says where the task goes; the signal itself names no
  stage. A name consists of lowercase letters, digits and hyphens, begins with
  a letter or a digit and is at most 64 characters long. A stage gives a signal
  as the `signal` answer of a round, and it counts only when the round passes
  verification. The arbiter gives one by choosing a **consult option** of the
  law. A human gives one by a reply whose first non-blank line, the whitespace
  around it dropped, is `Signal: <name>`, when a rule of the task's stage
  allows a human to give it. Any other such line that begins with `signal`,
  letter case ignored, gives no signal and is reported with one warning. At a
  park of a stage the reply is then an ordinary **decision** (`[GF227]`), and
  at a **gate** nothing is written (`[GF228]`). Types: `Signal`; the grammar of
  a name is `SignalGrammar`, and the human's line is `SignalLine`. Introduced
  by `add-signal-transitions` (design D1, D5, D8, D9); ADR 0024. *Not:* a stage
  name; *not:* an engine event; *not:* a signal the operating system sends to a
  process.
- **Signal source** — who gave a **signal**: `stage`, `arbiter` or `human`. A
  **transition rule** lists the sources allowed to give its signal. The signal
  of the last two is given by a **decision**. Type: `SignalSource`. Introduced
  by `add-signal-transitions` (design D1).
- **Transition rule** — one line of the law: a stage, a **signal**, the
  **signal sources** allowed to give it, the target stage, and a limit. It is
  an entry of the map `on:` in the stage's manifest, with the keys `goto`,
  `by`, `limit` (see **rule limit**) and `option`, the text offered to the
  **arbiter**. The target may be any declared stage, the rule's own included. A
  rule is named by its stage and its signal, printed `<stage>/<signal>`. When
  the next step of a task rests on a recorded signal whose rule the law no
  longer holds, or no longer allows for that source, the task parks as a
  pipeline mismatch. Types: `TransitionRule`; its name is `RuleRef`. Introduced
  by `add-signal-transitions` (design D1, D2, D25). *Never:* route, edge.
- **Signal transition** — a change of **position** by a **transition rule**.
  One commit records it whole: the position at the rule's target, a **stage
  visit** opened `signalled`, and the raised counts. It is the commit that
  records the cause, which is the **round commit** for a stage's signal, the
  decision's commit for an arbiter's or a human's, and the **approval** at a
  gate. `Advancement` alone chooses the target. Introduced by
  `add-signal-transitions` (design D6, D7, D16). *Not:* an **advancement**,
  which takes the stage's **exit**; *not:* a **refused transition**, which
  leaves the position unchanged.
- **Side stage** — a stage off the main line of the **pipeline**, listed under
  `side` in `pipeline.yaml`. No main-line stage's **exit** leads to it. A task
  enters it by a **transition rule**, or by the exit of another side stage. It
  declares its own exit. Field: `PipelineDefinition.sideStages`. Introduced by
  `add-signal-transitions` (design D2).
- **Exit** — where a pass with no **signal** leads. For a main-line stage it is
  the next stage of the main line, or the pipeline end after the last one. For
  a **side stage** it is the stage its manifest declares as `exit:`, or the end
  (`exit: end`). `Advancement` reads it; the declared one has the type
  `StageExit`. Introduced by `add-signal-transitions` (design D2). *Not:* the
  **no-progress exit**, nor the exit code of a process.
- **Human act** — an act by which a human moves a task on: a reply that is
  recorded as a **decision**, a **return** of an escalation with no reply, or
  an **approval**. It sets the counts of the **rule limit** and of the **task
  limit** to zero. An **arbiter**'s decision is none, and neither is the return
  of a task whose recorded outcome is an abort, which the factory may make
  itself. Introduced by `add-signal-transitions` (design D6; FR8).
- **Rule limit** — how many **signal transitions** one **transition rule** may
  take between two **human acts**. It is the rule's own `limit`, else
  `autonomy.transitionRuleLimit` of `config.yaml`, else 5. One more transition
  is refused, and the task parks (see **refused transition**). Types:
  `TransitionLimits`; the counts are `TransitionCounts`. Introduced by
  `add-signal-transitions` (design D6; FR7). *Not:* the stage attempt limit,
  which counts quality failures.
- **Task limit** — how many **signal transitions** a task may take over all its
  rules between two **human acts**. It is `autonomy.transitionTaskLimit` of
  `config.yaml`, else 15. It stops several loops that take turns, which no
  **rule limit** sees. Type: `TransitionLimits`. Introduced by
  `add-signal-transitions` (design D6; FR7).
- **Lifetime count** — how many **signal transitions** a task has taken in its
  whole life. No act resets it, and no limit is judged by it. Field:
  `transitions.lifetime` of `state.json`. Introduced by
  `add-signal-transitions` (design D6; FR8).
- **No-progress exit** — the stop of a **transition rule** that keeps reporting
  one defect. When the rule's last three firings since the last **human act**,
  the one in hand included, each carry one **finding fingerprint** at level
  `error`, the transition is refused and the task parks with those findings.
  Firings of other rules in between do not break the series. A firing without
  the fingerprint does, and so does a firing that a **decision** gave, because
  it carries no findings. When a limit is spent at the same firing, no progress
  is the reason named. The number three is a constant of `Advancement` and no
  setting of the law. Type: `PositionChoice.Limit.NO_PROGRESS`. Introduced by
  `add-signal-transitions` (design D10; FR14). *Not:* the **exit** of a stage.
- **Finding fingerprint** — the factory's stable name for a finding across
  firings of a **transition rule**. It is computed from the rule identifier the
  finding names, the file and the symbol. The message and the line take no
  part, because a model words one defect differently in every round and an edit
  moves its line. A finding that names no rule has no fingerprint and takes no
  part in the **no-progress exit**. A path is compared as it is written, except
  that its `.` segments are dropped. Type: `FindingFingerprint`. Introduced by
  `add-signal-transitions` (design D10; FR13). *Not:* the `partialFingerprints`
  of SARIF, which the factory does not read.
- **Pending signal** — the **signal** of a round that passed at a
  **checkpoint**, recorded with the findings given with it and applied by the
  **approval**. Its source is always `stage`, since a decision's signal is
  followed in the commit that records the decision. A human's reply at the gate
  that gives another signal replaces it, and its findings are then dropped.
  When the law no longer holds its rule, the approval writes nothing and the
  task parks as a pipeline mismatch. Type: `PendingSignal`. Field:
  `pendingSignal` of `state.json`. Introduced by `add-signal-transitions`
  (design D12, D25; FR11, FR15). *Not:* a **refused transition**, which waits
  for nothing.
- **Entry reason** — why the task stands at a stage a **signal** sent it to:
  the **transition rule** followed, which names the stage the task came from
  and the signal, and the **signal source**. The visit the signal opened
  records it, and the later visits at that stage keep it until the task leaves
  the stage. Type: `EntryReason`. Field: `visit.reason` of `state.json`.
  Introduced by `add-signal-transitions` (design D7, D13; FR12). *Not:* the
  **visit opening**, which says what began this visit.
- **Entry explanation** — what a round is told in its briefing about why the
  task stands at its stage: the **entry reason**, the findings given with the
  signal, and the *entry decision*. The entry decision is the **decision** that
  gave the signal, whatever its **decision scope**. When a later decision
  superseded it, the briefing names the later one by its number and leaves the
  text out. Types: `EntryExplanation` and `EntryDecision`, built by
  `EntryReading`. Introduced by `add-signal-transitions` (design D13; FR12).
  *Not:* a record: it is read from the visit and the decisions each time.
- **Transition standing** — a task's transition counts read against the limits
  of a law, and at a **gate** that holds a **pending signal** the stage an
  approval leads to. A rule the law no longer holds is shown as gone. It is a
  reading for a report. Type: `TransitionStanding`. Introduced by
  `add-signal-transitions` (design D16, D21; FR16). *Not:* a record: nothing of
  it is written to the task branch.
- **Task run** — everything a task's branch records about its progress: the
  task context with its **decisions**, the **position**, the current **stage
  visit**, the counters, the counts of **signal transitions**, the **pending
  signal**, the **refused transition**, the **rounds**, the recorded outcome,
  the last escalation and the mark that a tracker write is owed. They change
  together, one commit per transition. A lifecycle event (a **return**, an
  arbiter's decision, an approval, an outcome) is handed to the run, and the
  run answers what the event changes; the writer lands that answer and holds no
  rule of its own. Type: `TaskRun`, with `TaskState` for the progress part.
  Introduced by `model-task-run-aggregate` (design D6, D10, D17). *Not:* the
  `run` command, nor a **pickup**, which is one handling of the task by one
  process.
- **Run state** — where a readable **task run** stands, answered by the run
  itself: `Created`, `InProgress`, `Answered`, `AwaitingApproval`, `Parked`,
  `Aborted` or `CompletedUncleaned`. The first three are a run at a stage,
  told apart by the visit record and the rounds. `Parked` is a run whose
  escalation waits for a **return**; `Aborted` is a run whose last pickup
  failed and which the factory retries. Type: `RunState`. Introduced by
  `model-task-run-aggregate` (design D19). *Not:* a **branch shape**, which
  says whether a branch can be read as a run at all.
- **Park reason** — why the tracker shows a task as awaiting a human:
  `ESCALATION` (the task itself stopped: a spent attempt limit, a question, a
  spent budget, a **refused transition**), `CHECKPOINT` (a gate), `INFRA` (the
  environment or the pipeline needs a fix). `take` reads a reply to an
  `ESCALATION` park, and to any park of a gate, which is a `CHECKPOINT` or an
  `INFRA` park for a pipeline mismatch. Type: `ParkReason`. *Not:* whether a
  reply is required; only a question and a refused transition require one.
- **Return** (of a parked task) — a human moving the task back to ready, or
  `run --resume`, with a reply or with none. The **task run** answers what a
  return does: a decision is recorded, the task resumes, the state is kept, or
  the question is still open. At a **gate** the return asks for the
  **approval**, and the reply is read with it.
- **Round** — one execution of a stage's executor and its verification,
  inside one **stage visit**, identified by its **round token**. Round
  boundaries are where claim-loss and staleness decisions take effect. A round
  burns an **attempt** only on a **quality failure**. Corrected by
  `model-task-run-aggregate` (design D10). *Legacy:* `AttemptRecord` (the
  record of one round), `AttemptKey.attempt` (the number that keys a round's
  record) and the `attempts` field of `state.json` (the list of round records).
  They still carry these names; a reader who meets them reads round.
- **The law** — the `.gnomish/` pipeline definition and rules, taken from the
  factory's trusted clone; the gnome cannot edit its own acceptance criteria.
- **Law directory** — the law tree sealed into one environment: every file of
  the law's `.gnomish/` tree, copied from the **law commit** (never from the
  working copy) and made read-only for the task user, at a factory-owned path
  outside the working copy — `/gnomish-law` in a box, owned by root at mode
  0555 under a root-owned parent, so the task user can neither write it nor
  rename it aside; on the host a directory `law` in the environment's scratch
  area, at mode 0555, which is a permission and not a boundary there, since
  the host task user is the factory's own user. Every child of an environment
  that holds a sealed tree — an agent round, a `shell`, `command` or
  `program` run — finds it in `GNOMISH_LAW_DIR`, which the environment sets
  itself and no caller's environment fragment can set or override. It is
  sealed once per environment, right after the environment is created: once
  per **round box**, once per **verification box**, once per judge or
  `program` request's box, once per host round or check environment. Each
  file is read under the law source's per-file read cap; a link or a
  submodule is left out; a file that cannot be read whole as UTF-8 text fails
  the seal as an infrastructure failure. Not secret: a round can read it, it
  just cannot change it. Types: `LawDir` (`LawDir.VARIABLE`), sealed by
  `TaskExecutionEnvironment.sealTree`, written only through `LawMaterializer`
  (introduced by `harden-verification-integrity`, design D1, D8). *Not:* the
  **law root**, which is where file references of the manifest resolve when
  the factory itself reads them; *Not:* the working copy's own `.gnomish/`
  directory, which the gnome can edit.
- **Opened law** — the one opening of a run's law: the law binding the run
  was started under, the **law commit** that binding peeled to (none for a
  law bound to a working tree that is no repository), and the run's
  environment law, which seals the **law directory** into every environment
  of the run. A run opens its law once, where its binding is first known,
  and hands the value on; nothing opens it a second time, and every operation
  that may create a box takes the environment law as an argument, so no box
  can be created without it. The law tree is read once per run, at the first
  seal, and every later environment of the run receives that reading — so a
  law bound to a working tree (the in-place mode, a manual run without
  `--base`) is frozen as the run first read it, whatever is edited there
  afterwards. Types: `OpenedLaw` (`:application`), implemented only by
  `RunLaw` and opened through `RunAssembly.openLaw`; its environment law is
  the role interface `EnvironmentLaw`, implemented by `LawMaterializer`
  (introduced by `harden-verification-integrity`, design D8 as amended
  2026-12-04).
- **Executor** — any mechanism that does one unit of work for the engine in one
  **executor role**, and speaks the **executor contract**: the agent CLI that
  changes the working copy, or a **verdict executor** that a **verify check**
  names (a file-existence check, a shell command, a CI or SCM status read, an
  HTTP probe, an external verifier program, an LLM **judge**). A stage names
  its executor by type — `api` (direct model calls), `agent-cli` (an agent CLI
  run by the **agent round runner**, resolved to the built-in registry entry
  `claude`), `program` (an **external executor** named by
  an **executor declaration**), `command` (a shell command the stage declares
  as `executor.command`, run as `sh -c` in the task execution environment by the
  `command` built-in; no model, no agent, no decision protocol) — or by a
  **built-in executor**'s id. Every executor implements one Java interface,
  `Executor` (`describe`, `start`, `poll`). A stage and a `judge` check
  declare their executor with one and the same executor block (`type`,
  `model`, `settings`, and `name` for a `program`), mapped and validated by
  one rule; nothing defaults — a `judge` check with no block, an agent block
  with no model, or a block whose executor's describe lacks the role it is
  used in is a located load error. ADR 0020. *Not:* a tracker — trackers keep their in-process plugin
  interface and are not executors. *Not:* the `command` **verify check** — a
  `command` stage is the stage's Mechanism and produces the work, while a
  `command` check is Quality Control and only judges it, run by the `shell`
  **verdict executor**; the two share one command-run core (`CommandRun`,
  `adapter.command`) and differ in what an exit code means — a `command`
  stage's exit code is its status, a `shell` check's exit code carries no
  verdict. Type `command` introduced by `add-command-executor`; checks as
  executors by `migrate-verify-to-executor-contract` (design D1); the agent
  CLI and the judge as executors, and the one executor block, by
  `extract-agent-round-runner` (design D1, D2, D12).
- **Attempt** — one **round** counted against the stage's attempt limit. Only
  a **quality failure** burns an attempt. Its number counts within one
  **stage visit** and restarts at zero when a new visit opens (see **visit
  opening**), so the same stage and attempt number repeat across visits. It
  therefore identifies no round; the **round token** does. A visit of a stage
  is not a **pickup**: one pickup may visit several stages, and one visit may
  span two pickups, so an attempt count names its scope as `stageAttempts`.
  Corrected by `model-task-run-aggregate` (design D10). *Not:* a round that
  burned no attempt (a passing round, an infrastructure or limit failure, a
  round stopped on a decision request). *Never:* retry for this counted unit
  (a **retry** is the uncounted repeat of one request; see **Retry**).
- **Retry** — the uncounted repeat of a `verdict` or `decision` request whose
  box the factory saw fail: the request's result is `failed/infrastructure`
  with the **infrastructure reason** `environment`, and one owner,
  `InfrastructureRetry` (`:bootstrap`), binds a new box and issues the request
  again — at most twice, after waits of 2 s and then 10 s. It burns no attempt,
  spends no `maxDecisions` budget, and the request reports as one: the last
  try's result, every try's denials, a reason reading "after `<n>` tries: …",
  and the tries' usage summed by `UsageFold.sameRequest`. Each retry writes one
  INFO line. A stage (`transform`) round, a `poll`, a `start` that answered
  `pending`, a throw and every other reason are never retried. Type:
  `RetriedResult`. Introduced by `add-decision-arbiter` (design D14); ADR 0022.
  *Not:* the resume of a killed round, nor the retries an executor makes inside
  its own run (an agent CLI's transport retries, an HTTP client's), nor git's
  lock retries. *Never:* attempt for a retry — it is not counted.
- **Verify check** — one entry of a stage's ordered verification list. Every
  check names a **verdict executor** and is run through the executor contract
  as a check round; the checks run in declaration order and stop at the first
  that does not pass. The manifest tokens map to built-in executor names —
  `builtin` to `files-exist`, `command` to `shell`, `external` to the executor
  its `provider` names (default `github-actions`) — and `executor: <name>`
  names one directly, a built-in or a law-declared program. Beside the
  executor's settings a check carries its `interval`, `timeout` and timeout
  class, its pin paths, its **verdict threshold** and, for
  `scm-status`, its **expected contexts**. A `judge` check names its executor
  by the executor block a stage declares, beside its criteria file (see
  **Judge**). Type: `VerifyCheck` (`Executor` and `Judge`). Checks as
  executors introduced by `migrate-verify-to-executor-contract` (design D1);
  the `judge` check on the same path by `extract-agent-round-runner` (design
  D2). *Not:* a stage of executor type `command` — see **Executor**.
- **Judge** — LLM-as-judge verification: a `judge` **verify check** is one
  `verdict` request to the executor its executor block declares (no default),
  run as a check round like every other check. The criteria file, read from
  the law, and the task's briefing are rendered into the request's `verdict`
  role input; the answer is a SARIF verdict judged by the engine's one verdict
  derivation, and an answer that is no verdict makes the check cannot-verify,
  burning no attempt. In container mode the request runs in a box of its own,
  created from the attempt commit (see **Verification box**). There are no votes: a second opinion is a second `judge` check,
  requested only after the first passes; a manifest that still carries
  `votes`, or a `model` or `settings` key beside the check, is refused at
  load. In a usage record a judge is a `verdict` **participant usage** entry
  whose vote index is the request's ordinal among the round's judge checks;
  "judge" is the render label for that role, not record vocabulary. Type:
  `VerifyCheck.Judge`. One verdict request per check introduced by
  `extract-agent-round-runner` (design D2, D12). *Not:* a gnome grading its own work — the judge's executor is
  declared by its own block, never inherited from the stage.
- **Arbiter** — the tier that decides a fork before work continues: when a
  round stops on a valid `decision-request` answer and the stage declares a
  `decisions` section, the engine sends one `decision` request (the request's
  question and the list of **consult options**, read-only policy) to the
  executor that section's executor block names, and a `select` answer whose
  `chosen` is one of the options becomes an **advisory decision**. The stage
  continues on it, or, when the option is a transition rule's, the task goes to
  that rule's target. Any other result parks the task for a human as before.
  The arbiter selects among the options of the gnome and of the law and never
  writes one of its own. In container mode it reads a box created for the
  request at the round's snapshot commit, never the gnome's live working copy.
  "Arbiter" is the render label of the `decision` **executor role**, never
  itself a record value: a decision's author is the executor's registry name.
  Introduced by `add-decision-arbiter` (design D1–D4, D7); the options of the
  law by `add-signal-transitions` (design D8). *Not:* the **judge**, which
  grades a result after the work; the arbiter chooses a path before it.
  *Never:* "referee" or "resolver" for the arbiter or its consult (unrelated
  resolvers, such as the base ref resolver, keep their names).
- **Protected path** — a repository path matched by one of the globs the law
  declares in the top-level `protected:` list of its `config.yaml` (tests, build files, wrappers,
  thresholds kept in the repository): a path the gnome's work may not change
  unless its stage declares `allows-protected: true`, and may never delete.
  A glob is read by the factory's one glob grammar (`ProtectedGlob`): `/`-separated
  non-empty segments, where a segment `**` stands for zero or more whole segments,
  `*` for zero or more characters and `?` for exactly one inside a segment, every
  other character for itself (case included), and `[`, `]`, `{`, `}`, `\` or a
  `**` joined to other text are refused as reserved. A glob that matches a
  directory protects every path beneath it, so `src/test`, `src/test/**` and
  `src/*` all protect `src/test/a/B.groovy`.
  The loader validates each glob by its text alone — the grammar, no `..`, no absolute
  path — and refuses a glob that matches the law tree, which the **law
  directory** already protects; `allows-protected` on a stage of a law with no
  `protected:` list is a load error. What enforces it is the `diff-scope`
  check, and every `verdict` request carries the protected paths the attempt
  changed (path, glob, change kind) as its role input `protectedChanges`, so a
  judge sees them as data rather than reading the gnome's account of its work.
  There is no default list. Introduced by `harden-verification-integrity`
  (design D2, D3, D8). *Not:* a factory-owned path of the **envelope**,
  which the factory writes and the gnome may never touch whatever the law
  says.
- **`diff-scope`** — the built-in **verdict executor** that enforces the
  **protected paths**: it diffs the attempt commit against the **task base**
  from the factory clone's objects (not from the gnome's git) and fails with
  one finding per protected path changed — "protected path changed: <path>
  (by <glob>)" — unless the stage declares `allows-protected`, in which case
  each change is a finding of level `note`; it fails on a deleted protected
  file in every stage, and on a diff larger than the check's setting
  `max-changed-lines` (lines added plus lines removed, the **envelope** paths
  left out; absent means no cap). It reads the **attempt range**'s one source,
  and a run with no range (the in-place run) or a range that cannot be read
  fails it as infrastructure, never as an empty diff. It
  runs without a box, like the other box-less built-ins (`github-actions`,
  `scm-status`), and by the fail-fast rule it belongs first in a check list.
  Introduced by `harden-verification-integrity` (design D2). *Not:* a `shell`
  check running `git diff` in a box, which would read the gnome's own git.
- **Attempt range** — the pair (**task base**, attempt commit) a check round's
  changes are read over: the attempt commit is the round cell's closed round's
  snapshot, and the base is read from `task.json` at that commit. One source
  per run reads it, built at the run's assembly over the round cell, and
  answers the changed paths with their change kinds and the changed line
  count — the factory's envelope paths left out, renames read as a deletion
  and an addition — or that the run has no range (the in-place run), or that
  the range cannot be read; an unknown list is never read as an empty one.
  `diff-scope` and the protected changes of every `verdict` request take the
  answer from it. Introduced by `harden-verification-integrity` (design D2 as
  amended 2026-12-04). *Not:* a `merge-base`, which recomputes and moves.
- **Advisory check** — a **verify check** that declares `severity: advisory`
  (the default is `blocking`). Its verdict and findings are recorded in the
  attempt and published to the tracker tagged `advisory`, but for control flow
  it counts as passed: a non-pass never stops the check list, never fails the
  stage and never burns an attempt, and an infrastructure failure of it is
  recorded as unavailable and the stage proceeds. The engine reads the
  severity; executors never see it. Introduced by
  `harden-verification-integrity` (design D5). *Not:* a finding below the
  **verdict threshold** of a blocking check — that finding is kept but its
  check still decides the chain, while an advisory check decides nothing
  whatever it reports.
- **Findings** — structured, machine-readable observations reported to the
  tracker: message, optional location, optional details. Most come from a
  failed or noteworthy check and are fed back to the gnome on retry; a
  **denial** is a finding no check produced, so it is reported but never fed
  back. A round may also give findings with a **signal**. They are handed to
  the stage the signal sends the task to, and the ones that name a rule get a
  **finding fingerprint**. A signal that a **decision** gives carries none.
- **Quality failure** — an explicit non-pass verdict (red tests, judge
  findings); burns an attempt. **Infrastructure failure** — a verdict could
  not be obtained (network, 5xx); never burns an attempt.
- **Limit failure** — the third failure class: an executor stopped on a bound
  (turns, tokens, money, time), or the **usage snapshot** after a round exceeds
  the stage's bound — a money bound over an incomplete cost included, with the
  reason "cost unknown". It burns no attempt and ends the stage with the
  `BudgetExhausted` escalation naming the bound, recorded in the round's own
  commit beside the snapshot. Wire form: status `failed` with class `limit`.
  Introduced by `define-executor-contract` (design D4, D17); ADR 0020,
  decision 4. *Not:* a quality failure — the work was not judged; nor an
  infrastructure failure — a verdict was not sought.
- **Advancement** — what happens after a stage verifies: `auto` (the task takes
  the stage's **exit**) or `manual` (park at a **checkpoint** until a human
  returns the task). *Not:* a **signal transition**, which a passing round with
  a **signal** takes in place of the exit.
- **Reference pipeline** — a public repository whose `.gnomish/` tree is a
  working pipeline for one technology stack, listed in
  `docs/reference-pipelines.md` with a maturity level (`sketch`, `runs`,
  `hardened`) and the factory build it was tested on. Listed as-is, under its
  own repository's license. The maintainer adds an entry from an issue opened
  with the reference-pipeline form
  (`.github/ISSUE_TEMPLATE/reference-pipeline.yml`). *Not:* a reference file —
  nothing in the factory's build compares against it.
- **Reference file** — an approved sample committed for equivalence tests
  (e.g. `status-report-v1.reference.json`). *Never:* golden.
- **Executor role** — the kind of work one executor run is requested for, one
  of four: `transform` (change the working copy), `verdict` (judge the working
  copy), `decision` (choose among options) and `effect` (act outside the
  branch; vocabulary reserved, not executed yet). The role selects the request's
  role inputs, never its shape, and keys every **participant usage** entry. A
  stage needs `transform`, a check needs `verdict`; the law carries no role
  field. Type: `Role`. Introduced by `define-executor-contract` (design D14);
  ADR 0020, decisions 4 and 9. *Never:* "gnome", "judge" or "arbiter" as a role
  token, a record field or a usage key — those are render labels a report may
  print for `transform`, `verdict` and `decision`, not record vocabulary.
- **Participant usage** — the usage of one executor invocation within a round:
  its **executor role**, the executor's name, the judge check's index for a `verdict`,
  its **usage provenance**, optional wall time and per-tool aggregates, and per
  resolved model id the four token counts (input, output, cache creation,
  cache read) with an optional cost in USD — absent when the executor reported
  none, never zero. A round's record holds one `usage` list of them; each judge
  check is its own entry. One usage wire vocabulary spells them in the state
  file, the status report and the usage report. Type: `ParticipantUsage`.
  Introduced by `define-executor-contract` (design D14); ADR 0020, decision 9.
  The executor's name is the registry entry its executor block resolved to,
  the name dispatch ran (`claude` for an `agent-cli` block, the declaration's
  name for a `program`), never the block's type word; entries recorded before
  `extract-agent-round-runner` (design D12) keep `agent-cli` and are neither
  rewritten nor aliased.
  *Never:* executor usage, judge usage — the role-named slots the list replaced.
- **Usage provenance** — whether an executor reported its usage: `REPORTED` or
  `ABSENT`. An absent entry carries an empty model map and never renders as
  zero. A `REPORTED` entry with an empty model map is a known zero — an executor
  that mediated no model (a `program` that called none, the `command` built-in);
  `ABSENT` means the executor could not tell, and leaves the **usage snapshot**
  incomplete (`add-command-executor`, design D8). Type: `UsageProvenance`
  (introduced by `define-executor-contract`; ADR 0020, decision 9). *Not:* the **provenance** of untrusted text, which names
  where a piece of text came from.
- **Usage fold** — the one pure function that sums usage: it folds every
  **participant usage** entry of every round into a **usage snapshot**, and
  folding a round whose round token equals the snapshot's `through` changes
  nothing, so a round persisted again after a kill is never counted twice. The
  round writers of `TaskState`, the budget judgement, `gnomish usage`'s re-fold
  check and every renderer's sums go through it; no script, renderer or
  aggregator sums tokens or cost of its own (the dashboard's day view over
  already-folded ledger lines is the one named exception). Type: `UsageFold`
  in `domain/engine`. Introduced by `define-executor-contract` (design D15);
  ADR 0020, decision 10.
- **Usage snapshot** — the task's recorded `totals`: the **usage fold**'s
  result over every recorded round, by executor role × model × token kind, the
  cost as a lower bound (`priced`, `unpricedTokens` per role and model,
  `complete` — false while any folded token went unpriced or any entry was
  `ABSENT`, since an unreported cost is unknown, never zero), and its position — `rounds` folded and `through`, the last
  folded round token. Stored at the tip on every round and carried unchanged by
  lifecycle rewrites, because `status`, a resume on another instance and the
  budget check read only the tip; `gnomish usage` re-folds the rounds it walks
  and refuses a mismatch with it, naming both figures. Type: `UsageSnapshot`.
  Introduced by `define-executor-contract` (design D15); ADR 0020, decision 10.
  *Not:* a display total — the snapshot is a fold's output, never a sum a
  writer computed on its own.

## Executor contract

The one request and result contract every executor speaks, built-in or
external; the decisions are ADR 0020.

- **Executor contract** — the versioned JSON contract between the engine and an
  executor: a request (executor role, workspace, **abstract policy**, role
  inputs, settings, bounds, prior feedback, an optional continuation) and a
  result (**status**, an optional answer in the **answer slot**, usage,
  denials). The schema files in the repository are its single source of truth;
  one set of Java types mirrors them. Introduced by `define-executor-contract`;
  ADR 0020. *Not:* the plugin contract of trackers, which is a Java interface.
- **Built-in executor** — an executor compiled into the factory, a member of a
  closed set, run in process through the **mirror interface**; named by core
  (`BuiltInExecutors`), never by a discovered provider: a bundled jar's provider
  is not a built-in, and removing the **vendor bundle** leaves every built-in
  available. Introduced by `define-executor-contract` (design D1, D2); ADR 0020,
  decisions 1 and 2; the naming rule by `migrate-verify-to-executor-contract`
  (design D4).
- **External executor** — an executor that is a program in any language,
  spawned only through `TaskExecutionEnvironment.exec` (inside the box when the
  stage runs in one) and spoken to over the executor contract's JSON; a stage
  reaches it as type `program`. The factory's external adapter implements the
  **mirror interface** by spawning it. A new external executor changes no
  factory source file. Introduced by `define-executor-contract` (design D1);
  ADR 0020, decision 1.
- **Mirror interface** — the Java image of the executor contract: the
  interface `Executor` (`describe`, `start`, `poll`) over the one DTO set
  (`ExecutorRequest`, `ExecutorResult`, `Describe`). Built-ins implement it
  directly and the external adapter implements it by spawning, so no built-in
  has a result type of its own and the **conformance kit** covers both kinds.
  Introduced by `define-executor-contract` (design D2); ADR 0020, decision 2.
- **Executor declaration** — one entry of the law's `executors:` section (in
  `.gnomish/config.yaml`): a name mapped to its `type` (`program` or a built-in
  id), the argv of a `program`, its `settings`, the credential names it is
  granted and the egress hosts it may reach. A stage references it by `executor.name`; declarations
  come from the law commit only, never from operator configuration. Type of the
  name: `ExecutorName`. Introduced by `define-executor-contract` (design D5, D8).
- **Describe** — an executor's self-description, the handshake answered before
  first use: an integer protocol version (bumped only on a breaking change), its
  executor roles, its capabilities (`poll`, `cancel`, `streams_progress`,
  `resumable`, `signals`), a JSON Schema for its settings, its credential variable names,
  egress hosts, config-directory variable, the flags that disable repo-local
  policy sources, and its **policy enforcement level**. Unknown fields are
  ignored on both sides. Type: `Describe`. Introduced by
  `define-executor-contract` (design D5); ADR 0020, decision 5.
- **Describe preflight** — the step that runs `describe` once per declared
  `program` executor, through the execution environment, after the task's
  environment is live and before the engine starts, and checks the answer
  against the law: protocol version, the role each use site needs, the settings
  against the declared schema, credentials, egress, and a money bound over an
  executor that reports no usage. Invoked as the declared argv plus `describe`,
  the answer in the file `GNOMISH_RESULT_FILE` names. Every failure is the
  task's: a program that is absent, cannot answer, or disagrees with the law
  is a located configuration error, and a program that cannot be started or
  does not answer within the bound is an external failure; both park the task
  as an invalid law does, no attempt burned. The engine never sees a describe
  failure as a round, and no daemon condition opens (ADR 0019, decision 5).
  Introduced by `define-executor-contract` (design D5); ADR 0020, decision 5.
  *Not:* law load, where the `executors:` section is checked structurally and
  no process runs. *Not:* an **operator precondition** — the law names the
  program, so the failure belongs to the task.
- **Executor version pin** — the task state's record, per executor name, of the
  describe version of the first round that ran that executor: written by the
  round writer in that round's own commit (first version wins), carried
  unchanged by every lifecycle rewrite — advancement, decision reset, resume —
  as `totals` is, and kept in `state.json` as `executorVersions`. The engine
  pre-flight compares it, before any round, with what the **describe
  preflight** obtained for the run, and a difference escalates
  `PipelineMismatch` naming the executor and both versions. The executor's
  name and model need no pin of their own: they are law content, fixed by the
  law pin. The program binary is not pinned (proposal Q2). Types:
  `ExecutorVersions` (the pin), `DescribedExecutors` (what the run obtained),
  `ExecutorVersionCheck` (the comparison). Introduced by
  `define-executor-contract` (design D11).
- **Status** — the closed outcome of one executor run: `completed`; `failed`
  with class `quality`, `infrastructure` or `limit` (a **quality failure**, an
  **infrastructure failure**, a **limit failure**); or `pending` with a
  **pending key**. An unknown status token reads as `failed/infrastructure`
  naming the token. One engine component, `ExecutorOutcomeClassifier`, maps it
  to attempt accounting and escalation; no adapter decides a class. Type:
  `Status`, its class `FailureClass`. Introduced by `define-executor-contract`
  (design D4); ADR 0020, decision 4. *Not:* the round result the engine
  records (passed, quality failure, cannot verify, decision needed), which it
  derives from the status, the answer and the checks. *Never:* a vendor exit
  code as an outcome — it carries no meaning to the engine.
- **Answer slot** — the optional structured answer of an executor result,
  beside its **status**: `verdict` (SARIF 2.1.0 findings; pass or fail is
  derived by the engine from the result levels against the check's threshold,
  never declared), `select` (the chosen option, an optional ranking, a
  rationale), `decision-request` (a question, at least two options, an optional
  **continuation key**) or `signal` (the name of a **signal** the law lets the
  stage give, with optional SARIF 2.1.0 findings). The findings of a `signal`
  answer judge nothing: whether the round passed is for its verify checks to
  say. They are handed to the stage the signal leads to, and a finding at level
  `error` that repeats may stop the transition (**no-progress exit**). A
  malformed answer is never read as a pass. Type: `Answer`. Introduced by
  `define-executor-contract` (design D4); the kind `signal` by
  `add-signal-transitions` (design D5); ADR 0020, decision 4. *Not:* a status —
  a decision request is `completed` with a `decision-request` answer, never a
  status of its own.
- **Pending key** — the opaque key an executor returns with status `pending`,
  for a run it has not finished; the factory hands it back to `poll` and never
  interprets it. A `program` executor is polled the way it is started: the
  declared argv with the word `poll` appended, the same request on standard
  input, the key in the variable `GNOMISH_PENDING_KEY`, the result in the file
  `GNOMISH_RESULT_FILE` names. A poll of a program whose describe declares no
  `poll`, or with a key this executor neither received from its own `start` or
  `poll` nor adopted from a pending record, is an infrastructure failure and
  spawns no process. An executor declaring `poll` keeps every key it issued for
  a run pollable until the run ends, and a poll of an ended run's key returns
  that run's terminal status and answer again, never a new run. For a
  **verdict executor** the engine owns the wait: `PendingPoll` persists the key
  with the check identity, the attempt, the round token and the start time in
  the task-branch state (an entry of the open round's list
  `TaskState.pendingPolls`, type `PendingPollRecord`, design D21) in one
  commit with its register, pushed, before the first `poll`; a key a `poll`
  replaces is persisted the same way before the next `poll`. Resume on any
  instance polls the recorded key and never calls `start` again; a `program`
  executor adopts a recorded key it never issued, and only over a working copy
  unchanged against its `HEAD`. The key is capped in size; an oversized key is
  cannot-verify. For a `transform` round whose executor declares `poll` the
  engine owns the wait the same way, through the same `PendingPoll`: the
  entry's subject is the round itself (`PendingSubject`: `Check` for a verify
  check, `Round` for the round), it lands in the **pending round commit** above
  the round's **pending-round snapshot**, and the polls continue the round the
  `start` opened — one round token, one close, no new round per poll. A poll
  writes nothing on the task branch except the pending round commit of a key it
  replaced; the wait runs at the factory's pending interval and ceiling
  (default 30 s and 24 h, counted from `since`), set by neither the law nor
  describe. A resumed round polls its recorded key and never calls `start`. A
  `pending` from a `transform` executor whose describe declares no `poll` is an
  infrastructure failure naming the limitation. Type: `PendingKey`, in the
  JDK-only `:pendingkey` leaf both the engine and the executor contract carry
  (one type on every layer, design D20
  of `migrate-verify-to-executor-contract`); the keys a run issued or adopted are held by
  `PendingRuns`. Introduced by `define-executor-contract` (design D2, D3, D4,
  D6); ADR 0020, decisions 2 and 4; persisted, rotated, retained and adopted
  by `migrate-verify-to-executor-contract` (design D2, D7, D11, D12, D14);
  extended to the `transform` round by `extract-agent-round-runner` (design
  D11, D14).
  *Not:* a **continuation key**, which resumes after an answer rather than
  waiting on an unfinished run.
- **Wait hint** — the optional `pollAfterMillis` of a `pending` result: the
  fewest milliseconds, from 0 to 86 400 000, after the answer before the engine
  polls the **pending key** again. A lower bound beside the check's interval
  (the next poll waits for the larger of the two), never a faster poll, and
  never past the check's timeout. Relative, never an instant — the executor's
  clock is not the factory's — and not persisted. On another status, or out of
  range, the result reads as `failed/infrastructure` naming the field; an
  in-process built-in's result is refused at construction. Field:
  `ExecutorResult.pollAfterMillis`. Introduced by
  `migrate-verify-to-executor-contract` (design D19). *Not:* the GitHub
  core's rate-limit pause (`RateLimit`), which `scm-status` turns into one.
- **Pending state** — the optional `pendingState` of a `pending` result, one of
  `running` (every awaited subject seen, one still running), `unreported` (an
  awaited subject never appeared on the polled commit) or `unobserved` (the
  source could not be read this time, such as a rate limit). At a check's
  timeout the engine reads the last pending answer: `unreported` or
  `unobserved` resolve as cannot-verify whatever the declared timeout class;
  `running`, no state and an unknown token keep it. The names of what is
  awaited stay in the `reason`, shown and never decided on. Type:
  `PendingState`, the contract's and the engine's (`domain.engine`), one to
  one. Introduced by `migrate-verify-to-executor-contract` (design D19).
  *Not:* a **status** — it qualifies `pending`, never replaces it.
- **Infrastructure reason** — the optional `infrastructureReason` of a
  `failed/infrastructure` result, named by the component that observed the
  failure: `environment` (the container runtime could not create the
  request's box, or the box's guard was not running around the request),
  `no-result` (no result the factory could read or verify), `deadline` (a time
  bound the factory enforces ended the run), `refused` (a rule or a failed
  protection check a repeat would meet again or a human must inspect),
  `quota` (the provider's account is out of a quota that resets by itself) or
  `credit` (the provider's account is out of prepaid credit). Three reasons are
  acted on. `environment` drives the **retry**, so only factory code names it:
  read from an executor's own result file it is no reason, and a site in doubt
  names another. `quota` and `credit` are a **provider hold**: an executor
  reports them in its own result file, and they end the run as a hold, never
  as an escalation (`add-subscription-limit-gate`, design D2, D3; ADR 0023).
  An unknown token reads as no
  reason; on any other status the field is ignored. The reason is no field of
  the engine's result: it reaches reports as the token opening the failure's
  reason ("environment: …"). Type: `InfrastructureReason` (`:executor-contract`).
  Introduced by `add-decision-arbiter` (design D13); ADR 0022. *Not:* a
  **status** or a failure class — it qualifies `infrastructure` and changes no
  attempt accounting; nor the free-text `reason`, which it heads.
- **Pending turn** — what a check round's request on the engine port carries
  when it continues a pending run: the **pending key** and where the engine
  took it from — `ISSUED` (this run's own `start` or `poll` returned it) or
  `RECORDED` (read from the pending record on resume, by the resume path
  only). A request with no turn is a `start`; with one, the check round polls
  the key. Type: `PendingTurn` (`domain.engine.port`). Introduced by
  `migrate-verify-to-executor-contract` (design D14).
- **Continuation key** — the optional key a `decision-request` answer may
  carry; reserved vocabulary of the wire contract. A key names only state
  that every factory instance reaches: an executor whose conversation lives
  on the worker (a process, a machine's files, a box) declares no `resumable`
  and returns no key. The engine sends no `continuation` in this version — a
  returned key is read and dropped, and the round after an answer is a fresh
  `start` that carries the **decision** in its briefing. No agent executor
  returns one: an agent dialect declares no `resumable` and renders no session
  flag, and the **agent round runner** removes a key the agent wrote. Opaque
  to the factory. Introduced by `define-executor-contract` (design D4); ADR
  0020, decision 4; restricted to reachable state by
  `extract-agent-round-runner` (design D4 as amended 2026-11-21). *Not:* a
  vendor session id — a CLI session is a file on the machine that ran it, no
  record; nor a **pending key**; nor the **round token**, which the
  orchestrator mints and the executor never sees as a key.
- **Agent round runner** — the one executor implementation for every agent
  CLI: it runs one round of an **agent dialect** in every **executor role**,
  owning everything that is the same for every vendor — the launch, the
  output drains, the round's bounds (silence, startup, overall), the answer
  in its **answer form** and its validation against the contract, denials and
  the working-copy check after a read-only role. An answer that fails
  validation is the round's quality failure for `transform` and cannot-verify
  for `verdict` and `decision`. Its describe is the dialect's; it declares no
  `resumable`. Type: `AgentRoundRunner`. Introduced by
  `extract-agent-round-runner` (design D1, D15). *Not:* the dialect, which
  holds every vendor fact.
- **Agent dialect** — what one agent CLI vendor contributes to a round, and
  nothing else: the describe fields, the argv a request renders to (the
  **abstract policy** compiled into the vendor's flags), the parse of one
  output line into the dialect's own events and the vendor-neutral progress
  they imply, the round's usage, the **answer form** per role, the final
  answer, and the mapping of the exit to a status. A vendor's event model never
  leaves its dialect package, and a dialect continues no vendor session. The
  Claude dialect is the one built. Type: `AgentDialect`. Introduced by
  `extract-agent-round-runner` (design D1, D4, D15). *Not:* an executor — a
  dialect becomes one only inside the **agent round runner**.
- **Repo-policy isolation** — what keeps an agent CLI from reading policy out
  of the working copy (a `.claude/settings.json`, a `.mcp.json` a gnome could
  write): the **describe** declares a configuration-directory variable and the
  flags that switch repo-local policy sources off, and the **agent round
  runner** applies both on every round — the flags appended to the dialect's
  argv, the variable naming the **round configuration directory**. A describe
  declaring neither is refused. The Claude dialect declares `CLAUDE_CONFIG_DIR`
  and `--setting-sources=user`; `--strict-mcp-config` is its policy
  compilation's, rendered on every round, so no flag has two owners. Type:
  `IsolationArgv`. Introduced by `harden-verification-integrity` (design D4).
- **Round configuration directory** — the directory an agent round's
  configuration-directory variable names: a fresh path in the round
  environment's scratch area, holding only the factory's empty `settings.json`
  when the CLI starts. The CLI writes its own state there during the round; no
  later round is handed it, and it leaves with the scratch area (the host
  round's environment at the round's end, the box with its attempt). No login
  file from the operator's home is copied in: a round's credentials are the
  describe's credential variables only. Introduced by
  `harden-verification-integrity` (design D4). *Not:* the operator's
  `~/.claude`.
- **Answer form** — how an agent dialect's agent hands over its answer in one
  role, declared by the dialect: *schema-enforced* (the CLI is handed the
  answer's schema, returns a validated object as its final reply and repairs a
  mismatch itself, under its own retry cap) or *agent file* (the agent writes
  the **answer file** itself). Whatever the form, the **agent round runner**
  validates the answer against the contract; the factory adds no repair round
  of its own. The Claude dialect declares schema-enforced for `transform`,
  `verdict` and `decision`. The form also decides the round prompt's
  instruction for asking a decision or giving a signal, and whether the agent
  gets a write allowance on the answer path. Type: `AnswerForm`
  (`SchemaEnforced`, `AgentFile`). Introduced by `extract-agent-round-runner` (design D15).
  *Not:* the **answer slot**, which is what the answer is, not how it arrives.
- **Answer file** — the one file a round's structured answer (a verdict, a
  selection, a `decision-request` or a `signal`) lands in, at the path
  `GNOMISH_ANSWER_FILE` names. In a branch mode an agent round's answer file
  lives under the task's envelope, named by the round's stage, attempt and
  **round token** (`EnvelopePaths.answerFile`,
  `.gnomish-task/decisions/<stage>-a<attempt>-<token>.json`), so the branch
  keeps it and a stale file of another round is never read; in the git-less
  in-place mode it is a per-round file outside the workspace, removed with the
  round. Who writes it follows the **answer form**: under schema-enforced the
  **agent round runner** writes the validated answer there before the round
  closes, and the agent is granted no write under the envelope; under agent
  file the agent writes it, through a `writeExactly` allowance on that one
  path; a `program` executor writes its own. It has one read, `AnswerFileRead`,
  for the live round, a `program` and the recovery of a snapshot alike: absent,
  a contract answer, or refused with its cause — never turned into a question.
  Introduced by `define-executor-contract`; the agent's file and its one read
  by `extract-agent-round-runner` (design D3, D15). It replaced the agent's
  former decision file.
- **Abstract policy** — what a request allows the executor to change, stated
  without any vendor's vocabulary: `readOnly`, `writeExactly(path)` or
  `workspaceWrite`. The executor compiles it into its own mechanism; after a
  `verdict` or `decision` run the factory checks through the execution
  environment that the working copy is unchanged and refuses the answer on a
  change. Type: `Policy`. Introduced by `define-executor-contract` (design D6);
  ADR 0020, decision 6. *Never:* a vendor tool name (`Read`, `Grep`,
  `allowedTools`) as a policy.
- **Policy enforcement level** — how strongly an executor enforces the
  **abstract policy**, declared in its **describe**: `OS_SANDBOX`, `TOOL_GATE`,
  `AGENT_ASKS` or `PROMPT_ONLY`. A declaration, never trusted alone — the
  factory's own working-copy check verifies it. Type: `EnforcementLevel`.
  Introduced by `define-executor-contract` (design D6, D7); ADR 0020,
  decisions 6 and 7.
- **Result reader** — the one reader of every factory-named result path: the
  result and **answer files** (`GNOMISH_RESULT_FILE`, `GNOMISH_ANSWER_FILE`),
  a command check's findings file and a program's
  describe output. It caps the size with a truncation marker, treats the bytes
  as inert data, wraps every text field as **untrusted text** and reports a
  parse failure as a typed outcome; no other component reads such a path, and
  an executor's stdout and stderr are logs, never a result. Type:
  `ResultFileReader`. Introduced by `define-executor-contract` (design D3,
  D10); ADR 0020, decision 3.
- **Conformance kit** — the executable definition of "speaks the executor
  contract": `gnomish executor verify <program>` runs a candidate through every
  conformance case — `describe`, `settings-schema`, `transform`, `verdict`,
  `decision` (each declared role; an undeclared one is not applicable),
  `unknown-role`, `oversized-output`, `stderr-noise`, `non-json-stdout`,
  `pending-poll`, `pending-repoll`, `quota-hold`, `unknown-request-fields`,
  `malformed-answer`, `signal` — fifteen cases, one line per case. The
  `pending-poll` and `pending-repoll` cases run only against a candidate whose describe
  declares `poll`, under the settings the command's `--pending-settings` option
  carries (a JSON object; the reference executor's is `{"defer":true}`), and are
  not applicable otherwise; `pending-repoll` polls the key that ended the run
  once more and passes only when the run's terminal status and answer come back
  unchanged (the idempotent re-poll). The `quota-hold` case runs only under the
  settings the command's `--hold-settings` option carries (a JSON object; the
  reference executor's is `{"hold":true}`), and is not applicable without them:
  a start under them passes only when it answers a provider hold the factory
  reads whole — `failed/infrastructure` with the reason `quota`, a `resumeAt`
  and a non-empty `modelScope`, the result schema accepting the document.
  The `signal` case runs only against a candidate whose describe declares
  `signals`: its `transform` request offers one name in `roleInputs.signals`, and
  it passes only when the candidate completes with a `signal` answer of that name.
  There is no `cancel` case: `cancel` is a declared capability without an
  operation (ADR 0020, decision 5). Its core drives the
  **mirror interface**, so a built-in executor runs the same cases in process.
  Type of the case list: `KitCase`. Introduced by `define-executor-contract`
  (design D2, D18, D19); the re-poll case by `migrate-verify-to-executor-contract`
  (design D11); the quota-hold case by `add-subscription-limit-gate` (design
  D2); the signal case by `add-signal-transitions` (design D23,
  D24); ADR 0020, decisions 2 and 5.
- **Reference executor / misbehaving fake** — the two executors the factory's
  own specs run, both committed **stand-in** presets of the `executor` table
  (`StandIn.executor('reference')`, `StandIn.executor('break-<case>')`) with no
  factory dependency. The reference executor passes every case of the
  **conformance kit** and is the executor of the end-to-end suite: it answers
  `describe`, `start` for the three live roles, `pending` then `poll` under
  the settings `{"defer":true}`, a quota hold under the settings
  `{"hold":true}`, and the first signal a `transform` request offers;
  it answers no `cancel` and declares no
  `cancel` capability, and refuses a role it does not list. Each preset of the
  misbehaving fake breaks exactly one of the kit's fifteen named cases; there is
  no `break-cancel`. Introduced by `define-executor-contract` (design D18). *Not:* a shipped artefact — executor
  authors run the kit against their own program.
- **Verdict executor** — an executor run in role `verdict` for a **verify
  check**: a built-in (`files-exist`, `shell`, `github-actions`, `http`,
  `scm-status`) or a law-declared `program` whose describe lists `verdict`; a
  check naming an executor without that role is a located load error. It
  reports a **status** and a SARIF answer only and constructs no verdict: pass
  or fail is derived by one engine component, `VerdictDerivation`, from the
  answer's result levels against the check's **verdict threshold**, and a
  shell exit code carries no verdict meaning. A malformed answer is
  cannot-verify. A verdict executor declaring `poll` may answer `pending`; the
  engine then owns the wait through the **pending key**. A `program` verdict
  executor declaring credentials runs in a fresh box whose egress allowlist is
  the law's `executors.<name>.egress` grant, bounded by its describe (a granted
  host the describe does not declare is refused before the first round) — no
  check runs in the round's box, and a manifest declaring the removed
  `verifyIn` key is a located load error naming its removal; a credentialed
  built-in runs in the factory process under the in-process egress guard,
  admitted by its operator connection, the connection's `egress` list, the
  operator's `factory.egress.in-process` scope and its describe's `egress`, and
  its token enters no box. A built-in that mediates no model reports usage `REPORTED` with an
  empty model map. Introduced by `migrate-verify-to-executor-contract` (design
  D1, D5, D6, D13). The agent entry `claude` is a verdict executor too, but a
  check reaches it only through a **judge** check's executor block, never by
  `executor: claude` (`extract-agent-round-runner`, design D12).
- **Verdict threshold** — the lowest SARIF result level that fails a **verify
  check** under the engine's verdict derivation: `error` (the default),
  `warning` or `note`. A result at or above it fails the check; one below it is
  kept as a finding and does not fail it. Declared per check as `threshold`.
  Type: `Threshold`. Introduced by `migrate-verify-to-executor-contract`
  (design D5).
- **SCM-status reader** — the built-in **verdict executor** `scm-status`: it
  reads the named verdicts the SCM holds for the attempt SHA — GitHub Checks
  and Commit Statuses, Gitea statuses — so any CI that publishes statuses to
  the SCM is covered with no per-CI code. It takes the latest verdict per
  context, verifies the reported SHA equals the attempt SHA, answers `pending`
  while any of the check's **expected contexts** is absent or running, backs
  off on a rate-limit answer, and fails with a finding per failed context. Its
  connection is the one the operator configures for the executor
  (`factory.check.scm-status`, inline or by a `factory.connections` profile),
  its token resolved through the secrets port, never through the tracker's
  subsection. Compiled into core in `adapters/scm` beside `github-actions`,
  outside the github vendor bundle. Introduced by
  `migrate-verify-to-executor-contract` (design D3, D4). *Not:* the
  `github-actions` built-in, which reads workflow runs by commit and their job
  logs.
- **Expected contexts** — the non-empty list of context names an `scm-status`
  check declares as `expected`: the verdicts it waits for on the attempt SHA. A
  missing or empty list is a located load error. An expected context still
  absent when the poll times out is an infrastructure failure whatever the
  check's timeout class, and the finding and log line name every context still
  absent. Names live in the CI, so a renamed workflow is caught only by that
  timeout, never at load. Introduced by `migrate-verify-to-executor-contract`
  (design D3; FR4, UX1).

## Base ref resolution

The vocabulary of "which ref does this task branch from, and where does its
law come from" — introduced by `add-base-ref-resolution`. See
`docs/adr/0005-dependency-outage-accounting.md` and
`docs/adr/0006-base-refresh-fetch.md` for the mechanisms behind the remote
outage gate and the refresh fetch, and
`docs/adr/0007-pipeline-law-source.md` for the law-source abstraction, the
trusted/task tier split, and the law-root rule.

- **Base ref** — the git ref (branch, tag, or commit SHA) a task branch is
  created from, decided by one fixed priority order: an explicit `--base`
  argument, else the task's `base` **designator** validated against the
  **allowed bases**, else the configured `task-branch.base.default`, else the
  repository default branch as the remote reports it, else — manual `run`
  only — the clone's local `HEAD`. Recorded as a **base pin** at task
  creation; resume reads the pin and never re-resolves.
- **Allowed bases** — the project-configured list of ref-name patterns (each
  with an optional `development` | `release` role) a task's `base`
  designator is validated against, under `task-branch.base.allowed`. It
  bounds only the per-task selection: an explicit `--base` and the
  configured `default` are not matched against it. A `default` outside the
  list, or a selection rule declared for a kind with no allowed bases, is a
  located load error. *Never:* menu.
- **Designator** — a per-task selection of a given kind, carried in the
  `fetchTask` facts in one of three shapes: absent, a single value, or a
  conflict listing every value found — classified by one function shared
  across tracker adapters, which supply only the candidate values from their
  own representation (a GitHub label rule, a future Jira native field).
  `base` is the first kind; `type` (task routing) is the next, added by a
  later change on the same mechanism.
- **Base pin** — the `(resolved ref, ref kind, SHA, source rule)` record
  written into `task.json` at task creation. The **ref kind** is the
  namespace origin held the name in — branch, tag, or commit — as the refresh
  established it; a pin written by the manual tier, which classifies nothing,
  carries no kind. Resume reads the pin at the task branch's **registered
  commit**, so a pin the gnome writes above it is never read (in the
  container tier; host mode carries no such claim), and never re-resolves the
  base from tracker data or configuration: it refreshes the pinned name in
  the pinned kind's namespace only, so a name later reused in the other namespace
  neither redirects nor parks the task. The SHA is not a second way of
  finding the base — it *is* the commit the task branch was created from,
  read once from the refresh's destination ref (`docs/adr/0006`).
- **Task base** — the commit the task branch was created from, recorded once
  in the task record (`task.json`) as `baseCommit` when the branch is created,
  and read at the **registered commit**. It is what "the task's whole work"
  is measured against: `diff-scope` diffs the attempt commit against it, and
  the usage history walks `<baseCommit>..<registered commit>`. *Not:* the
  **base pin** — the pin records the base's resolved name, kind and rule
  beside the same commit, and a base ref may move on afterwards while the task
  base never does; *Not:* the registered commit, which is the factory's latest
  record, not the task's start.
- **Law commit** — the commit a task's pipeline law (`.gnomish/` stage
  manifests, stage instructions, judge criteria) is read from once a ref has
  been resolved for it: the pinned SHA on a fresh start, the current tip of
  the pinned ref name on resume (a tag or SHA base makes the two equal). Read
  through git objects; the factory clone's working tree, index, and `HEAD`
  play no part in it.
- **Law root** — the one root every stage file reference (`instructions`,
  `criteriaFile`) resolves against, in every medium: the `.gnomish/`
  directory of the law commit, or of the working tree in in-place mode and
  manual `run` without `--base`. Distinct from the **working copy root**,
  which the external-check pin guard and artifact output paths resolve
  against instead:

  | Manifest field                                  | Relative to            |
  |-------------------------------------------------|------------------------|
  | `instructions`, `criteriaFile`                  | law root (`.gnomish/`) |
  | external-check pin paths, artifact output paths | working copy root      |

  A symlink entry at any segment of a reference's path under the law root is
  refused as unreadable, never followed, regardless of its target.
- **Trusted tier** — the half of pipeline configuration (`tracker:`,
  `task-branch:`, and future selector sections) bound once at `serve`/`take`
  startup, from the refreshed repository default branch, and never re-read
  per claim: a merged change to it takes effect only on the next start.
- **Task tier** — the half of pipeline configuration (stages, stage
  instructions, judge criteria, the remainder of `config.yaml`) bound per
  task from the task's own law commit.
- **Origin contact** — the fact a successful base refresh (or resume bind)
  carries about the path it took: either the factory reached **origin** for
  the answer — a branch or tag fetch, or a fetch of a commit the clone
  lacked — or the answer came from the **clone alone**, with no network
  round trip: a commit object the clone already held, or a resume bound from
  the local tip in a clone with no `origin` remote. It is set by the adapter
  at the return the path arrives at, never derived from git's output, and it
  costs no extra call. Only the **remote outage gate** reads it.
- **Daemon condition** — one precondition a running `serve` daemon holds the feed
  on: the remote (the remote outage gate below) or an operator precondition — the
  container runtime, the clone's ref format, the image contract, the image's git
  floor, the tracker's egress, the runtime's free space (`RUNTIME_DISK`). While any is open the feed claims nothing and reads nothing from the
  tracker; each is probed by the check that opened it, and only a passing probe
  closes it. Owned by `DaemonConditions`; opened only by a typed refusal. ADR
  0019. *Not:* a task failure — no abort is charged. *Not:* a **provider
  condition** (Task coordination) — a daemon condition is one instance's own,
  held in its memory, opened by its own refusal and closed only by its probe;
  a provider condition belongs to a model provider's account, is recorded once
  in the tracker for every instance, is never probed, and ends by its time
  and a completed round, or by a human.
- **Operator precondition** — something the factory needs from the operator's
  setup and cannot fix itself (a reftable clone, a reachable container runtime,
  an image with this factory's contract and git floor, enough free space in the
  runtime for a box — met wherever in a run a box is created). Assessed by `serve`
  before its first claim; met after a claim, it is
  `TakeResult.OperatorPreconditionUnmet` (exit 8) and, under `serve`, a daemon
  condition. Its truth is the same for every task; a precondition whose truth
  depends on the task's own law (a program the law declares) is the task's and
  parks that task instead (ADR 0019, decision 5). ADR 0019.
- **Remote outage gate** — the first daemon condition: the one daemon-level state per remote target that
  a slot's base-refresh (or default-branch-discovery) reachability failure
  opens: while open, the feed claims nothing and the daemon probes the
  remote with a tracker-free reachability check on a jittered, growing,
  capped interval; the first successful probe closes it. Transitions are
  operator events and a `remote` snapshot section beside `tracker`; the probe
  interval resets to idle only after the first successful base refresh
  following a close, never on the probe itself — and only a refresh that
  contacted origin counts: a refresh served from the clone alone neither
  resets the interval nor advances the remote's last successful contact
  time, since it is no evidence that origin answered. The outage is charged
  to the daemon, never to any task's abort accounting.

## Sandbox

- **Box** — the disposable isolated execution environment a gnome's round or
  a check runs in, created for one attempt or one request and never entered
  again once its work is taken: a **round box** for the round, a
  **verification box** for the checks; the states a box passes through and
  who moves it are decided in
  [ADR 0021](adr/0021-one-box-per-attempt.md), and the operator's view is in
  [the sandbox guide](guides/operator-guide-sandbox.md#one-box-per-attempt-and-the-verification-box).
  *Not:* a synonym for container — a box may be a container or a VM.
- **Declared volume** — a path an image's Dockerfile marks with `VOLUME`. The
  factory makes every declared path ephemeral (a size-bounded `tmpfs`) unless
  it already mounts that path explicitly, so no anonymous volume is ever
  created; content the image ships under a declared path is therefore not
  visible in the box. *Never:* implicit volume, image volume.
- **Image contract** — what the factory assumes about a box image, at one
  contract version: the `gnome` user (uid 1000) owning `/gnomish/**`, the
  root-owned control surfaces (`/etc/gnomish`, the agent policy in
  `/etc/claude-code`) and home with only declared directories gnome-writable,
  the egress guard's proxy in the environment, `git` at the factory's floor,
  `curl`, and the helpers `gnomish-trust-ca`, `gnomish-home-dir` and
  `gnomish-verify-image`. The version, the guard alias and the guard port have
  one source, `sandbox-image/image-contract.properties`; an image states its
  version in the label `io.gnomish.image-contract`, and the factory refuses a
  box image whose label is missing or names another version. Introduced by
  `add-sandbox-base-image`. *Not:* the capability passport, which describes a
  sandbox backend, not an image.
- **Sandbox base image** — `ghcr.io/oinsio/gnomish-sandbox-base`, built from
  `sandbox-image/` and published with every release: Ubuntu LTS carrying the
  whole image contract and no agent CLI, toolchain or credential. An
  operator's box image builds `FROM` it and adds only a toolchain and the agent
  CLI. Introduced by `add-sandbox-base-image`. *Not:* the reference recipe
  (`docs/examples/sandbox-image/`), an operator image built on it. *Never:*
  sandbox template, parent image.
- **Passport (capability passport)** — the capability declaration a sandbox
  backend ships with its binding (isolation level, egress control, ...). A
  stage's needs are reconciled against the bound adapter's passport,
  fail-closed; the factory core owns the trust table mapping each trusted
  binding id to the passport it is expected to declare.
- **Guard** — the egress proxy on the host (mitmproxy-based); the only
  network exit the box has, enforcing a default-deny allowlist and logging
  denials.
- **Allowlist** — the explicit list of permitted egress destinations; the
  default is deny. *Never:* whitelist.
- **Denial** — one egress attempt the guard refused, recorded as a finding
  (destination host, port, and for plain HTTP the method and query-free path —
  never a request body). A denial is observability, not a gate: it rides the
  attempt it happened in into the report and changes no verdict, no stage
  outcome, and no retry feedback. *Never:* block, violation.
- **Guard start** — one run of the guard's addon, from its load to the end
  of its container's process. Each start mints its own id (32 lower-case hex
  digits, drawn from a secure random source when the addon loads) and numbers
  its records from one. A guard container restarted under the same container
  id is a new start, so the start id, not the container id, is what keeps
  two starts' records apart. Introduced by `fix-egress-denial-channel`
  (design D3, D4). *Not:* the guard container. *Never:* guard session, guard
  epoch.
- **Record stream** — the guard container's standard error, which only the
  addon writes: every **denial record** travels on it, and nothing else does.
  The reader takes this half of `docker logs` and never parses the other
  half, the guard process's own output, so no line of that half can become a
  record whatever it holds. Introduced by `fix-egress-denial-channel`
  (design D1, D2). *Not:* the guard container's whole log, which holds both
  streams.
- **Denial record** — one line the guard's addon writes on the **record
  stream**: exactly one JSON object with a fixed envelope (`gnomish` =
  `egress`, `v` = 1, the **guard start** id, the record's sequence number
  within that start, a type) and the type's own fields. Three types exist:
  `deny` (one refused request: kind, host, port, and for plain HTTP the
  method and the query-free path), `selfcheck` (the first denial of the
  self-check's probe destination in a start, which becomes no finding and is
  what the self-check reads back), and `overflow` (the running count of
  denials suppressed beyond the guard's cap, written at doubling counts). A
  count of denial records, such as the guard's cap or "the guard held two",
  counts `deny` records. One reader owns the parse (`GuardRecordParse`); a
  line that is not a whole record of this shape is no record and is only
  counted. Type: `GuardRecord`. Introduced by `fix-egress-denial-channel`
  (design D3, D6, D7).
- **Denial identity** — the pair of the **guard start** id and the record's
  sequence number in that start, recorded beside the finding. It makes a
  re-read idempotent: denials already recorded at the branch tip are matched
  by identity and attached once, so a read that starts again from the guard's
  first record degrades to a no-op rather than to duplicates. An identity
  recorded before `fix-egress-denial-channel` pairs a container id with a
  daemon timestamp; it stays valid and matches no new denial. Type:
  `DenialIdentity` (`source`, `event`). *Never:* denial id, event key.
- **Loss marker** — a synthetic finding emitted into the denials list for a
  gap in one **guard start**'s numbering: the read saw a record more than one
  above the last number it read for that start, so the records between were
  written and never read (evicted from the read's window, or a write that
  failed after its number was taken). It states the count, which comes from
  the writer's numbering, and names the guard start; nothing is inferred from
  the size of a read. It travels the same findings channel as denials, so a
  reader tells "this task had no denials" from "this task's denial data was
  lost" without leaving the report. It carries no **denial identity**.
  *Never:* gap record, loss counter.
- **Overflow finding** — the one synthetic finding a read emits for a
  **guard start** whose cap was reached: from the largest suppressed count
  the start's `overflow` **denial records** carried, it states that at least
  that many further denials were refused and are not listed. The count is a
  lower bound, since the guard writes the running count only at doubling
  points. It travels the findings channel beside the **loss marker** and
  carries no **denial identity**. Introduced by `fix-egress-denial-channel`
  (design D7). *Not:* a loss marker — an overflow finding counts denials the
  guard chose not to write, a loss marker records the guard wrote and the
  read did not see.
- **Interrupted-round denials** — the list in a task's `task.json`
  (`interruptedRoundDenials`) of the denials of rounds that no process
  finished: a round killed with its process has no attempt record and no
  escalation to hold what its guard refused, so the task holds it. Before a
  factory process removes a **kept box** it reads the box's **guard**; the
  denials whose **denial identity** no record at the **registered commit**
  reports are appended, once each, by the *denials commit*
  (`gnomish: task interrupted-denials`), a lifecycle commit of the factory's
  own that rewrites `task.json` alone, records no outcome and moves no
  position, and only then is the box removed. No denials commit is written on
  an interrupted verification or on a registered commit with no envelope (a
  delivered task): a verifiable interrupted verification's resumed round
  takes the denials into its own attempt record instead, and otherwise one
  coded WARN (`[GF222]`) is their only trace. Every later rewrite of
  `task.json` keeps the list; it changes no derived field, no verdict and no
  feedback. The status report shows it as a section of its own, apart from
  every finished round's denials; the tracker reports and the task list do
  not. Type: `TaskRecord.interruptedRoundDenials`. Introduced by
  `fix-egress-denial-channel` (design D16). *Not:* the denials of a round
  whose executor died or timed out, which the escalation's
  `lastEscalation.denials` carries.
- **Artifact depot** — a host-side proxy for package registries; the box
  talks only to it, and it alone talks to the upstream registries.
- **Docker-strategy ladder** — the ordered escalation of ways to give a task
  Docker without handing over the host: from CI-hosted checks (step 0) up to
  a real Docker daemon inside a per-task VM (step 3).
- **Fail-closed** — when protection cannot be established or verified, the
  task does not start; never "run unprotected".
- **Transfer** — one factory git fetch or clone as a value: the argument
  list and the environment built by the one transfer owner from a transfer
  source and one refspec, carrying the deny-by-default set of ADR 0008 (no
  tag auto-following, no `FETCH_HEAD`, no submodule recursion, no prune,
  validated objects, a closed protocol allowlist). *Not:* a push — pushes
  are not transfers and keep their own argv. *Not:* a narrow fetch, which
  is the base refresh's branch or tag transfer from `origin` (ADR 0006), one
  kind of transfer among several. *Never:* fetch recipe, flag set.
- **Transfer source** — where a transfer reads from, one of a closed set of
  kinds each carrying its own protocol allowlist and configuration
  isolation: the trusted `origin` remote, a task container reached over the
  `ext::` transport, or the operator's clone as the seed path of a box's
  working copy. A new sandbox backend adds a kind, never a flag list.
  *Never:* remote kind, fetch target.
- **Git invocation policy** — how the factory runs every git process of its
  own: a closed set of command-scope `-c` pairs that neutralize the keys of a
  clone's local configuration that run a program or change what git reads or
  writes (hooks, commit and tag signing, the filesystem monitor, branch
  tracking writes, background maintenance and garbage collection, replace
  refs), and the inherited per-process configuration variables removed from
  the environment. The clone's configuration is untrusted input, never the
  factory's storage: the factory reads no policy from it and writes nothing
  into it. One owner, `GitInvocation` in `:gittransfer`, builds the whole
  command line for both git launchers and opens every transfer. Introduced by
  `own-git-invocation-policy`; the reasoning is ADR 0012
  (`docs/adr/0012-git-invocation-policy.md`). *Not:* the transfer set — the
  deny-by-default set of the git transfer policy (ADR 0008) that a transfer
  adds after the invocation policy's pairs. *Not:* the in-box git of a task
  environment, which is outside the policy.
- **Exec launch** — one `docker exec` into a box as a value: the argument
  list, which names each variable it forwards as a value-less `-e NAME`, and
  the docker client's environment, which supplies those values, so no value
  appears on the host's command line. The two are one value because the flag
  names are derived from the environment's own keys: one producer,
  `ContainerExecLaunches`, builds every `DockerExecLaunch` from one composed
  map, and the launch also carries the declared credential names withheld from
  the client's inherited environment. Introduced by `fix-docker-exec-env-argv`;
  the principle is ADR 0017
  (`docs/adr/0017-secret-channels-to-child-processes.md`). *Not:* a transfer,
  which is a git fetch or clone.
- **Ownership asymmetry** — the repo may only tighten its sandbox; adapter
  bindings and any loosening are operator-only; reconciliation is fail-closed.

## Sandbox lifecycle

- **Sweep** — the periodic evaluation that decides, per Docker object, whether
  it is alive, kept, or orphaned, and acts accordingly (stop, dispose, or
  leave untouched). `run`/`take` run one sweep pass at startup; `serve` runs
  it on a recurring tick.
- **Sweep verdict** — the one classification a sweep emits per evaluated
  object: `checked-alive`, `kept-under-threshold`, `stopped-orphan`,
  `disposed-aged`, `disposed-reconstructible`, or `skipped-no-verdict`.
- **Skipped-verdict source** — where a `skipped-no-verdict` failed: `tracker`
  (the **ownership verdict** needed a tracker listing and got none, so
  ownership is unknown) or
  `runtime` (the container runtime refused the stop or dispose, or the object
  could not be inspected). The snapshot's sweep entry carries the last one of
  the last tick, and the dashboard's stall alarm names it.
- **Environment reaper** — the sweep's aged-disposal step: it disposes kept
  environments (stopped boxes, container-less remnants) past the configured
  reap age. *Not:* the **reaper** of Task coordination above, which reaps
  stale tracker claims, not Docker objects. The two govern disjoint
  populations and neither can act on the other's. Staleness has one judge,
  the claim reaper: the sweep's **ownership verdict** never ages a claim
  itself, so a dead owner's box is judged on the first pass after the reaper
  removed its claim.
- **Kept box (kept environment)** — a **round box** stopped and retained with
  its volume and network: by its owner when the task parks (escalation,
  pause, abort) or when the run ends before the verdict is read, by the sweep
  or the next owner when it was left running. It is kept for an operator to
  inspect and for the next resume to salvage, and is never started again.
  Reached only through its **box stamp**, as a value that can be stopped,
  salvaged through a **salvage helper**, read for its guard's denials and
  disposed — nothing else, no exec. Retention is
  `factory.sandbox.kept-reap-age`, measured from the stop; a kept box whose
  task awaits a human is not aged at all. Type: `KeptBox` (introduced by
  `harden-verification-integrity`, design D12, D13). *Not:* a running box
  (that is simply "alive"), and not a disposed one.
- **Salvage** — recovering an interrupted round's un-harvested work from a
  **kept box**'s volume at resume, rather than starting over from the
  branch's last commit. The salvage script commits the leftovers in a
  **salvage helper** over the volume, the commit is harvested into the
  factory clone, and the factory writes the salvage commit itself, by
  content: a three-way merge of the box's `HEAD` onto the branch tip, the tip
  its only parent, a trailer naming the box's `HEAD`, landed with the
  register in one ref transaction. What is owed is read from the box's `HEAD`
  against the branch, so a second salvage of the same box owes nothing. Owner
  of the landing: `SalvageImport` (introduced by
  `harden-verification-integrity`, design D20, D21). *Not:* a harvest
  admission — no commit object of the box enters the branch.
- **Superseded box** — a **kept box** whose changes the salvage could not
  join with the branch: the three-way merge reports a conflict, because the
  branch changed a path the box also changed, which only another box's round
  can have done. Nothing is admitted; one WARN (`SALVAGE_SUPERSEDED`, GF192)
  names the task, the box's `HEAD` and the paths; the resume continues from the
  branch; and the box stays kept as evidence until the retention age.
  Introduced by `harden-verification-integrity` (design D21; ADR 0021).
  *Not:* a box with nothing left to salvage, which owes nothing and is
  disposed.
- **Ownership mode** — the `tracked` (claimed through the tracker — `take`,
  `serve`) or `manual` (`gnomish run`, no tracker) label stamped on every
  object at creation, deciding whether the sweep judges it by claim liveness
  or by age alone. *Not:* **Ownership asymmetry** of Sandbox above, which is
  about who may bind or loosen a sandbox adapter, not about Docker object
  cleanup.
- **Container supports** — the installation's container-mode equipment (the
  check providers, the factory and sandbox settings, the **execution mode**
  selector, the process's claim-epoch book and the **time equipment**) and
  the constructions made from it: the container support for `gnomish run`,
  stamping `manual`, and for `take` / `serve`, stamping `tracked` — the same
  construction differing only in the **ownership mode** — plus a manual run's
  execution-mode plan, which it asks the selector for. The binding settings,
  the discovered adapter bindings and the container-runtime probe are the
  selector's inputs, not its own (`supervise-daemon-loops-and-embed-dashboard`,
  design D22). Type: `ContainerSupports`. *Not:* one run's container
  support (`ContainerRunSupport`), which it builds.
- **Execution mode** — whether a run's stages execute on the host or in a
  container (`host` | `container`): the fail-closed decision one selector makes
  over the operator's per-stage bindings, the sandbox settings, the
  classpath-discovered binding registry and the container-runtime probe. It
  refuses a mixed-binding pipeline and a container run without its
  prerequisites (the image and a reachable runtime) rather than fall back to
  the host. Built once by the composition root and asked by both manual runs
  and `take` / `serve`, so no caller supplies its own inputs. Introduced by
  `supervise-daemon-loops-and-embed-dashboard` (design D22). Type:
  `SandboxModeSelector`, its probe `ContainerRuntimeProbe`. *Not:* the
  `gnomish run --mode git|in-place` choice (the "run modes" of the manual-run
  capability), which decides whether a run uses a task branch, not where its
  stages execute. *Never:* sandbox flag.
- **Container environment factory** — the installation's **box equipment**, held
  once per **ownership mode**: the operator sandbox settings, the **box
  timing**, the guard config root and the ownership mode itself — what the
  installation decides about every box before any task exists. Its one method
  takes a task's inputs (the environment key, the **box git link**, the child
  environment allowlist, the **project identity** and the read of the **denial
  identities** the branch tip records) and builds that task's environment seam.
  Built by the **container supports**. Type: `ContainerEnvironmentFactory`
  (introduced by `make-checkpoint-gate-durable`, D12). *Not:* the per-task
  seam `ContainerEnvironments` it builds.
- **Live box** — the one materialized **box** of the round role, keyed by
  the **round token** of the round it serves, kept while its key is unchanged
  and rebuilt — the previous box disposed, a fresh one materialized — when the
  key changes. Concurrent requests for the key being built join that one build;
  a reader asking for the current box sees the last recorded one and never
  waits on a build in flight. No blocking work runs under its lock
  (`.claude/rules/lock-scope.md`). Type: `LiveBox` (introduced by
  `make-checkpoint-gate-durable`, D13; one role, keyed by the round, since
  `harden-verification-integrity`, D11). *Never:* "lease" for it — **lease**
  is the claim's liveness contract.
- **Round box** — the **box** one round runs in: the round role's **live
  box**, keyed by the round's **round token**. A round that opens gets a box
  created at the commit its token names (the branch tip it opens on); a round
  restored from its pending record keeps its token and gets a box created at
  the round's last registered commit. The **law directory** is sealed into it
  right after it is created. After the round's closing harvest its owner stops
  it and nothing is written into it again — the round's record is built in the
  factory clone; when the verdict is read the box is disposed (a pass, or a
  further attempt) or kept (a park, or a run that ends before the verdict).
  Docker role label `main`. Type: `RoundBox`, over `LiveBox` (introduced by
  `harden-verification-integrity`, design D11, D13, D19; ADR 0021). *Not:* a
  box per stage — no box outlives its round.
- **Verification box** — the one box the `shell` and `command` checks of an
  attempt run in, in declaration order, created at the attempt commit — what a
  human will merge — so a later check sees what an earlier one installed and
  nothing the round left behind. The check environment source holds it across
  the chain and disposes it when the engine reports that the attempt's chain
  ended, whatever the outcome; a chain run again (a resumed verification) gets
  a new one. A `judge` or `program` request gets a box created for that request
  alone and disposed at its close; each of these boxes carries the Docker role
  label `verification`. Held by `SandboxCheckEnvironmentSource`, released
  through `VerifyChainEnd.chainEnded` (introduced by
  `harden-verification-integrity`, design D11; ADR 0021). *Not:* the **round
  box** — a check never runs in the box the gnome worked in.
- **Task container settings** — the operator configuration one task container
  is created with: the image, the runtime, the resource bounds and the
  disk-quota opt-in, read off the sandbox settings once and carried whole
  into the environment and the materializer. The image requirement lives in
  its constructor, so a blank image cannot become a settings value. Type:
  `TaskContainerSettings`. *Not:* the sandbox settings as a whole, of which
  these are the per-container slice.
- **Box git link** — the git link between the factory and one **box**: the
  factory's local clone the box's working copy is seeded from, and the fetch
  that brings the box's commits back into that clone — into the task's
  **harvest quarantine**, never onto the task branch. One value because
  neither names a thing without the other — a seed source with no way back is
  a leak, a harvest into nothing has no destination. Type: `BoxGitLink`; the
  environment harvests through it rather than reading the fetch back out.
- **Box timing** — the timing equipment every box operation runs on: the **time
  equipment**, whose clock stamps exec starts and whose sleeper the self-check's
  pause waits on, and the deadline every `docker` management command is bounded
  by. All of it is
  about time; a host directory such as the guard config root is deliberately
  not in it. Type: `BoxTiming`.
- **Box equipment** — the installation's half of every **box**, as one value:
  the `docker` command seam, the operator sandbox settings, the **box
  timing**, the guard config root and the **ownership mode**. The **container
  environment factory** builds it once; every constructor down the
  round-environment chain takes it whole beside a task's own inputs (the
  environment key, the **box git link**, the child environment allowlist, the
  **project identity**), never its members as loose parameters next to them.
  It owns the projections every box shares: the **task container settings**,
  a role's guard config directory, and a task's ownership (its mode beside the
  task's project identity). Type: `BoxEquipment` (introduced by
  `tighten-spec-contract`, D12). *Not:* a task's inputs, which vary per task
  and never ride in it.
- **Project identity** — the label scoping a sweep to its own project: a
  stable digest of the clone's **normalized** `origin` remote URL, or an
  explicit operator override. Normalization removes the URL's userinfo,
  lower-cases scheme and host, drops the scheme's own default port, a trailing
  `/` and a trailing `.git`, and renders the scp-style `[user@]host:path` form
  as its `ssh://host/path` equivalent — so a credential rotation or a cosmetic
  respelling of one remote does not re-partition the project. Objects labelled
  with a different project identity are invisible to listing and never touched.
- **Legacy identity** — the digest of the *raw*, un-normalized `origin` URL,
  which objects created before normalization still carry. A sweep whose
  identity derives from `origin` lists the legacy identity alongside its own
  for as long as the two differ, so those objects stay in scope instead of
  being orphaned; new objects are stamped with the project identity only, and
  no object is ever relabelled. Absent when an override is set, when there is
  no `origin`, and once the two digests agree.
- **Remnant** — the objects of a **box** that are left when some are gone: after
  a kill inside a creation or a disposal, after a removal the runtime refused,
  or after a removal by hand. Governed by the same aged-reap policy as a kept
  environment, never disposed on sight. *Not:* a **kept box**, which still has
  its container.
- **Box inventory** — every Docker object on a host that carries the factory's
  ownership label, of every project, grouped into **boxes** by their **box
  stamp**. Printed by `gnomish boxes`, which needs no project directory.
  Introduced by `model-task-run-aggregate` (design D21). *Not:* the kept
  inventory of the `serve` snapshot, which lists one project's kept
  environments.
- **Box removal** — the operator's removal of whole **boxes** through
  `gnomish boxes rm`, by a scope of one task, one project or the whole host.
  Introduced by `model-task-run-aggregate` (design D21). *Not:* a disposal,
  which a factory process decides; *not:* `--discard-work`, which drops the
  leftovers of an interrupted round at a resume. *Never:* prune, purge,
  discard.
- **Minimum age** — the grace period after creation during which an object is
  never touched by a sweep regardless of verdict, protecting a still-launching
  slot from a concurrent tick.
- **Box stamp** — the labels every factory Docker object carries from its
  creation, fixed for its lifetime: beside the factory, the **ownership
  mode**, the **project identity** and the environment key of the box it
  belongs to, three *decision fields* — the object's Docker role (`main`,
  `verification`, `judge`, `guard`, `seed-helper`, `salvage-helper`,
  `probe`), the creating
  process's **instance id**, and the **claim epoch** of the tenure that
  created it — and one *descriptive* field, the served value: the round token
  a round box was created for (on the box, its guard, its seed helper and a
  probe asked for it), or the attempt commit a verification box or a request's
  box was created for. Every ownership decision reads the decision fields only;
  the served value saves an operator the lookup of a kept box's round. Three
  forms and no other: `tracked` (cannot be built without an epoch), `manual`
  (no epoch by its mode), and a probe asked for no task (role and instance
  only). Labels hold identifiers only, never a path, a host name or a
  credential. Type: `BoxStamp`, built by **run ownership** or
  `BoxStamp.readinessProbe`; its role is `ObjectRole`, read back from the
  label alone (introduced by `harden-verification-integrity`, design D14).
- **Run ownership** — whose one run's Docker objects are: the ownership mode,
  the project identity, the process's instance id, the task, and the
  **tenure book**. Built once per run where the run's container support is
  built; every creation of the run takes its **box stamp** from it at the
  moment it creates, reading the tenure book each time, so a box created
  after a re-claim carries the new tenure's epoch. A `tracked` creation for a
  task whose book holds no epoch is refused before any object exists. Type:
  `RunOwnership`, its one method for stamps `stampFor` (introduced by
  `harden-verification-integrity`, design D14).
- **Tenure book** — the instance's live tenures: for each task this instance
  holds, the **claim epoch** the tracker issued at the claim. Written at the
  claim and at the tenure's end (the `finally` every claim-holding run passes
  through, or a release or a lost claim), read by every writer that stamps a
  commit or a tracker write with its tenure. It is also the owner's lease on
  its Docker objects: every object of a tracked run is stamped with the epoch
  read here at its creation, and is this instance's own for exactly as long as
  that tenure is live. A run that ends with no keep and no dispose leaves what
  a killed process leaves, and the sweep converges it. One per process,
  shared by every slot and the sweep thread. Type: `ClaimEpochBook`, its read
  side for the sweep `LiveTenures` (the owner's lease since
  `harden-verification-integrity`, design D15). *Not:* a list of box names —
  ownership is judged by stamp, never by name.
- **Ownership verdict** — the sweep's answer, per listed `tracked` object, to
  "whose is this?", derived on every pass from three sources read in order:
  this instance's live tenures from its **tenure book**, the object's **box
  stamp**, and one tracker listing made by the pass itself only when an object
  that is no probe carries no epoch of a live tenure of this instance. The
  rows of [ADR 0021](adr/0021-one-box-per-attempt.md#what-the-sweep-may-judge)'s
  table ("What the sweep may judge") are read top down and
  the first match decides: too young, owned by a live tenure, unstamped, a
  probe, no listing, task awaiting a human, task under claim repair, a
  leftover of this instance, owned by another instance's listed claim, or
  unowned. An unowned object then follows the sweep's decision matrix. Type:
  `OwnershipVerdict`, computed by `BoxOwnership` (introduced by
  `harden-verification-integrity`, design D15; it replaced the liveness
  oracle, which read the claim reaper's listing). *Not:* a judgement of
  staleness — that is the claim reaper's alone.
- **Salvage helper** — a container created over a **kept box**'s volume, in
  which that box's **salvage** runs: the sandbox image's clean layer, no
  network, the task user, the old box's working copy at the same path, and
  `--rm`. It can run the salvage script and serve the harvest's fetch, and
  nothing else; it holds no process of the old box, which stays stopped. It
  is stamped with the role `salvage-helper` under the present tenure, created
  by `SalvageHelpers.over` and disposed by its creator once the salvage
  returns or throws; the sweep disposes an unowned one on sight. Type:
  `SalvageHelper` (introduced by `harden-verification-integrity`, design
  D20). *Not:* the kept box itself, which is never started again.
- **Probe** (sandbox lifecycle) — a one-shot container (`docker run --rm`)
  that reads one fact about the container runtime and exits: the git version
  probe of a box image (`BoxGitFloor.versionProbe`) and the free-space probe
  (`RuntimeDiskProbe`, run by `DockerRuntimeDiskProbe`), which reports the
  free bytes and inodes of an anonymous volume mounted and labelled for it.
  Role label `probe`. A probe asked for a box carries that box's stamp; one
  asked for no task carries role and instance only. The sweep judges a probe
  by its role, not its epoch: past the **minimum age** it is a leftover and is
  disposed. Introduced as a role by `harden-verification-integrity` (design
  D14, D17). *Not:* the receipt probe of Crash consistency, which reads a
  medium; *Not:* the container-runtime probe of **execution mode**
  (`ContainerRuntimeProbe`), which asks whether the runtime answers.

## Subprocess supervision

- **Subprocess supervisor** — the factory's one wait/kill/drain discipline for
  the OS processes it launches (git, docker, agent CLIs, verify commands):
  output drained concurrently with the running process, an optional hard
  deadline on the wait, and on expiry or interruption a two-phase kill of the
  whole process tree followed by a reap. It owns mechanics only — logging,
  output caps, the bytes given to a child as input, credential scrubbing and
  what an exit code means stay with the caller; how that input reaches the
  child is the **launch owner**'s. *Not:* a supervisor in the process-manager sense — it
  never restarts anything.
- **Termination** — how a supervised invocation ended, named separately from
  the exit code: `EXITED` (the process chose its own code), `TIMED_OUT` (the
  deadline expired and the tree was killed), `INTERRUPTED` (the waiting thread
  was interrupted and the tree was killed). *Never:* a sentinel exit code such
  as `-1` for interruption — collapsing the three into one number is the defect
  the term exists to remove.
- **Child output** — the readable side of one of a child's pipes, stdout or
  stderr, as a typed value (`ChildOutput` in `:subprocess`): minted only from a
  started `Process` (`ChildOutput.stdout(process)`, `ChildOutput.stderr(process)`),
  so it carries the process beside its stream and the exit signal is wired by
  construction. It is the only thing a drain can start from, and the
  environment port hands it across as `ExecHandle.output()`. It reads without
  parking — only the bytes the pipe reports available, otherwise one tick of
  waiting — and closes nothing: the pipe is the JDK's to close at the exit. Its
  pull view (`ChildOutput.stream()`) runs the same steps on the caller's thread,
  and its `close()` is a stop. The rule and its measurement are ADR 0018.
  *Not:* the bare `InputStream` of a `Process`, which no reader outside the owner
  obtains.
- **Drain** — one child output read concurrently with the running process, so
  neither a full OS pipe buffer nor a descendant that keeps the pipe open can
  block the wait. It reads what is available and never parks in a blocking
  read; it ends on its own at the first query after the child's exit that
  finds nothing available, or early when it is stopped. Two forms of one owner:
  the push form (`Drain`, chunks handed to a sink on the drain's own thread)
  and the pull view (`ChildOutput.stream()`). The reasoning is ADR 0018.
  *Not:* a thread parked in `read()` until end-of-file — no factory thread
  waits that way on any OS.
- **Kill grace** — the bounded wait between the cooperative terminate and the
  forced kill, so git and docker can remove their lock and temporary files on a
  catchable signal. A bound on waiting, not a sleep: a tree that stops early
  returns early.
- **Round scratch directory** — the one host directory an agent round writes
  outside the task branch, on the host as for a box round: a fresh temp
  directory per round that takes the CLI's stderr as a file
  (`StderrPolicy.ToFile`; in a box, through the host-side `docker exec`
  client's stderr), whose tail the round reads into its diagnostics after the
  exit — the failure's detail on a round that did not succeed, one DEBUG line
  on one that did — and which the round removes however it ended. Owned by
  `RoundScratchDirectory` in `adapters/agent` on both media. *Not:* the
  scratch area of an execution environment (`/gnomish/scratch` in a box), nor
  the **answer file**'s place — in a branch mode that file lives in the task
  branch's envelope.
- **Post-exit bound** — the one wait every reader of a child's output allows
  after the child's exit for its drains to end: the kill grace
  plus a fixed margin (`ProcessSupervisor.postExitBound()`, 7 s by default),
  carried across the environment port as `ExecHandle.postExitBound()`. The
  reader waits at most the bound for its drain to end, then stops the drain and
  flags the capture as cut; nothing is closed and no read is interrupted. On a
  real process the JDK's reaper closes the pipe at the exit, so a drain ends
  within ticks of it even while a descendant holds the pipe, and the bound is a
  safety net (ADR 0018). A bound on a wait measured from the exit, never
  from the start, and never a reader's own constant. *Not:* a deadline on the
  command — a long command is not cut short by it.
- **Cut capture** — a capture whose drain the post-exit bound cut: the drain
  had not ended when the bound expired, so the stdout held may be a prefix.
  On a clean exit (exit code 0, `EXITED`) it is refused as a value —
  `CaptureRunner.await` throws `CutCaptureException`, carrying the partial
  capture — so no parser reads a prefix as a whole answer; a failed, timed-out
  or interrupted invocation keeps its partial output readable, the cut named
  in its detail. The flag means "the drain had not ended", not "bytes lost".
  On a real process it is reached only on the safety net — a descendant that
  outwrites the reaper's own drain at the exit — since the reaper closes the
  pipe at the exit (ADR 0018). *Not:* the output cap a reader applies itself (`GitExec`'s stdout cap) — a
  limit the caller chose, not a pipe left open.
- **Launch owner** — the one component that starts a supervised OS process:
  the role `ProcessLaunch` in `:subprocess`, whose only production form is
  `ProcessLaunch.grouped()` (`GroupedLaunch`). It resolves the executable and
  its `#!` interpreter chain before the launcher (`ExecutableLookup`),
  prefixes the platform's launcher (`HostLauncher`: `setsid` on Linux, a perl
  one-liner on macOS) so the child leads a new process group, sets the child's
  stdin from its **stdin source**, and registers the group in the **live group
  registry**. Specs hand a `FakeProcess` in through the same role. *Not:* a
  plain, ungrouped launch — none exists in production; the `docker` client of
  a box command is a host process launched the same way.
- **Stdin source** — what a launched child reads as its standard input,
  handed to the launch owner with every launch (`StdinSource` in
  `:subprocess`): `StdinSource.NONE` is `/dev/null`, so the child reads
  end-of-file at once and no pipe exists for a descendant to hold;
  `StdinSource.of(bytes)` is an owner-only file in the launch owner's input
  directory, written in full before the start and deleted right after it, read
  by the child through the descriptor it inherited. The factory never writes
  into a child's stdin pipe.
- **Process group sweep** — the one post-exit kill of a launched child's
  process group (`ProcessGroupSweep` in `:subprocess`), run by every waiter
  after the wait resolves, however it resolved: `kill -KILL -- -<pid>` repeated
  while the zero-signal probe `kill -0 -- -<pid>` is answered, at most five
  rounds, ending when the probe is refused — never judged by the text of
  `kill`'s error. It ends the descendants the child lost to reparenting, which
  no snapshot of the process tree lists. Best-effort hygiene, not a fence: a
  member that changed its uid or called `setsid` itself is beyond it. *Not:*
  the cooperative tree kill of the kill grace, which it follows.
- **Live group registry** — the process-wide set of launched groups no
  process group sweep has yet found empty (`LiveGroups` in `:subprocess`): the
  launch owner registers the child's pid once the start returns, the sweep
  deregisters it on a refused probe, and only the **shutdown step** sweeps it
  whole. A launch that threw registers nothing.
- **Shutdown step** — what the factory does to its children when it is told
  to stop, for every command (`RealProcessTreeKiller.killDescendants`): the
  cooperative kill of the JVM's descendants, then a process group sweep of
  every group in the live group registry. Run by `serve`'s shutdown and, for a
  command with no hook of its own (`run`, `take`), by the generic signal hook
  before the context closes — the only way an operator's Ctrl-C reaches a child
  that, in its own session, has no controlling terminal. *Not:* a guarantee
  under `SIGKILL`, which runs no hook.

## Test stand-ins

- **Stand-in** — a committed binary under `test-fixtures/src/main/resources/stand-in/`
  that a spec hands production in place of a real one (`git`, `docker`, the
  agent CLI, a hook, a supervised process): either a preset run by the one
  table interpreter `stand-in.sh` — or one of the process-shaped scripts under
  `process/` whose signal and fork behaviour is the subject itself. Written
  once, spec'd once; a spec never writes one, and `StandIn` in `:test-fixtures`
  is the one owner that hands them out (ADR 0015). *Never:* "fake git" written
  inline in a spec, "stub script" — both name the generated-per-test shape the
  term replaces.
- **Preset** — one committed stand-in behaviour: the section `[<preset>]` of a
  table under `tables/`, several presets to a table, and nothing else — the link
  named after it that carries the name to `stand-in.sh` is made by `StandIn` once
  per JVM, never committed. The answers its rows print are sections of the files
  under `data/` (`data/stderr#unable-to-access`). It holds no
  absolute path and writes only beside a per-run link — its `$0.log`, or a
  `$0.<name>` a `write` row names — never into the library. A preset that would
  differ from another in one word takes that word from its per-run link's name
  instead (`@name`, `export-name`, `data/stderr-fetch#@name`). *Not:* a template a test fills in — a preset
  is complete as committed; not the fake agent's *scenario*, which a preset may
  play.

## Daemon loops

Introduced by `supervise-daemon-loops-and-embed-dashboard`; the reasoning is
ADR 0013.

- **Supervised daemon loop** — the factory's one shape for a long-lived thread
  that repeats work for the life of the process: a tick run on a fixed interval
  or on an interval cut short by a signal, guarded so an `Exception` from the
  tick or from the wait never ends the loop, and stoppable without racing a
  respawn — a stop ends the wait in progress, never the tick. An `Error` ends
  the worker, and the loop's **restart policy** decides: *Unbounded* respawns
  forever after a doubling backoff (the reaper, the worktree janitor, the
  sandbox sweep, the snapshot writer — loops the factory's correctness or the
  operator's view depends on); *Bounded* gives up, with one ERROR line, after
  more than N restarts within a window (an optional loop such as the
  dashboard, whose repeated death means a bug). Owned by
  `app.daemon.SupervisedLoop`, built from a `LoopShape`. *Not:* a finite thread
  (one per claim, a batch, a stream drain), nor the claim heartbeat, whose
  death is the designed degradation and is never restarted. *Never:*
  background worker, scheduler thread.

## Observability

- **Anchor line** — an INFO log line marking a lifecycle transition the
  operator plane must be able to find later: claim acquired, serve
  started/stopping, container environment created/reattached/disposed, task
  lifecycle commit, and the canonical task summary. Anchors are what make a
  `grep taskId=<id>` reconstruct a timeline rather than a pile of details. The
  application-plane vocabulary has one owner, `AnchorLog`; remote modules emit
  their own anchors at their own choke points under the same policy
  (`docs/adr/0004-logging-policy.md`). *Not:* an event — the ledgers and
  snapshots are the machine plane; an anchor is a text line for a human.
- **Comment budget** — the most characters the factory publishes in one
  tracker text: `TrackerCommentLimit.BUDGET_CHARS`, the tightest supported
  tracker's comment limit less headroom for an adapter's framing. A tracker
  refuses an over-limit comment on every retry, so no publication exceeds the
  budget. Two owners keep it: the *fit* (`TrackerCommentFit`) composes a
  growing publication — the finish and checkpoint report, the escalation park —
  from named parts and shortens them by one drop order (rounds collapse first,
  then the decision list keeps its newest records under a line naming how many
  are not listed and `gnomish status`, then a long decision text is cut; the
  question and its options are never shortened there), and the *backstop*
  (`CommentBudgetTracker`, wrapped around every claiming command's tracker
  adapter) cuts any text still over it head and tail around a line naming the
  removed length, with one `[GF204]` warning. The abort cause keeps its own fit
  (`AbortCauseBudget`). *Not:* the tracker's limit itself, which the budget sits
  under. *Never:* comment cap, size limit.
- **Canonical task summary** — the one log line a task produces when it
  leaves the factory, at the end of every **pickup**, carrying the outcome, the
  stage and its stage attempts (the **attempt** counter of the current visit
  of that stage), the pickup's rounds, wall time and tokens by model, and the
  task's rounds and tokens by model — each number under a name that states its
  scope. One renderer serves all modes, and one construction of the facts
  serves every assembler; `serve`, `take` and `run` each supply their pickup's
  outcome and final state (restated by `fix-untruthful-operator-reports`,
  design D1, D4). *Not:* the ledger's `runSummary` line, which records a
  whole drain run in the machine plane — the canonical task summary is one
  task, in the log plane. *Never:* run summary (that name is taken).
- **Operator event** — one production WARN or ERROR call site, named by a
  stable `[GFnnn]` code that the site renders as its message head. One code is
  one call site: two emitters of the same fault are two events, because the
  code names *where* the factory degraded. Codes are never reused and the
  catalog only grows; INFO and DEBUG lines have no codes, since the catalog's
  scope is the operator plane. Owned by `OperatorEvent` in `:operatorevent`, a
  JDK-only leaf every emitter reaches — `:domain` included. *Not:* an anchor
  line, which is an INFO timeline marker and carries no code. *Never:* error
  code, message ID.
- **Log contract** — the promise the factory makes about its operator plane:
  the *code* identifies the event, the prose does not. An alert, a grep or a
  spec keyed on `[GF042]` keeps matching however the sentence is rewritten, and
  every operator line is asserted by at least one spec — level and attribution
  key included. Two gates hold it up: a static one failing an uncoded site, a
  duplicated code or a code no test source names, and a runtime one failing any
  spec that provokes a WARN/ERROR no capture observed. *Not:* the log format,
  which is the encoder pattern in `logback.xml` and carries no promise at all.
- **Operator console** — the factory's terminal output that does not go through
  the logger: command reports, the takeover confirmation, and `--json` renderings. It has one
  owner, `ConsoleIO` (implemented by `SystemConsoleIO`), with two paths chosen
  by the reader: the *human path* renders untrusted characters **visibly**
  (`^[`, `^X`, `^?`, `\uXXXX`) while preserving line structure and length, so an
  operator sees that a hostile source tried; the *machine path* writes verbatim,
  because its reader is a parser. No other production class writes to
  `System.out`/`System.err`, and a build gate holds that. *Not:* the operator
  plane, which is the WARN+ log lines that reach the console through the logger.
  *Never:* stdout writer, printer.
- **Repeat suppression** — the edge-logging discipline for a loop that can
  fail on every tick: the first occurrence (or a changed reason) logs at the
  site's level, repeats drop to DEBUG, a periodic roll-up names the count, and
  a recovery line reports the outage. Owned by `RepeatSuppressor` in
  `:logtext`; state is in-memory per process, so a restart may repeat the
  first-occurrence line. *Not:* a local aggregate counter, which collapses a
  flood *within one operation* into one summary line — a different invariant,
  deliberately not the same mechanism. *Never:* deduplication, throttling.
- **Untrusted text** — text the factory captured from outside its own trust
  boundary and must treat as attacker-influenced. It is a *type*, not a
  convention: `UntrustedText` in the `:untrustedtext` leaf holds the bytes as
  captured together with their provenance, and a capture accessor returns the
  carrier rather than a string. It has four ways out, each with its own
  allowlist: queries that yield a boolean or an int (open to all); the exits
  `forLog()`, `forConsole()`, `forComment()` and `forCommentInline()`, each
  applying its plane's
  notation; `forParsing()`, for the `@UntrustedParser` classes that turn the text
  into a value that is no longer untrusted text; and `raw()`, for the
  `@UntrustedExit` classes that write the bytes to a machine medium. A build gate
  holds all four. *Not:* a secret value, which is never written anywhere at all.
  *Never:* raw string, tainted string.
- **Provenance** — where a piece of text in a carrier came from, fixed at the
  mint: one of *subprocess output*, *in-container command output*, *agent
  output*, *tracker text*, *target-repository manifest*, *task-branch document*,
  *operator-supplied argument*, *factory-composed text*. The last two are inside
  the trust boundary and are families all the same, because the field they land
  in is a carrier on every other code path. Provenance is evidence a report may
  name, never a policy input, and it is deliberately **outside** the carrier's
  identity: two carriers are equal when their text is equal, so a value minted at
  a subprocess, written to a task-branch document and read back as a
  branch-document carrier is still the value that was written. It names the
  source family, not the call site, and it is re-stated rather than inherited when
  a value is lifted out of a document another instance wrote. *Not:* the exit,
  which is chosen by the plane the text is leaving for, not by where it came from.
  *Never:* taint tag, text kind.
- **Log text sanitization** — the rendering untrusted text receives on its way
  into a log line: control/ANSI stripping, newline flattening so one event stays
  one line, and a length cap. The choke point is the carrier's own log exit,
  `UntrustedText.forLog()`; `LogText` in `:logtext` is the `String` facade over
  the same rendering for callers that do not hold a carrier. Both delegate to the
  `:untrustedtext` leaf, which owns the character table and the primitives.
  Behind them stands the **sink layer**: the Logback encoder neutralizes the
  rendered message, the rendered throwable and every MDC value through its own
  converters, so a hostile byte that reached a record without passing the exit
  still cannot forge a line — defense in depth, not a license to skip the exit
  (the three layers are stated in `docs/adr/0004-logging-policy.md`). *Not:*
  findings sanitization — `FindingsSanitizer` guards the plugin-findings boundary
  and deliberately *preserves* line structure; the two are distinct controls at
  distinct trust boundaries, both facades over the same `:untrustedtext` owner.
- **Shutdown phase** — the window between the moment a stop takes ownership of
  the process and the moment it exits. Marked once, first thing in the shutdown
  hook, and read by the sites that would otherwise report the stop's own
  casualties as faults: a slot dying mid-round, a heartbeat worker interrupted,
  a git or docker command whose process tree the stop killed. During the phase
  those are logged once, at WARN, without a stack; outside it nothing changes.
  Owned by `ShutdownPhase` in `:logtext`. *Not:* the drain — draining is the
  work the stop does, the phase is the fact that it is happening. *Never:*
  shutting-down flag.
- **JSON contract** — a JSON document the factory writes for a reader outside
  the writing code, carrying an integer `version` and pinned byte-exactly by a
  committed reference file: the status report, the board, the serve snapshot
  and the ledger. A version is **released** once a tagged release has shipped a
  build that writes it; a breaking change (a field renamed, removed or retyped,
  a token's meaning changed) to a released version bumps `version` and adds a
  new reference file, an additive change keeps the version and regenerates the
  reference (`docs/adr/0016-json-contract-versioning.md`). *Not:* the product
  version, which names the factory build, nor the plugin-contract version.
  *Never:* schema version, API version.

## Plugin contract

- **Community plugin registry** — `docs/community-plugins.md`: the list of
  third-party plugins built against `gnomish-plugin-api`, one row per plugin
  (name, link, what it adapts, maintainer, license). Plugins are listed as-is:
  the project neither vets nor endorses them, and each is distributed under its
  own license, not the factory's. The maintainer adds a row from a plugin
  announcement. *Not:* a marketplace or a dependency source — the factory never
  fetches anything from it.
- **Plugin announcement** — an issue opened from the plugin-announcement form
  (`.github/ISSUE_TEMPLATE/plugin-announcement.yml`) asking for a row in the
  community plugin registry; its five fields are the registry's columns. It
  needs no pull request from the plugin author.
- **SPI context** — the one value a plugin factory's single `create` receives,
  carrying every collaborator the host hands it: `TrackerAdapterContext`
  (secrets, configuration, instance id, claim epochs, time equipment), an
  interface in `gnomish-plugin-api` that the host implements. A collaborator
  the host adds later is a new accessor on the context, never a second
  `create`. Introduced by `supervise-daemon-loops-and-embed-dashboard`
  (design D21); the check SPI's context left the api with
  `migrate-verify-to-executor-contract` (design D4).
- **Vendor bundle** — the first-party plugin jar of one vendor, packaged and
  discovered exactly as a third-party plugin is (`META-INF/services`, no
  built-in shortcut). Today one exists, the github bundle (`adapters/github`),
  and it carries the GitHub tracker provider only: the tracker is the
  pluginizable port. Removing the jar disables the github tracker and nothing
  else. *Not:* the home of the `github-actions` or `scm-status` **built-in
  executors**, which are core's own, nor of the **GitHub API library**.
  Introduced by `add-plugin-architecture`; narrowed to the tracker by
  `migrate-verify-to-executor-contract` (design D4).
- **GitHub API library** — `:githubapi`, the one first-party module holding the
  GitHub HTTP core: the client (`GithubHttpClient`), the credential header, the
  conditional-request cache, the rate-limit judgement and the retry. The
  **vendor bundle**'s tracker and core's `github-actions` and `scm-status`
  built-ins all call GitHub through it, and no second GitHub HTTP client
  exists. It sends only to an admitted endpoint, through the **HTTP egress
  leaf**. *Not:* part of `gnomish-plugin-api`, and not private to the bundle.
  Introduced by `migrate-verify-to-executor-contract` (design D15).
- **Tracker read verdict** — `TrackerReadVerdict`, the answer of
  `TrackerAdapterFactory.probeRead`: the adapter's own read-only probe of the
  configured tracker binding, which is the first request its startup makes,
  classified by the code startup refuses with. One of four: not applicable (no
  remote binding — the in-memory reference adapter, the SPI default), read confirmed
  (with the names startup will create), refused (status, cause, and the
  permissions the tracker reports it would accept), or malformed. Reading is all
  it confirms — write access is not verified. A failure to obtain an answer is
  not a verdict: the probe throws. *Not:* a health check or a whoami probe.
  Introduced by `add-doctor-command` (design D7).

## Operator configuration

Introduced by `add-project-registry`; the levels and the check are ADR 0011.

- **Factory home** — the one folder holding all operator state of an
  installation: the directory named by `GNOMISH_HOME`, default `~/.gnomish`.
  It holds the host file, the host secrets, the project-less log and one folder
  per registered project (`projects/<name>/`: project file, secrets, logs,
  serve state, worktrees). Only `FactoryHome` and `ProjectLayout` know its
  folder names. *Not:* the target repository's `.gnomish/` folder, which is the
  pipeline's law. *Never:* gnomish dir, data dir.
- **Host file** — `GNOMISH_HOME/factory.yaml`: the installation's own
  `factory.*` configuration, shared by every project.
- **Project file** — `GNOMISH_HOME/projects/<name>/project.yaml`: a registered
  project's clones (`clones:`) and its `factory.*` configuration (`factory:`).
  The only source of sandbox-boundary keys.
- **Registered project** — a project the operator declared with `gnomish
  project add`: a name matching `[a-z0-9][a-z0-9._-]*`, a project file and one
  or more registered clones. The name keys the project's configuration,
  secrets, logs, serve state and worktrees.
- **Registered clone** — one clone directory listed in a project file, found by
  exact path from `--dir` once per process; the value every project-scoped
  component takes (`RegisteredClone`). *Not:* the clone directory's folder name,
  which is only the default clone name.
- **Clone name** — the name of a registered clone within its project, by
  default the last segment of its path, unique within the project; it keys the
  clone's own worktree folder `worktrees/<clone>/`, so two clones of one project
  never share a worktree.
- **Configuration level** — where a `factory.*` key may be set: `host` (host
  file or command line), `project` (project file or command line), `any`, or
  `sandbox-boundary` (project file only). Declared once per key by
  `@ConfigLevel` on its definition; a key set where its level forbids stops
  startup.
- **Sandbox-boundary key** — a `factory.*` key that selects or widens the
  sandbox a gnome runs in: `factory.bindings.*`, `factory.sandbox.image`,
  `factory.egress.sandbox`, `factory.sandbox.env-passthrough`. Read
  from the resolved project's own project file and nowhere else, the command
  line included.
- **Operator medium** — where the operator writes: the `factory.*` files of
  the factory home (the host file, a project file), and the command line. A
  host it names — a `factory.check.<name>` subsection, a
  `factory.connections.<name>` profile, the operator egress block — is
  *granted*. *Not:* the target repository's `.gnomish/` tree, the law medium,
  whichever person committed it. Introduced by
  `migrate-verify-to-executor-contract` (design D16).
- **Law medium** — the target repository's `.gnomish/` tree at the law
  commit: the stage manifests and `config.yaml`, written by whoever commits to
  the repository. A host it names for an in-process call (a manifest's http
  target, an inline tracker `api-url`) is a *request*, admitted only when the
  operator medium grants it; a law's `executors.<name>.egress` is the law's
  grant to a `program` executor's own box. *Not:* the operator medium, even
  when the operator also commits to the repository. Introduced by
  `migrate-verify-to-executor-contract` (design D16).
- **Egress medium** — the medium a URL the factory calls was written in,
  operator or law, carried with the URL as a value from where the
  configuration is read (`ConnectionProfiles.endpoint`) to the admission
  that judges it (`EgressAdmission`): the operator medium's host is granted,
  the law medium's is a request. An endpoint after admission — its URL, the
  configuration key a refusal names, and its admitted set — is an *admitted
  endpoint*, the only form the GitHub HTTP core accepts. *Not:* who wrote the
  URL as a person. Introduced by `migrate-verify-to-executor-contract`
  (design D16).
- **Egress entry** — one entry of an egress list, in the one grammar
  `EgressEntries` owns: an exact host; a wildcard `*.suffix`, matching every
  subdomain at any depth and never the apex; an IP literal; a CIDR block; or an
  address-class word, `loopback` or `private` (RFC 1918 and IPv6 unique-local),
  granting a host whose every address lies in that class. Never a port, a
  scheme or a URL. Every egress list is read by it: the operator egress block's
  `factory.egress.sandbox` and `factory.egress.in-process`, a law's
  `executors.<name>.egress`, a describe's `egress`. The `sandbox` subset —
  exact host, IP literal, wildcard — is what a box guard can apply, since it
  matches names and resolves nothing; the `sandbox` scope and a law's executor
  egress take only that subset. *Not:* a redirect host — a redirect target is
  judged like any other egress target. Introduced by
  `migrate-verify-to-executor-contract` (design D16).
- **HTTP egress leaf** — `:httpegress`, the module that owns every in-process
  HTTP call's egress: the one place a JDK `HttpClient` is constructed, the
  guarded exchange that sends only to an admitted endpoint, the admission
  (`EgressAdmission`) that judges an **egress medium**, and the **egress
  entry** grammar (`EgressEntries`). Every built-in's HTTP — the **GitHub API
  library**'s and the `http` check's — passes it. *Not:* the box's guard,
  which applies the `sandbox` subset of the same grammar inside the sandbox.
  Introduced by `migrate-verify-to-executor-contract` (design D16).
- **Doctor** — the `gnomish doctor [--dir=<clone>] [--online] [--json]`
  command: every readiness check of the machine and a registered clone in one
  run, each verdict taken from the component the startup path asks for the same
  decision, reported one line per check (or as one JSON document) with a
  summary line. Each result is `ok`, `warn` (worth a look, never fails the
  run), `fail` (startup would refuse; the line names the fix) or `skipped` (the
  check does not apply here, with the reason); the exit code is 1 when any
  check failed, 0 otherwise. It changes nothing — no claim, branch, worktree,
  box, image pull or file write beyond its log — and opens no network
  connection unless `--online` adds the tracker read verdict. Operator guide:
  *Checking a setup*. *Not:* a repair tool — it names fixes and applies none.
  Introduced by `add-doctor-command`.

## Build verification

The gates `./gradlew check` runs over the project's own sources and specs; how to
run and answer them is the developer guide's *Per-module verification* section.

- **Spec contract** — the project's own rules for its specs, on top of what
  OpenSpec checks: every requirement carries exactly one `**Implements**:` line
  naming the requirement ids it traces to, its `**Notes**:` lines only explain
  and never say `SHALL` or `MUST`, and every scenario of a main spec is linked to
  the test that exercises it by a `// Scenario: <spec-id> / <title>` marker, or
  is listed as an exemption naming what verifies it instead. The rules live in
  `traceability.md`, `delta-specs.md` and `testing.md`; the one gate that checks
  them is the Gradle task `checkSpecContract`, run by `check`, by
  `scripts/check-spec-contract.sh` and by the fix-artifacts and archive stages.
  Introduced by `tighten-spec-contract`. *Not:* OpenSpec's own validation
  (`openspec validate`), which checks a spec's structure and knows nothing of
  traceability or tests.
- **Linux spec runner** — the committed container that runs named Gradle tasks and specs of
  the factory's own build on Linux from a developer's machine: `scripts/linux-specs.sh` over
  `scripts/linux-runner/Dockerfile`, the platform of the CI `build` job (Temurin 25, git ≥ 2.56
  built from a pinned kernel.org release by `scripts/install-git.sh`, the same script CI runs),
  on a copy of the working tree, as a non-root user. `verification-scope.md` runs platform specs
  through it before the root `check` and before a push, so CI is never the first Linux signal.
  Introduced by `make-pipe-reads-non-parking` (ADR 0018, "The method rule"). *Not:* the sandbox
  base image, the box a gnome runs in.

## Release and distribution

Introduced by `add-release-pipeline`; the release flow is the developer guide's
*Releasing* section.

- **Product version** — the version of the factory as a product: the release
  tag without its leading `v` in a release build, `0.0.0-dev` in every other
  build. Stamped into the boot jar's build info and read at runtime only by
  `FactoryVersion`; `gnomish --version`, the serve snapshot and the ledger
  report it. *Not:* the plugin-contract version, which `gnomish-plugin-api`
  declares in its own build file. *Never:* build version, app version.
- **Distribution archive** — `gnomish-<version>.tar.gz` or
  `gnomish-<version>.zip`, the file a release publishes for operators to
  install from: one top-level folder `gnomish-<version>/` holding the launcher,
  the boot jar under `lib/`, `share/examples/`, `share/sandbox-image/`,
  `LICENSE`, `NOTICE` and `README.md`. *Never:* bundle, tarball, dist.
- **Launcher** — `bin/gnomish` in the distribution archive: the committed POSIX
  `sh` script that finds Java (`JAVA_HOME`, else `PATH`), refuses one older than
  25, adds `GNOMISH_JAVA_OPTS` and passes every argument to the factory
  unchanged, injecting no factory option. *Never:* start script, wrapper script.
- **Base tag** — the tag of the sandbox base image a factory release names: in
  the recipe's `GNOMISH_BASE_TAG` default, in the contract refusal's `FROM`
  line, and among the tags the release's image job pushes. `X.Y` for a final
  release (a tag the weekly rebuild refreshes), the full version for a
  pre-release (which never moves `X.Y`); a development build has none. Computed
  once by the build (`product-version-conventions`, read at runtime through
  `FactoryVersion.baseTag()`) and, on the shell side, by
  `scripts/release-preflight.sh`. Introduced by `add-sandbox-base-image`.
  *Not:* the product version, which is `X.Y.Z` for a final release.
  *Never:* base line.
- **Release notes file** — `docs/releases/<tag>.md`: the hand-written body of
  one release, used by the release workflow instead of notes generated from the
  merged pull requests when it exists at the tagged commit. *Never:* changelog.

## Abbreviations

| Abbreviation | Meaning                                                                       |
|--------------|-------------------------------------------------------------------------------|
| ADR          | Architecture Decision Record (`docs/adr/`)                                    |
| AI           | artificial intelligence                                                       |
| API          | application programming interface                                             |
| cgroups      | Linux control groups — kernel mechanism for resource limits                   |
| CI           | continuous integration                                                        |
| CLA          | Contributor License Agreement (`CLA.md`, ADR 0009)                            |
| CRI          | Container Runtime Interface (how Kubernetes drives containers on a node)      |
| CVE          | Common Vulnerabilities and Exposures — public vulnerability identifier        |
| DinD         | Docker-in-Docker                                                              |
| DNS          | Domain Name System                                                            |
| FR / NFR     | functional / non-functional requirement (see `.claude/rules/traceability.md`) |
| GHA          | GitHub Actions                                                                |
| ICOM         | Input, Control, Output, Mechanism — the IDEF0 box interfaces                  |
| IDEF0        | Integration Definition for Function Modeling — the stage-description model    |
| k8s          | Kubernetes                                                                    |
| L7           | network layer 7, the application layer (HTTP methods, paths)                  |
| MITM         | man-in-the-middle — an intermediary that decrypts and re-encrypts traffic     |
| OSS          | open-source software                                                          |
| PRD          | Product Requirements Document (a change's `proposal.md`)                      |
| QEMU         | Quick Emulator — software virtualization backend, weaker isolation than vz    |
| RCE          | remote code execution                                                         |
| SPDX         | Software Package Data Exchange — the standard license identifiers             |
| SSRF         | server-side request forgery                                                   |
| TLS          | Transport Layer Security                                                      |
| TOCTOU       | time-of-check to time-of-use — a race between a check and the acting on it    |
| TTL          | time to live — the staleness threshold of a lease                             |
| VM           | virtual machine                                                               |
| vz           | Apple Virtualization.framework backend — hardware virtualization on macOS     |
