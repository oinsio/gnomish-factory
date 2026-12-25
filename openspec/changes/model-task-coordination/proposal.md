# Proposal: model-task-coordination

## Why

The factory coordinates its work through the tracker. Every task has a thread there: the
markers the factory wrote (claim, abort, park, finish and six more) and the state labels that
index them. From that thread the factory answers a few questions. Who holds the task, and under
which claim epoch. How many aborts count against it. Whether it was returned or finished.
Whether a ready task may be taken now, and why not.

The glossary names all of this in its section "Task coordination", and `domain` holds none of
it. The rules live in services of `application` and in each tracker adapter, in several copies.
The copies disagree, and two of the disagreements contradict a stable requirement. The facts
below were read from the code on 2026-12-24. None was reproduced, so the tasks begin with a red
spec for each. Line numbers are those of the working copy on that day, before the sibling
changes land.

**One thread is read by two rules inside the GitHub adapter.** `fetchTask` asks
`GithubCommentBoundary` (`adapters/github/.../tracker/github/GithubCommentBoundary.java:46-114`).
The two listings ask `GithubTrackerFacts.java:57-90` and `GithubAbortFactsReader.java:100-102`.

- The abort count. With no progress marker the listing counts every abort marker on the thread.
  `fetchTask` counts only the streak of the present holder: scanning back from the newest claim
  it stops at the first marker of another instance (`GithubCommentBoundary.java:192-216`). An
  instance id is minted once per process (`InstanceId.java`), so every `gnomish take` and every
  restarted `gnomish serve` is another instance. Instance A aborts a task before its first
  durable round, instance B claims it and aborts too. B reads the count from `fetchTask`
  (`TakeOutcomeDispatch.java:87`, `TakeCrashAbort.java:119`) and gets zero, so the abort fuse
  sees one abort where two were recorded. The stable scenario "Aborts on different instances
  share one count" of `tracker/tracker-take` says the opposite. A task that fails before its
  first durable round under a cron-driven `take` never trips the fuse. The class comment of
  `GithubAbortFactsReader` (lines 24-31) calls the difference "irrelevant".
- The holder. `fetchTask` takes the newest `CLAIM` or `ABORT` marker by the time the writer
  stamped into it (`GithubCommentBoundary.java:46-59`). The listings take the claim with the
  lowest comment id after the last of four boundary kinds by position
  (`GithubClaimComment.java:100-112`). The first orders by the clocks of different machines and
  ignores a park. When the loser of a claim race dies before it deletes its comment, the listing
  names the winner and `fetchTask` names the loser. The winner asks `fetchTask` at every round
  boundary (`ClaimBoundaryCheck.java:115-118`), reads another holder, and stops its own run.
- A third copy of the winner rule decides the claim race itself
  (`GithubClaimWindow.java:57-68`), and three functions are named "latest boundary index".

**Both tracker adapters hold a full copy of about twelve thread rules.** The in-memory adapter
is the tracker of the tests. Its copy is `adapters/.../tracker/inmemory/TrackedTaskFacts.java`
and `TrackedTask.java:141-172`. Five rules differ from the GitHub copy. A dead claim is "any
claim marker left on the thread" on GitHub (`GithubTrackerFacts.java:64-66`) and "the last
claim follows the last boundary" in memory (`TrackedTaskFacts.java:55`). The held fact compares
tenures on GitHub (`GithubHeldFact.java:50-75`) and positions in memory. Replies since the last
acknowledgement are cut by position on GitHub (`GithubDecisions.java:48`) and by time in memory
(`TrackedTask.java:166-172`). A beat is taken on GitHub only for the live claim of the beating
instance (`GithubHeartbeat.java:86-88`), and in memory for any live claim
(`ClaimLeases.java:62-71`), because the operation `heartbeat` does not say who beats. A claim
is refused in memory whenever the task is in the working state (`InMemoryWriteOps.java:33-35`),
and on GitHub only when another claim marker with a lower id follows the last boundary
(`GithubClaimWindow.java:57-68`). Specs that pass on the in-memory tracker therefore prove
rules that production does not follow. One more rule of the GitHub copy contradicts the order
this change states: the latest progress marker is chosen by the time its writer stamped
(`GithubCommentBoundary.java:131-145`), for both readers.

**The state of a task in the tracker has three models and two converters.** The board and the
take read the adapter's `TrackerTaskState`. The reaper and the sandbox sweep read the
classification of `application` (`app/lease/TrackerShapeClassifier.java:44-86`) over
`TrackerFacts`. `OpenTask.java:87-95` rebuilds facts from a state, and
`TrackerObservation.java:63-65` rebuilds facts from two booleans. A task that wears the working
label after its park marker landed is "working, held by A" on the board and "index lagging" to
the reaper. A task that wears the needs-human label with no park marker makes `listOpen` throw
for every task (`GithubParkReason.java:49`, called at `GithubOpenQuery.java:133`), so one label
set by hand stops the reaper and the board.

**"May this ready task be taken, and why not" is written twice.**
`app/take/FeedPolicy.java:103-135` selects for the feed and returns a bare list.
`board/EligibilityPolicy.java:50-74` explains for the board. The order of their checks differs.
Two callers run the filters again to learn why the list is empty
(`BareTakeClaimWalk.java:141-171`, `serve/IdleTiming.java:55-58`). The backoff both use shifts
by the abort count with no bound (`BackoffPolicy.java:59`): from 58 aborts on the multiplication
overflows and the feed throws for every task. The count is bounded by the fuse, and the fuse is
the mechanism that the first finding shows broken.

**"Under which claim epoch does this process hold the task" has two books.**
`app/lease/ClaimEpochBook.java` is keyed by the task id as text. `app/lease/HeldClaims.java:31`
keeps a second map keyed by `TaskRef`. `serve/ServeShutdown.java:130-132` asks the second and
falls back to the first. The pair "task and epoch" is a private record three times
(`ClaimLossFlag.java:173`, `HeldClaim.java:17`, `LiveTenures.java:72`), under three keys. The
stable requirement "The tenure record is published to writers" says that no component keeps a
second tenure record.

**"Is the claim still ours" is asked by instance alone.** `ClaimGuard.java:48-51` and
`ClaimBoundaryCheck.java:126-128` compare the holder's name with this process. One `serve`
process that lost a claim and claimed the same task again in another slot would pass the guard
for the final write of the tenure it lost. This cannot happen in operation today. The feed
skips a ready task that still occupies a local slot (`serve/FeedCycle.java:170-185`), which is
the stable requirement "Scheduler runs N slots over the existing take cycle" of
`serve/factory-serve`, and its comment gives the reason: "the InstanceId-based fence cannot
tell the old slot from a new same-instance claim". The guard therefore depends on the order in
which the feed works. This change keeps the skip and makes the comparison by claim epoch a
second line of defence that holds whatever the feed does.

**A tenure is ended past its owner.** The sibling `unify-run-ending` leaves three bare releases
of a claim (`ClaimedRunFailureDispatch.java:212-219`, `RevocationHandler.java:87`,
`TakeContainerEngineExecution.java:157`) beside `ClaimOutageRelease`, with three policies for a
release that fails. Two of them let the failure escape after the stop note was posted, so a
revoked run can leave through the crash arm, which records an abort on a task this process no
longer holds and ends the command with exit code 12, or 13 at the fuse, where a revocation
ends it with 14. The GitHub adapter's release makes no request (`GithubTracker.java:113-115`),
so the case is reached only by an adapter whose release writes. The abort record is written
once with no retry (`AbortHandler.java:175-190`), so a tracker that is down for a second loses
the record that the fuse counts.

Audience: an operator whose task is retried without end or stopped by its own factory, and the
maintainer who adds a marker kind or a tenure rule and must today edit two adapters, about ten
methods on each side, and two policies. Urgency: the series of changes in pull request 162
changes the tracker port once, and the siblings handed this work here by name.

## What Changes

- **ADDED** a model of task coordination in `domain`: the thread of a task as one value with
  one set of rules, the tenure of a claim as one value, and work intake as one answer with its
  reason.
- **ADDED** one reading of a thread. `fetchTask`, `listReady`, `listOpen`, the board, the take,
  the reaper and the sandbox sweep ask the same value the same questions.
- **MODIFIED, BREAKING for tracker plugins** the tracker port. An adapter delivers the thread of
  a task and concludes nothing from it. `ReadyTask` and `OpenTask` become one listed task,
  `TrackerFacts` is replaced by the thread, also in `RepairIndexResult`, and `TrackerTask`
  carries the thread in place of its derived facts. `heartbeat` takes the tenure it beats for
  in place of the task alone. The value types of coordination move from the plugin API to
  `domain`.
- **ADDED** the closure reason as a fact of the thread. The reason a tracker gives for a closed
  task (`state_reason` on GitHub) is delivered with the thread and read from it, so the stable
  scenario "A closed issue is a revocation carrying its state reason" of
  `tracker/github-tracker` stays true without an edit.
- **MODIFIED** the abort count. It is the number of abort markers after the latest progress
  marker, in posting order, for every reader. The "claim-streak" fallback is removed. On GitHub
  `fetchTask` now reports the count the listing already reports.
- **MODIFIED** the in-memory adapter. It becomes a medium that stores markers and an index and
  holds no thread rule.
- **MODIFIED** the board. It shows the shape the reaper sees, and the reason the feed gives. A
  ready task that still carries a live claim is shown as "not in the queue", and the feed makes
  no claim attempt on it.
- **MODIFIED** the claim guard. "Still ours" compares the tenure (instance and claim epoch)
  with the live claim of the thread, at the round boundary, before a final write and at a
  beat.
- **MODIFIED** the abort record. It is written through the guarded final write, with its retry.
  This reverses, by name, the rule "best effort, a dead tracker never blocks the abort" of the
  stable requirement "Abort protocol with a K fuse" (NFR-R2 of `add-tracker-port`). A dead
  tracker now delays an abort by no more than the bound of a final write and never changes
  its result. The park of a tripped fuse, which is a step of the same protocol, already waits
  under that bound after `unify-run-ending`.
- **ADDED** one owner of the release of a claim, with one policy for a release that fails.
- **REMOVED** the second tenure map of the heartbeat, the three private pairs of task and
  epoch, the classifier and the two converters of `application`, `FeedPolicy`,
  `EligibilityPolicy`, and nine classes of the GitHub adapter that each held one thread rule.
- **MODIFIED, one exit code, declared here.** A run that stops for a revocation and whose
  release of the claim then fails ends as revoked, with exit code 14. Today the failure of
  the release escapes into the crash arm, and the command ends with 12, or with 13 at the
  fuse. The reason: the run was revoked, and a release that failed does not change how it
  ended. The crash arm would also record an abort on a task this process no longer holds. The
  case cannot be reached on GitHub, whose release makes no request. No other exit code
  changes, and every other arm of a failure stays as design D5 of `unify-run-ending` has it.

## Capabilities

### New Capabilities

- `lifecycle/task-coordination`: the thread of a task and the rules read from it, the closure
  reason of a closed task, the tenure of a claim and its one book, and the answer of work
  intake.

### Modified Capabilities

- `tracker/tracker-port`: the facts of a task are delivered as its thread; the abort count has
  one rule with no fallback; a beat is taken only for the tenure that holds the live claim;
  the in-memory adapter holds no thread rule.
- `tracker/github-tracker`: the abort count requirement of the adapter is removed, because the
  rule moves to the core.
- `tracker/tracker-take`: the release of a claim has one owner, and the abort record is
  retried. The requirement "Terminal tracker writes retry against an outage" is also modified
  by `unify-run-ending`, which is synced before this change, and this change's delta is
  written over that change's text. The requirement "Abort protocol with a K fuse" is modified
  by this change alone: its abort comment is a guarded final write, and a dead tracker delays
  the abort within a bound.
- `observability/tracker-board`: the board prints the shape and the intake reason of the core.

## Impact

- `domain`: a new package `coordination`.
- `gnomish-plugin-api`: twelve value types move to `domain`, three are replaced, the two
  results of `RepairIndexResult` carry the thread, and four operations of `Tracker` change a
  return type or a parameter type (`listReady`, `listOpen`, `repairIndex`, `heartbeat`). This
  is part of the one breaking version the series takes (design D16).
- `adapters/github`: nine classes are deleted, one reader and one marker codec are added, and
  every state write reads the transition table of the core.
- `adapters` (in-memory tracker): `TrackedTaskFacts` is deleted, `TrackedTask` and
  `ClaimLeases` shrink, and the seeding harness seeds markers.
- `application`: `app/lease`, `app/take`, `board`, `app/sandboxlifecycle`, the claim walk of
  `take` and of `serve`, `app/daemon/RestartBackoff`.
- `sandbox/docker`: one import, because `InstanceId` moves.
- `bootstrap`: three architecture specs in its tests, and the four specs that need both
  tracker adapters or the GitHub adapter beside `application`. Only the tests of `bootstrap`
  see both (`bootstrap/build.gradle:89-91`).
- `test-fixtures`: the tracker contract suite and the GitHub stand-in.
- `docs/glossary.md`, one new ADR, `docs/sync-pair-registry.md` (one row removed),
  `docs/guides/adapter-author-guide.md`, `docs/guides/operator-guide.md`.
- The git modules (`gittransfer`, `gitobjects`, `adapters/git`) are not edited. They keep
  reading the claim epoch through `ClaimEpochSource`, which stays where it is.
- No new module and no new library.
- Order with other active changes. `add-claim-return` adds a marker kind and starts with
  `/opsx:update` over this model (NG10). `add-tracker-task-hierarchy` adds a field to
  `ReadyTask` and a step to `FeedPolicy`, and this change deletes both. Whichever of the two
  is implemented second starts with `/opsx:update`: after this change the hierarchy fact is a
  component of `ListedTask` and its filter is one more refusal of `Intake`; before it, this
  change carries the field and the step over. `add-vault-secrets-provider` adds a kind of
  daemon condition, which this change does not touch (NG1).

## Goals

- G1: one thread gives one answer. No two readers of the factory can state a different holder,
  abort count, shape or boundary for the same thread.
- G2: a tracker adapter holds no rule of coordination. A new marker kind or a changed tenure
  rule is one edit in `domain`.
- G3: the abort fuse counts every abort since the last durable round, whichever instance
  recorded it, as the stable requirement says.
- G4: one book says which tenure this process holds on a task, under one key.
- G5: the feed and the board give the same reason for the same ready task, from one function.
- G6: the class cannot return unnoticed. A second derivation of a thread fact, a second tenure
  map and a second release fail the build.

## Non-Goals

- NG1: the conditions of the daemon as a model. This is the largest cut of this change, and
  it is a change of its own with the name `model-daemon-conditions`. No task of this change
  depends on it. It can be proposed from this text alone. What it finds today:
  - The health of one condition is copied through seven record types:
    `app/serve/RemoteOutageHealth.java:30-37`, `serveobservability/RemoteHealth.java:28-35`,
    `serveobservability/ConditionHealth.java:24-32`, `serveobservability/json/RemoteDto` and
    `ConditionDto.java:21-29`, and the two members `RemoteGateOpen` and `PreconditionOpen` of
    `dashboard/AlertCondition.java:109-130`. The snapshot carries the remote twice, and the
    dashboard skips the second by its token (`dashboard/AlertConditionEvaluator.java:104`).
  - A kind of condition is added in nine places: `app/take/DaemonConditionKind.java` (seven
    constants), `serveobservability/ConditionTokens.java:29-36`, the hand list
    `app/serve/RemoteOutageGates.java:32-38`, the two switches of
    `app/serve/PreconditionConditionLog.java:37-47` and `:80-113`, the catalogue of operator
    events, `app/OperatorPreconditionRefusals.java`, `app/ServePreconditions.java`,
    `app/serve/ConditionLog.java:45` and `app/serve/ConditionSubject.java:30-55`. A kind left
    out of the hand list compiles and is never probed.
  - Two events own fourteen event codes: `REMOTE_OUTAGE_GATE_OPENED` and
    `REMOTE_OUTAGE_GATE_SUSTAINED_OPEN` (GF145, GF146), and the twelve codes
    `CONDITION_<KIND>_OPENED` and `CONDITION_<KIND>_SUSTAINED_OPEN` of the six other kinds
    (GF174 to GF181, GF188, GF189, GF196, GF197).
  - "Open too long" has two judges. The daemon uses the operator's setting
    `factory.serve.remote-sustained-open-threshold` (`app/serve/RemoteOutageGates.java:70`,
    `:81`). The dashboard uses its own constant of one hour, for the remote only
    (`dashboard/AlertConditionEvaluator.java:50-59`). With the setting at ten minutes the
    daemon reports the condition as sustained after ten minutes, and the dashboard shows
    "probing" for fifty more. A precondition that is open for a day is never shown as
    sustained.
  - "Stale after three intervals" is written four times: `dashboard/SnapshotReader.java:41`
    (the snapshot), `dashboard/AlertConditionEvaluator.java:48` (the reaper),
    `dashboard/SandboxHygieneAlertEvaluator.java:33` (the sweep) and
    `dashboard/DashboardHtmlRenderer.java:140` (the page).
  - The classes named after the remote outage serve all seven kinds.

  What it builds: one value for a condition with one record of its state (opened, why, since
  when, the probe, the next probe, sustained since), written by the daemon and read by the
  dashboard; "open too long" recorded by the daemon under the operator's threshold; one
  freshness rule for the snapshot, the reaper, the sweep and the page; the kind carrying its
  token, its two event codes and its probe, so that the set of conditions is the set of
  kinds; and the remote outage, the container runtime, the provider and the tracker as
  instances. Its first task is a red spec: the dashboard shows "probing" while the daemon has
  logged the condition as open too long.

  Order with the active change `add-vault-secrets-provider`, which adds the kind
  `SECRETS_STORE` (its design D7 and its task 6.1). That change fulfils the words "the change
  that adds a kind of daemon condition", and it is not the pickup. If `model-daemon-conditions`
  is implemented first, `add-vault-secrets-provider` starts with `/opsx:update` and adds its
  kind as one member. If `add-vault-secrets-provider` is implemented first, it adds its kind
  in the nine places as its task 6.1 lists them, and `model-daemon-conditions` then folds
  eight kinds. Pickup: the owner schedules `model-daemon-conditions` after this change. It is
  due at once on the first report of a dashboard that showed "probing" for a condition the
  daemon had reported as sustained, and before any change that adds a ninth kind.
- NG2: the provider condition as an aggregate (the strike rule, "due", "in force", the fold of
  several condition tasks, in `app/condition`), and "a reason is a provider hold" tested in
  three places. Intake reads a condition in force through one interface and decides none of its
  rules. Pickup: `model-daemon-conditions` (NG1), or the change that adds a third hold reason.
- NG3: retry delays beyond the one doubling. This change gives the doubling with a cap one
  owner, because the backoff of intake moves and its arithmetic overflows. The jitter of at
  most 20 percent (two copies), the lease thresholds of `app/lease/LeaseThresholds.java` with
  their formula restated in a message of `TrackerConfigRule`, and the eleven places that report
  a repeated failure stay. Pickup: `model-daemon-conditions` (NG1), or the change that adds a
  third jitter.
- NG4: the project identity resolved in three places of `bootstrap`, and the two types named
  `ProjectScope`. This is NG9 of `own-sandbox-box`, handed to this change. It is deferred
  again, because nothing in the thread, the tenure or intake reads the identity. Pickup,
  restated: the change that next changes how the identity is derived, or
  `model-daemon-conditions` (NG1) if it keys a condition by project.
- NG5: three things the siblings handed here that belong with the daemon conditions. A
  condition of its own for a git version probe that docker refused to run (NG15 of
  `own-sandbox-box`), a condition for the tracker (NG10 of `answer-tracker-calls-once`), and
  the four verdict types of an operator precondition with the run failure class in the core
  (NG3 and NG14 of `unify-run-ending`). All three go to `model-daemon-conditions` (NG1), which
  lists them as its scope. The first is a deferral for the second time. The owner decided on
  2026-12-24 to come back to it in this change, and this change cut the conditions, so Q3
  puts the re-deferral to the owner. Until then such a probe ends the run as a failed docker
  command, with the backoff and the count towards the fuse, as `own-sandbox-box` leaves it.
  Each keeps its own early condition, restated: the first report of a task whose fuse
  tripped on probes that docker refused; the first report of a daemon that kept calling a
  dead tracker at its poll interval.
- NG6: a count of rounds lost to the container runtime that survives the end of a run (NG13 of
  `own-sandbox-box`). It needs a new marker kind, and this change adds none. After this change
  a marker kind is one member of one enum and one row of one table. Pickup, restated: the
  change that adds a marker kind to the thread of a task, or the first report of a task that
  lost a round to the runtime in three runs in a row.
- NG7: typed names of the factory across the engine (task id, stage name, executor name). This
  is NG11 of `answer-git-questions-once` and NG12 of `single-entry-task-run`. This change moves
  `TaskRef` and `InstanceId` to `domain` and keys the tenure book by `TaskRef`. The engine keeps
  the task id and the stage name as text. Pickup, restated: the change that adds a second
  validation of a task id, or a second query that returns a stage name.
- NG8: one walk for the feed of `serve` and for `take` without a ref. Both walks stay two
  sequences that call the one intake. `serve` skips a task that occupies a local slot and
  retries over an outage, and a bare `take` does neither. Pickup: the change that adds a step
  to either walk.
- NG9: fencing of tracker writes on the tracker's side, and an audit of epochs along a
  history. This is NG3 of `fix-claim-epoch-fence`, which named no condition. It is judged
  here: the guard read of a final write now compares the claim epoch, and the write itself
  stays unfenced, because GitHub offers no conditional comment. Pickup: a tracker adapter whose
  medium can refuse a write by a version.
- NG10: an immediate return of a released task. The release still writes nothing on GitHub and
  the reaper returns the task after the claim TTL. This is NG13 of
  `add-subscription-limit-gate`, and its pickup stands: the active change `add-claim-return`.
  That change adds a marker kind, so it starts with `/opsx:update` over this model.
- NG11: counting a reaped tenure towards the abort fuse. A process that dies with its task is
  reaped and leaves no abort marker. A reaped claim is also what an ordinary stop of the daemon
  leaves, so the two cannot be told apart from the thread. Pickup: a marker that records why a
  tenure was reaped.
- NG12: the words of the reports and of the marker sentences. The domain gives the one phrase
  of the index repair, because two adapters spelled it as a declared pair. Every other sentence
  stays where it is. Pickup: the sibling change `unify-reports`.
- NG13: a cheaper read of a long thread, and the bound of ten pages. They are NG11 and the
  owner's decision 6 of `answer-tracker-calls-once`, and they stand.

Deferrals of earlier proposals that this change takes up: NG1 and NG2 of
`answer-tracker-calls-once` (the two rules for one thread, the table of state transitions and
the identity of a marker), the thread and tenure half of NG3 of `unify-run-ending` (the abort
record without a retry, the three releases), and NG11 of `own-sandbox-box` (the tenure book
and the ownership verdict as a model). NG1 of `fix-abort-progress-reset` ("changing the backoff
or the fuse policy") stands: the policy is not changed, and the count that feeds it is
corrected. NG7 of `add-board-command` (the board predicts no claim order) stands.

## Users & Scenarios

- U1: an operator runs `gnomish take` from cron. A task fails before its first durable round
  on every run. Today each run is a new instance, reads an abort count of zero, records one
  more abort and returns the task, without end. After this change the third run reads two
  aborts and parks the task for a human with the fuse report.
- U2: two instances race for a task, and the loser is killed before it deletes its claim
  comment. Today the winner stops at its first round boundary, because `fetchTask` names the
  loser. After this change every read names the winner, and the winner works on.
- U3: an operator sets the needs-human label on an issue by hand. Today the open listing fails,
  and the reaper and the board stop for every task. After this change the task is listed as
  parked with no recorded reason.
- U4: an operator reads the board. A row says "working" and the reaper log says "index
  lagging" for the same task. After this change the board shows the shape the reaper acts on.
- U5: an operator asks why the feed is idle. The board and the log of the feed name the same
  reason for each ready task, because both print the answer of one function.
- U6: the author of a tracker plugin moves to the new version of the plugin API. The adapter
  maps its storage to a list of markers and an index and deletes its own derivations. The
  contract suite tells the author when a marker is mapped wrongly.
- U7: a maintainer adds a marker kind. The compiler lists every place that must decide about
  it, in `domain` and in the two codecs.

## Requirements

### Functional

- FR1: the thread of a task SHALL be one value: its markers in posting order, the state labels
  that index them, and the replies of humans between them. Every fact the factory reads about a
  task in the tracker SHALL be an answer of that value.
- FR2: the order of a thread SHALL be the posting order of the tracker. No rule SHALL order
  markers by a time that a writer stamped into a marker.
- FR3: the live claim of a thread SHALL be the claim marker with the lowest claim epoch among
  the claim markers after the last boundary marker. A thread with no live claim and a claim
  marker left on it SHALL have a dead claim. A thread with no claim marker SHALL have none.
- FR4: the abort count of a thread SHALL be the number of abort markers after its latest
  progress marker, and of all its abort markers when it has none. `fetchTask`, `listReady` and
  `listOpen` SHALL report the same count for the same thread.
- FR5: a thread SHALL classify into exactly one of the ten shapes of the stable requirement
  "Total tracker-shape classification with one recovery owner", by one function. The board, the
  take, the reaper and the sandbox sweep SHALL read that one classification.
- FR6: the logical state of a task SHALL be one projection of its thread, computed by one
  function. A thread that wears the needs-human label with no park marker SHALL be parked with
  no recorded reason and SHALL NOT fail a read.
- FR7: every write that changes the state of a task SHALL take the labels that follow it from
  one table of transitions, and the index repair SHALL read the same table.
- FR8: a tracker adapter SHALL deliver the thread of a task and SHALL NOT derive a holder, a
  count, a boundary, a shape or a state from it.
- FR9: the in-memory adapter SHALL store markers and labels and SHALL answer every fact through
  the thread value, so that the two shipped adapters cannot differ in a rule.
- FR10: a marker the adapter cannot read SHALL be left out of the thread with the warning of
  today, and SHALL NOT fail the read of its task or of a listing.
- FR11: a tenure SHALL be one value: the task, the instance and the claim epoch. One book SHALL
  hold the tenures of a process, keyed by the task, and no component SHALL keep a second map of
  tasks to epochs.
- FR12: "the claim is still ours" SHALL be true only when the live claim of the thread carries
  the instance and the claim epoch of the tenure. The round boundary check, the guard of a
  final write and the acceptance of a beat SHALL ask that one question.
- FR13: the owner of a box and a tenure SHALL be mapped in one place, in both directions.
- FR14: the release of a claim SHALL have one owner. A release that fails SHALL be logged under
  one event code, SHALL end the tenure in the book, and SHALL NOT change how the run ended. A
  revoked run whose release fails SHALL end as revoked, which is the one declared change of
  an exit code.
- FR15: the abort record SHALL be written through the guarded final write: retried while the
  tracker is unavailable, skipped when the claim is no longer ours, and written once. A
  tracker that is down SHALL delay an abort by no more than the bound of a final write and
  SHALL NOT change its result.
- FR16: "may this ready task be taken now" SHALL have one answer for each task: admitted as
  returned or as fresh, or refused with one reason out of not in the queue, in backoff until
  a time, finished, held by a condition, or over the WIP limit. The checks SHALL run in that
  order, which is the order the board's stable requirement already states.
- FR17: the feed of `serve`, `take` without a ref and the board SHALL take that answer from one
  function. An empty selection SHALL carry the reasons, and no caller SHALL run a check again
  to learn why.
- FR18: the delay of a backoff SHALL be computed by one function that cannot overflow: for any
  count it is between zero and the cap.
- FR19: the published tracker contract suite SHALL hold every adapter to the thread: a write
  followed by a read gives the thread the write implies, for every operation.
- FR20: the thread of a task that is closed SHALL carry the reason the tracker gave for the
  closure, when it gave one, as text the core does not interpret. The logical state SHALL
  report that reason with "gone".

### Non-Functional: Performance

- NFR-P1: no operation SHALL make more requests to the tracker than after
  `answer-tracker-calls-once`. A listing reads each thread once.
- NFR-P2: the classification of a thread SHALL be one pass over its markers.

### Non-Functional: Reliability

- NFR-R1: the answers of a thread SHALL NOT depend on the clock of any writer.
- NFR-R2: a late answer about a former tenure SHALL NOT end, mark or guard the tenure that
  replaced it. This keeps design D16 of `harden-verification-integrity`.
- NFR-R3: a thread written by the released version 0.1.0 SHALL read as it reads today, except
  for the abort count of FR4. No marker format changes.
- NFR-R4: the abort record SHALL be retried under the bound of the final writes, and a record
  that stays unwritten SHALL be reported with the code of today.

### Non-Functional: Observability

- NFR-O1: the board SHALL name a window shape (claim pending, claim abandoned, index lagging)
  where it shows "working" today.
- NFR-O2: a failed release SHALL carry the event code `CLAIM_RELEASE_FAILED` of
  `unify-run-ending` at every place, with the reason of the release in the line.
- NFR-O3: the release notes SHALL say that a task may reach the abort fuse sooner on GitHub,
  and that a task returned by a human after the fuse parked it keeps its count: each return
  gives one attempt until a round is persisted, where a long-running `serve` on GitHub gave
  the full threshold again.

### Non-Functional: Security

- NFR-S1: the text of a marker and of a reply SHALL stay untrusted text inside the thread
  value, with the provenance the adapter gave it. Considered and otherwise not applicable: no
  credential and no sandbox boundary changes.

### Non-Functional: Cost

- Considered and not applicable: no model is called and no token is spent by this change.

## Operator Experience Criteria

- UX1: `gnomish board` shows for an open task one of the shapes by name. A task whose labels
  lag behind its marker is not shown as working.
- UX2: the reason the board prints for a ready task is word for word the reason the feed logs
  when it selects nothing.
- UX3: a task that reaches the abort threshold is parked with the fuse report of today. The
  report counts the aborts of every instance.
- UX4: an operator who set the needs-human label by hand sees the task under "awaiting human"
  with the reason "not recorded".
- UX5: the README of the plugin API lists every type that moved, with its old and its new
  package, and every type that was replaced, with what replaces it.

## Success Metrics

- M1: each of the ten red specs of task group 1 is red before its fix and green after it, or
  its task records that the measurement refuted the consequence. The spec of the former
  tenure (task 1.8) is red before its fix in every case: its consequence is unreachable in
  operation today, and its fix is a second line of defence.
- M2: zero methods of `adapters/github` and of the in-memory adapter derive a fact from a
  thread. The architecture spec finds no production class outside the model that reads the
  kind of a marker or walks the entries of a thread.
- M3: `grep -rn "Map<.*ClaimEpoch>" application/src/main` finds no declaration, and one class,
  the book, declares a map from a task to a tenure.
- M4: `Tracker.release` is called in one class of `application` and in the decorators of the
  port.
- M8: the stable scenario "A closed issue is a revocation carrying its state reason" of
  `tracker/github-tracker` is green after the change with no edit of its expectations.
- M5: the property spec of the thread generates at least 1000 threads and finds no thread for
  which two readers of the port disagree, on both adapters.
- M6: the delay function returns a value between zero and the cap for every count from 0 to
  `Integer.MAX_VALUE`, checked at the bounds and at 57, 58, 63 and 64.
- M7: the deleted classes are gone: nine in `adapters/github` (`GithubCommentBoundary`,
  `GithubTrackerFacts`, `GithubAbortFactsReader`, `GithubHistoryFactReader`, `GithubHeldFact`,
  `GithubParkReason`, `GithubClaimWindow`, `GithubClaimComment`, `GithubCommentParser`), one in
  the in-memory adapter (`TrackedTaskFacts`), and six in `application`
  (`TrackerShapeClassifier`, `FeedPolicy`, `EligibilityPolicy`, `HeldTaskPolicy`,
  `BackoffPolicy`, `HeldClaim`).

## Open Questions

- Q1: should the return of a task by a human end the abort streak? The answer is the owner's,
  and task 2.6 does not start before it is given. A task was parked by the fuse after three
  aborts with no durable round. The operator repairs the cause and returns the task. It
  aborts once more.
  - Option (a), FR4 as written: the count is three again and the task is parked at once.
    Each return gives one attempt until the first persisted round.
  - Option (b), the count starts again after a park marker: each return gives three attempts.
    It is what `fetchTask` does on GitHub today for one long-running instance, because its
    streak scan stops at the park marker (`GithubCommentBoundary.java:192-216`).

  The facts that speak for (a): the in-memory adapter counts this way
  (`TrackedTask.java:141-158`, a counter that only a progress marker resets), the GitHub
  listing counts this way (`GithubAbortFactsReader.java:100-102`), the stable requirement
  "Abort count resets on durable progress" of `tracker/tracker-port` names durable progress
  as the only reset, and the operator guide names a durably persisted round as what resets
  the counter and names no other reset. I advise (a). It also calls the human again sooner
  when the repair did not work.
  Under (a) the release notes must tell an operator: repair the cause before the return,
  because one more abort before a persisted round parks the task again at once, and on
  GitHub a return no longer gives the full threshold. Option (b) is one more kind in one
  function. If the owner chooses it, `/opsx:update` first changes FR4, design D5, the
  scenario "A park does not reset the count", task 2.6 and task 8.3.
- Q2: is a dead claim on a working task a shape that can exist? The stable requirement names
  "working, dead claim" as the abandoned claim. Under the one rule of FR3 a working task with
  no open boundary and a claim marker left has a live claim, so the combination cannot be
  reached from a thread. The classification keeps the row, because the stable requirement
  holds it, and task 1.9 measures over generated threads whether any thread reaches it. If
  none does, I advise removing the row and the dead-claim arm of the stale-claim removal in a
  change of its own, since a removal of a shape is a change of `lifecycle/claim-heartbeat`.
- Q3: a deferral for the second time, which the owner has to see. On 2026-12-24 the owner
  decided to come back, in this change, to a condition of its own for a git version probe
  that docker refused to run (NG15 of `own-sandbox-box`). This change cut the daemon
  conditions (NG1), so the item goes to `model-daemon-conditions` with them (NG5). Does the
  owner accept that, or should this one condition be added here by the old way, in the nine
  places? I advise the deferral: the condition would be the eighth kind added by hand, one
  change before the kinds become one value.
- Q4: the one version of the plugin API for the series (design D16). The tasks of
  `answer-tracker-calls-once` (5.3), `unify-run-ending` (9.5) and `single-entry-task-run`
  (9.3) each raise the version as they are written. This change may not edit them. The owner
  decides whether they are updated to the rule of D16 before they are implemented. This
  change follows the rule either way.
