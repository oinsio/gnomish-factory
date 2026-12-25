# Proposal: unify-reports

## Why

The factory tells an operator what a task did in several places: `gnomish status`, the task
list, `gnomish usage` in three forms, the board, `gnomish boxes`, the summary line of a pickup,
the finish and park comments in the tracker, the daemon's ledger and the dashboard. Each place
works out its figures and spells its words where it prints them. The copies can disagree, and
the build stays green when they do. The facts below were read from the code on 2026-12-24. None
was reproduced, so the tasks begin with a red spec for each. Line numbers are those of the
working copy on that day, before the sibling changes land. Paths are relative to
`application/src/main/java/com/github/oinsio/gnomish/` unless they name a module.

**One figure has two rules.** The agent time of a round is the wall time of the first
`transform` participant in the text of `gnomish usage` (`app/UsageTextRenderer.java:68-74`). It
is the sum over every `transform` participant in the Markdown of the same command and in the
finish comment (`status/UsageMarkdownRenderer.java:163-173`). A round with no reported wall time
prints `-` in the first and counts as zero in the second. Every executor builds one `transform`
entry today (`domain/.../engine/Participants.java:32`), so the two rules agree on today's
records. The state file permits more than one entry of a role, and nothing ties the two rules
together. The checks time of a round is summed twice as well
(`status/UsageMarkdownRenderer.java:177-184`, `status/StatusLineFormatter.java:174-178`).

**One report has three assemblies.** `gnomish usage` hands the same rows to three renderers
(`app/UsageCommand.java:111-117`). The text folds each row itself
(`app/UsageTextRenderer.java:54`). The Markdown groups the rounds by stage and folds each group
(`status/UsageMarkdownRenderer.java:138-154`). The JSON prints the rows as they are
(`usage/json/UsageReportJsonMapper.java:72-82`). No value holds "the usage of this task" that
the three could be compared against. A check and a finding are mapped to JSON by two copies of
one switch (`usage/json/UsageReportJsonMapper.java:85-124`, `status/json/AttemptMapper.java:96-147`).

**Token counts are summed by a second owner.** `domain/.../engine/UsageFold` is the owner of the
arithmetic of token counts, and the class comment of `TokenUsage` says so. The dashboard sums
the four kinds itself (`dashboard/HistoryTokens.java:48-57`, `:68-73`,
`dashboard/DashboardTokensCardRenderer.java:100`, `:107-109`) on a twin type,
`serveobservability/LedgerTokenUsage.java:23`, that mirrors `TokenUsage` field for field. The
conversion between the two is written twice (`serveobservability/RunSummaryAccumulator.java:62-65`,
`serveobservability/TaskOutcomeLineAssembler.java:147-150`).

**The outcome of a pickup has two types, three word tables and two counters.** The summary line
uses `status/TaskSummary.java:169-177` (`Outcome`, with its word). The ledger uses
`serveobservability/TaskOutcome.java:14-22`, with a converter
(`serveobservability/TaskOutcomeLineAssembler.java:130-137`), a word table in the writer
(`serveobservability/json/LedgerJsonMapper.java:208-215`) and a word table in the reader
(`dashboard/LedgerAggregator.java:154-165`). The outcomes are counted by two switches
(`serveobservability/RunSummaryAccumulator.java:46-52`, `dashboard/LedgerAggregator.java:126-131`).
The sibling `unify-run-ending` adds a fifth outcome, and its task 5.8 edits four files to do
it. The summary itself is assembled twice, as a declared pair inside one module
(`status/SummaryAccumulatorListener.java:102-120`, `app/take/TaskSummaryAssembler.java:71-92`).

**A park reason is printed in two spellings.** The board and the ledger print `escalation`,
`checkpoint` and `infra`, from two tables (`board/BoardLabels.java:69-75`,
`serveobservability/json/LedgerJsonMapper.java:217-226`). The summary line prints the name of
the Java constant, `ESCALATION` (`status/AnchorLog.java:143-149`). So do the result line of a
take (`app/take/TakeResultDescription.java:33`, `parked (ESCALATION): …`), the message of a
revocation (`app/take/RevocationReason.java:25`), the reason of a skipped take
(`app/TakeDisposition.java:143`) and a slot's DEBUG line (`app/serve/SlotOutcomeLog.java:87`).
An operator reads both words for one park in one session.

**One box has two names.** `gnomish boxes` and the Docker label call the box of a round `main`
(`sandbox/docker/.../environment/ObjectRole.java:20`). The sweep derives another word from the
name of the constant, `main-box`, and writes it to the sweep log, to the reason of a verdict
and to the ledger (`sandbox/docker/.../environment/SweepVerdictEmitter.java:99-101`,
`SandboxLifecycleDecision.java:167`, `SandboxLifecycleAging.java:59`).

**The task list decides one cell in the text render alone.** The text prints "in progress" for
a tip that carries state and no outcome (`app/TaskListRenderer.java:85-99`). The JSON has the
raw outcome and a diagnosis and no such fact (`:138-156`). The words of a recorded outcome
(`completed`, `paused`, `escalated`, `aborted`) are spelled for the list inside the git adapter
(`adapters/git/.../TaskBranchLister.java:187-195`) and again for the status document
(`status/json/StatusReportJsonMapper.java:100-106`).

**`gnomish usage` reads the task's record by its own path.** `gnomish status` classifies the
branch first and answers a record it cannot read with the shape report and exit code 7
(`app/StatusCommand.java:137-146`). `gnomish usage` reads `task.json` and `state.json` of the
registered commit itself (`adapters/git/.../TaskHistory.java:68-74`, `TaskBase.java:50-58`) and
ends with exit code 1 for the same file. A commit inside the history whose `state.json` does not
parse is skipped with a warning (`adapters/git/.../UsageHistoryWalker.java:179-187`), as the
stable scenario "Unreadable historical commit is skipped, not fatal" asks. When the skipped
commit held the last rounds of a stage, the fold of the rows no longer equals the recorded
totals, and the command ends with "the recorded totals differ from the fold"
(`app/UsageTotalsMismatchException.java:35-38`). That message names two figures and not the
commit that was skipped. A `git show` that fails for another reason is read as "the cleanup
commit" at DEBUG (`adapters/git/.../TaskStateWalk.java:110-112`). That half is closed by task
5.5 of `answer-git-questions-once` and is not repeated here.

**One method has no caller.** `executor-contract/.../SarifLevel.java:49-58` (`passes`) is a
second copy of the pass derivation that `domain/.../engine/VerdictDerivation` and
`ResultLevel.reaches` own. No main source calls it.

The siblings handed parts of this to this change by name: NG4, NG11 and NG14 of
`unify-run-ending`, NG8 of `own-sandbox-box`, NG10 and NG13 of `single-entry-task-run`, NG4 of
`answer-tracker-calls-once` and NG12 of `model-task-coordination`. The section "Non-Goals"
states the fate of each.

## What Changes

- The usage of a task becomes one value, the **usage report**. It is built once from the rounds
  the branch records and the totals it records. The text, the JSON and the Markdown of
  `gnomish usage` and the usage block of the finish comment read it and compute nothing.
- The **agent time** and the **checks time** of a round each get one rule in `domain`. The
  agent time of a round is the sum of the wall times its `transform` participants reported, and
  it is unknown when none reported one.
- Token counts are summed by `UsageFold` alone. The twin type `LedgerTokenUsage` is removed.
- The outcome of a pickup becomes one type with its word. The second enum, the converter and
  the two word tables are removed. The outcomes are counted by one tally. The summary of a
  pickup is assembled by one function from the run ending of `unify-run-ending`, and the
  declared pair of two assemblers is dissolved.
- A park reason, a box role and a recorded outcome each carry one written word on their type.
  - **BREAKING**: the summary line of a parked pickup prints the park reason as `escalation`,
    `checkpoint` or `infra`, where it printed `ESCALATION`, `CHECKPOINT` or `INFRA`. The same
    word replaces the name of the constant in the result line of a take (the batch summary of
    `gnomish take`, the drain report of `gnomish serve`, a slot's DEBUG line), in the message
    of a revocation and in the reason of a take that skipped a parked task. The reason is that
    the board, the ledger and the dashboard already print the lower-case word, and one park is
    read in all of these places. The sentences around the word do not change.
  - **BREAKING**: the sweep's log line, the reason of a verdict and the `role` field of a
    `sweepAction` ledger line print `main` for the box of a round, where they printed
    `main-box`. The reason is that `gnomish boxes` and the Docker label already say `main`. The
    other role words do not change.
- The task list gets one value for each row that says where the task stands. The text prints
  it, and the JSON gains the field `inProgress`. No other field of the list changes.
- `gnomish usage` classifies the registered commit of the task as `gnomish status` does.
  - **BREAKING**: `gnomish usage` exits 7 with the shape report for a task record that cannot
    be read, where it exited 1. A record cannot be read when a state file has an unsupported
    version, when a state file does not parse, when the files parse and break an invariant of
    the task run, when the files of the registered commit make no run, and when the record
    behind the cleanup commit of a delivered task does not read. For files that parse and break
    an invariant, `gnomish usage` may print a report with exit 0 today, because it maps no file
    to the domain. This is the alteration that NG13 of `single-entry-task-run` left to this
    change. The reason is the owner's decision of 2026-12-24: one record had two codes by the
    command that read it, and `gnomish status` and `gnomish run --resume` exit 7 for the same
    file.
  - **BREAKING**: `gnomish usage` exits 0 with the empty usage report, where it exited 1, for
    two shapes that `gnomish status` prints calmly with exit 0: a registered commit with a
    `task.json` and no `state.json` (a tip from before the contract), and a registered commit
    with no factory file that is no cleanup commit. The reason is that no record is at fault
    there, and "no round is recorded" is what `gnomish usage` already answers for a branch
    with no register. The owner confirms this alteration (Q4).
  - Every other shape keeps its answer in `gnomish usage`. A foreign range, a branch with no
    register and a register that is not an ancestor of the tip keep exit 0, the last two where
    `gnomish status` exits 7 (design D9 holds the table, shape by shape, and Q3 asks the owner).
  - The refusal "the recorded totals differ from the fold" gains one block of text. It names
    every commit the walk skipped, or says that the history could not be listed, or says that
    no commit was skipped. Its exit code stays 1.
- `SarifLevel.passes` is deleted, with a grep check.

No other exit code changes. No word, field or figure of a report changes except the ones named
above. The alterations, in one list: the word of a park reason in the summary line and the
result lines; `main` for `main-box`; exit 7 of `gnomish usage` for a record that cannot be
read; exit 0 of `gnomish usage` for two calm shapes with no state file; the field `inProgress`
in the JSON of the task list; the block of skipped commits in the refusal over differing
totals.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `cli/task-inspection`: new requirements for the one usage report behind three renders, the
  agent time of a round, the refusal of a record that cannot be read, the naming of skipped
  commits, and the task list's `inProgress`.
- `observability/factory-logging`: the requirement "An escalation is named in the log" prints
  the park reason by its one word. A new requirement states the one word of a park reason and
  the one assembly of a summary.
- `cli/manual-run`: the requirement "Exit codes by outcome family" names the park reason of
  the summary line as `infra`. The delta is layered on `unify-run-ending` and
  `single-entry-task-run`, which modify the same requirement first.
- `tracker/tracker-take` and `lifecycle/run-ending`: one scenario each of a requirement that
  `unify-run-ending` adds. The requirements are not in the stable specs yet, so design D18
  holds the exact text and task 0.2 creates the two deltas after that change is archived.
- `observability/serve-observability`: a new requirement states that the outcome, the park
  reason and the role of a ledger line are written and read through the type that owns the
  word.
- `observability/dashboard-page`: a new requirement states that the page's token totals are
  the usage fold's.
- `sandbox/sandbox-lifecycle`: a new requirement states that a role has one word in the
  inventory, the sweep's verdict and the ledger.

## Impact

- `domain`: `engine/AttemptRecord`, `engine/UsageFold`, a new value `engine/RoundTimes`, the
  word of `ParkReason` and of `RecordedOutcome`.
- `application`: the packages `status`, `usage`, `board`, `dashboard`, `serveobservability`,
  the commands `UsageCommand` and `StatusCommand` and their renderers in `app`, the port
  records `app/port/git/UsageHistoryResult` and `TaskListRow`, `app/take/TaskSummaryAssembler`
  (deleted), and the four places that print a park reason in a result line
  (`app/take/TakeResultDescription`, `app/take/RevocationReason`, `app/TakeDisposition`,
  `app/serve/SlotOutcomeLog`).
- `adapters/git`: `UsageHistoryWalker`, `TaskHistory`, `TipEnvelopeReader`, `TaskBranchLister`,
  `GitTaskStore`. No
  type of git enters `domain` or `application`. No file of `gittransfer` or `gitobjects` is
  edited.
- `sandbox/docker`: `ObjectRole`, `SweepVerdictEmitter`, `SandboxLifecycleDecision`,
  `SandboxLifecycleAging`.
- `executor-contract`: `SarifLevel`.
- Documentation: `docs/glossary.md`, `docs/sync-pair-registry.md`,
  `docs/guides/operator-guide-observability.md`, `docs/guides/operator-guide-inspect.md`,
  `docs/guides/operator-guide-sandbox.md`, the release notes.
- No new dependency. No tracker call, no docker call and no git call is added to a happy path.

Order. This change starts after `answer-git-questions-once`, `own-sandbox-box`,
`answer-tracker-calls-once`, `unify-run-ending`, `single-entry-task-run`,
`model-branch-register-pair`, `refuse-task-with-gone-branch` and `model-task-coordination`
are archived. It needs two things of them: the run ending and the park reason in `domain`
(`unify-run-ending`, design D1 and D4), and the one parse of a registered commit that hands
back the task record (`single-entry-task-run`, design D5). It overlaps with no requirement the
active change `fix-torn-pair-read` modifies.

Sync order. Three requirements that `unify-run-ending` and `single-entry-task-run` add or
modify fix a text or a code this change alters: "Exit codes by outcome family" of
`cli/manual-run`, "Run and take report the park reason the escalation answers" of
`tracker/tracker-take`, and "A failure of a run is classified once" of `lifecycle/run-ending`.
Both siblings are synced before this change, and this change's deltas are layered on theirs
(design D18).

## Goals

- G1: every figure of a usage report is computed once, and the three renders of `gnomish usage`
  and the finish comment print the same value.
- G2: the agent time and the checks time of a round have one rule each.
- G3: one type owns the word of a pickup's outcome, of a park reason, of a box role and of a
  recorded outcome. No other class spells one of these words.
- G4: the summary of a pickup has one assembler.
- G5: a task record that cannot be read gives exit code 7 in `gnomish status`,
  `gnomish run --resume` and `gnomish usage`. Every other shape of a branch keeps the exit code
  `gnomish usage` gives it today, except the two calm shapes "What Changes" names.
- G6: an operator who gets a usage refusal learns which commit was skipped.
- G7: no report prints a different word or figure than before, except the alterations named in
  "What Changes".

## Non-Goals

- NG1: the ledger and the snapshot as formats with one owner each. This is the largest cut of
  this change, and it is a change of its own, `own-ledger-and-snapshot-formats`. It can be
  proposed from this text alone. What it finds today:
  - "Append the line, and on an I/O failure log one coded error" is written six times, with
    six event codes: `serveobservability/writer/LifecycleLedgerWriter.java:59-66`,
    `RemoteOutageLedgerWriter.java:50-67`, `RoundOutcomeLedgerWriter.java:120-128`,
    `RunSummaryLedgerWriter.java:58-65`, `SweepLedgerWriter.java:84-88` and
    `TaskOutcomeLedgerWriter.java:113-120`.
  - The version `1` and the type word of a line are typed in each mapping:
    `serveobservability/json/LedgerJsonMapper.java:91-92`, `:118-119`, `:126-127`, `:143-144`,
    `:162-163`, `:179-180`, `RoundOutcomeLineMapper.java:33-34` and
    `SweepActionLineMapper.java:36-37`.
  - The readers take a JSON tree and spell the type words and the field names again:
    `dashboard/LedgerAggregator.java:103`, `:110`, `:116`, `:144-146`,
    `dashboard/HistoryTokens.java:23`, `:62-65`, `dashboard/SweepActionAggregator.java:81`,
    `:92-109`, and the three category words at `:121-126`.
  - A line whose type word or category word the reader does not know is dropped with no
    message (`dashboard/LedgerAggregator.java:116-118`, `dashboard/SweepActionAggregator.java:94-96`).
    A renamed type word empties a block of the dashboard while the build stays green. The
    stable scenario "An unknown outcome is skipped" of `observability/dashboard-page` asks for
    the skip of an outcome word, so the follow-up keeps the skip and adds the report: the page
    says how many lines it could not read, and the log names the word once.
  - The file name of a day and "the ledger's day is the UTC day" are each written in several
    places: `serveobservability/ObservabilityPaths.java:47`,
    `serveobservability/writer/LedgerRetentionSweeper.java:41`, `:76`,
    `writer/RotatingLedgerAppender.java:70`, `app/ObservabilityAssembly.java:111`,
    `dashboard/DashboardRenderCycle.java:81`, `:95`.
  - "A sweep verdict is an action when it is one of three categories" is written three times:
    `serveobservability/SweepActionLine.java:94-96`, `writer/SweepLedgerWriter.java:79-81`,
    `dashboard/SweepActionAggregator.java:121-126`. The ownership mode word `tracked` is typed
    at `dashboard/SweepActionRow.java:47` beside `sandbox/docker/.../OwnershipMode.java:12`.
  - The snapshot has one writer and one reader, `serveobservability/json/SnapshotJsonMapper.java`
    and `SnapshotJsonReader.java`, with the words `open` and `closed` typed at four places
    (`SnapshotJsonMapper.java:217`, `:227`, `SnapshotJsonReader.java:101`, `:230`). The
    conversions of the feed and heartbeat states are `valueOf(name())`
    (`serveobservability/FeedSnapshotAssembler.java:42`, `VitalsSnapshotAssembler.java:50`).

  What it builds: the ledger as one owner of its line kinds, where each kind has its type
  word, its version, one typed write and one typed read; one append with one failure code and
  the kind as a field of the line; the ledger's day as a value; a reader that reports a line
  it cannot read; `SweepVerdictCategory` answering "is an action" itself; the snapshot's
  writer and reader sharing the types that own the words; and a rule for when a format's
  version is raised. Its first task is a red spec: a `taskOutcome` line whose type word was
  renamed in the writer leaves the outcomes block of the dashboard empty with no line in the
  log and no note on the page.

  The line between that change and the planned `model-daemon-conditions`. The follow-up owns
  how a section of the snapshot is written and read: the codec, the words, the version and
  what a reader does with a word it does not know. `model-daemon-conditions` owns what the
  sections `remote` and `conditions` hold: one health value for a condition, the remote as one
  member of the list, "sustained since" recorded by the daemon, and one freshness rule for the
  snapshot, the reaper, the sweep and the page. If `model-daemon-conditions` lands first, the
  follow-up takes its one health value as the content of a section. If the follow-up lands
  first, `model-daemon-conditions` changes the content through the owned codec.

  Why the cut is kept. This text is enough to propose the follow-up from. The cut part would
  not fit into this change: it is a format with a codec, a version rule and a reader that
  reports, and this change is about figures and words. The two word changes this change
  declares (`main` for `main-box`, the lower-case park reason) are safe to make before the
  format has one owner: the dashboard tests no value of `role`, and the ledger already writes
  the lower-case park reason.

  Advice recorded for the owner, who decides (Q2). Do not merge
  `own-ledger-and-snapshot-formats` with `model-daemon-conditions`, and do the formats first.
  What each choice costs:
  - Two changes, the formats first: `model-daemon-conditions` then changes the content of two
    sections through a codec that already has one owner and a version rule, so its new health
    value is written and read in one place. The cost is that the conditions wait for one more
    change.
  - Two changes, the conditions first: the new health value is typed into the writer and the
    reader by hand, at the places listed above, and the follow-up then moves it again. The
    cost is one more hand-kept pair for the time between the two changes.
  - One merged change: one review holds a format, its version rule and a domain model of
    conditions. The cost is a change past the bound of one initiative, and a fault in the
    codec then blocks the model, or the other way round.

  What this change does take of the ledger: the three word sets a report and the ledger share
  (the outcome of a pickup, the park reason, the box role) get their owner here, and the
  writer and the reader call it. Pickup: the change that adds a kind of line to the ledger, a
  section to the snapshot or a word to the type words or the category words. It is due at once
  on the first report of a dashboard block that went empty after an upgrade.
- NG2: the forms a duration, a count and a moment are printed in. A duration has five forms
  (`status/UsageMarkdownCells.java:99-114`, `board/BoardLabels.java:121-137`,
  `app/BoxesTextRenderer.java:96-109`, `dashboard/DashboardOutcomesCardRenderer.java:85-92`,
  `dashboard.js:11-27`). A compact number has two, and a billion is `B` on the dashboard and
  `G` in the tracker comment (`dashboard/DashboardCompactNumber.java:34`,
  `status/UsageMarkdownCells.java:36`). The reset time of a provider hold has three
  (`app/port/run/ProviderHoldLine.java:75-98`, `board/BoardLabels.java:42`, `:59`,
  `dashboard/DashboardAlertLabels.java:45-47`). The words "every model" for an empty model
  scope are typed twice (`app/port/run/ProviderHoldLine.java:108-110`, `board/BoardLabels.java:58`).
  Stable requirements and the guides quote these forms per report, so making them one changes
  what five reports print, and no report is wrong today. Pickup: the change that adds a sixth
  form of a duration or a third form of a compact number, or the first report of an operator
  who read `1.2G` and `1.2B` as two figures.
- NG3: the sentences of the tracker reports and of the result lines (how to return a parked
  task in three wordings, a take result in words in three classes, the `Branch:` trailer in
  two). This is NG4 of `answer-tracker-calls-once` and NG12 of `model-task-coordination`,
  whose pickup names this change. It is judged here and deferred again, because the sentences
  are instructions to a human, composed from a park reason and a tracker state, and this
  change is about figures and words of a type. One thing inside those sentences is taken up:
  the park reason is printed by its word and no longer by the name of the constant, in
  `TakeResultDescription`, `RevocationReason`, `TakeDisposition` and `SlotOutcomeLog` (design
  D6). The wording around it stays. The note the in-memory tracker writes into its own thread
  (`parked (INFRA): …`) stays too: it is an adapter's text in its tracker. Pickup, restated:
  the change that adds a third
  renderer of a tracker report or a fourth park reason, or that renames the tracker state
  `ready`.
- NG4: the three event codes of a refused operator precondition and the two of a provider
  hold. This is NG11 of `unify-run-ending`, whose pickup names this change. It is judged here
  and deferred again: the codes are written by the command that ended, this change gives the
  commands no reporter of an ending, and the catalogue's rule "one code, one call site" holds
  for all five. Pickup, restated: the change that gives the commands one reporter of an
  ending.
- NG5: the diagnosis line of `gnomish status <task>`, which the text prints after the report
  (`app/StatusCommand.java:164-169`) and the JSON document does not carry. The status document
  is a versioned JSON contract with a reference anchor, and a new field is a change of that
  contract. Pickup: the change that next adds a field to the status document.
- NG6: the words of a round's stop and of a check verdict in the state file. This is NG11 of
  `fix-untruthful-operator-reports` and NG4 of `model-task-run-aggregate`. This change joins
  the two copies inside `application` (the status document and the usage report) into one
  mapping. The copy in `adapters/git/.../state/StateCheckMapper.java` and `StateStopMapper.java`
  stays a registered pair, because the state file is versioned apart from the reports. Pickup,
  restated: the change that adds a constant to one of the two word sets.
- NG7: the outcome tokens of the state file (`adapters/git/.../state/TaskJsonMapper.java:174-180`).
  `unify-run-ending` declares them a pair with the status document (its task 6.5). This change
  gives the list and the status document one word on the type and leaves the state file's
  mapper as it is, for the reason of NG6. Pickup: the change that adds a recorded outcome
  kind.
- NG8: cost in the ledger and on the dashboard (NG3 of `fix-untruthful-operator-reports`), and
  the stage and reason of a parked task in the dashboard's waiting block (NG4 there). Neither
  condition is met. They stand.
- NG9: the rest of the small copies the audit listed beside the reports: the file name
  `config.yaml` typed in four classes of `app/describe`, the two records of a schema
  violation in `executor-contract`, the two types named `ProjectScope`, the four loop wrappers
  and the declared command line of each subcommand. None is a report. Pickup: the change that
  next edits the class that holds the copy.
- NG10: the daemon conditions and the thresholds the dashboard judges by its own constants.
  This is NG1 of `model-task-coordination`, the planned `model-daemon-conditions`. It stands.

Deferrals this change takes up: NG4 of `unify-run-ending` (the report value of a pickup and
the two assemblers), the first part of NG14 of `unify-run-ending` (one printed word for a park
reason), NG8 of `own-sandbox-box` (the two words of one role), NG10 of `single-entry-task-run`
(what `usage` and the tracker reports assemble) and NG13 of `single-entry-task-run` (the exit
code of `gnomish usage`). The refactoring register (`docs/refactoring-register.md`, entries O1
to O4 of `model-task-run-aggregate`) names no file this change edits for the reason of its
entry, so none is met.

## Users & Scenarios

- U1: an operator runs `gnomish usage <task>` and `gnomish usage <task> --markdown` and
  compares the agent time of a stage. The two agree, for every record the state file permits.
- U2: an operator reads the summary line of a parked pickup in the log and the same task on
  the board. The park reason is one word in both.
- U3: an operator finds a box with `gnomish boxes` and looks for it in yesterday's ledger and
  in the sweep's log by its role. The role is one word in all three.
- U4: a script runs `gnomish status <task>` and then `gnomish usage <task>` on a branch whose
  `state.json` is of a version this build does not read. Both end with exit code 7 and the
  same shape report.
- U5: an operator gets "the recorded totals differ from the fold" from `gnomish usage`. The
  message names the commit whose `state.json` could not be read.
- U6: a script reads `gnomish status --json` and tells a task that is running from one that
  never started, by the field `inProgress`.
- U7: a developer adds a sixth outcome of a pickup. The compiler names every place that must
  handle it, and no word table is edited by hand.

## Requirements

### Functional

- FR1: the usage of a task SHALL be one value built once from the recorded rounds and the
  recorded totals. The text, the JSON and the Markdown of `gnomish usage` and the usage block
  of the finish comment SHALL print that value and SHALL compute no figure.
- FR2: the agent time of a round SHALL be the sum of the wall times its `transform`
  participants reported, and SHALL be unknown when none reported one. Every report SHALL take
  it from one owner.
- FR3: the checks time of a round SHALL be the sum of the durations of its checks, taken by
  every report from one owner.
- FR4: token counts SHALL be added and totalled by the usage fold alone, in every report, the
  ledger and the dashboard included.
- FR5: the outcome of a pickup SHALL be one type that carries its word. The summary line, the
  ledger line and the dashboard SHALL write and read the word through that type, and the
  outcomes SHALL be counted by one tally.
- FR6: the summary of a pickup SHALL be assembled by one function from the run ending, for
  `run`, `take` and `serve` alike.
- FR7: a park reason SHALL be printed by one word in the summary line, in the result line of a
  take, in the message of a revocation, on the board, in the ledger and on the dashboard. None
  of these places SHALL print the name of a constant.
- FR8: the role of a box SHALL be printed by one word in `gnomish boxes`, in the sweep's
  verdict and in the ledger.
- FR9: a recorded outcome SHALL be printed by one word in the task list and in the status
  document, and the git adapter SHALL hand the list the outcome and no word.
- FR10: each row of the task list SHALL say where the task stands by one value that the text
  and the JSON both print. The JSON SHALL carry `inProgress`.
- FR11: `gnomish usage` SHALL classify the registered commit of the task by the classification
  that `gnomish status` uses. For a task record that cannot be read it SHALL print the shape
  report and exit 7. For every other shape of a branch it SHALL keep the exit code it gives
  today, except that a branch `gnomish status` prints calmly and that carries no state file
  SHALL give the empty usage report and exit 0.
- FR12: when `gnomish usage` refuses because the fold of the walked rounds differs from the
  recorded totals, the refusal SHALL name every commit the walk skipped, and SHALL say so when
  the history could not be listed at all. It SHALL say "no commit was skipped" only for a
  history that was listed and read in full.
- FR13: a check and a finding SHALL be mapped to the JSON of the status document and of the
  usage report by one mapping.
- FR14: `SarifLevel.passes` SHALL be removed, and the pass derivation SHALL have the one owner
  in `domain`.

### Non-Functional: Performance

- NFR-P1: no report SHALL start more git processes, docker processes or tracker calls than it
  does today. `gnomish usage` SHALL read `task.json` of the registered commit once.

### Non-Functional: Reliability

- NFR-R1: a report SHALL stay read-only. The stable requirement "Read-only guarantee" of
  `cli/task-inspection` holds for the new read of `gnomish usage`.
- NFR-R2: a ledger line written before this change SHALL still be read. A `sweepAction` line
  that carries `main-box` SHALL be counted as before.

### Non-Functional: Observability

- NFR-O1: every word and figure a report prints SHALL be equal before and after this change,
  except the alterations "What Changes" names. A spec SHALL pin each report against a fixed
  input.
- NFR-O2: the warning for a skipped commit (`USAGE_HISTORY_COMMIT_UNREADABLE`) SHALL stay, and
  no event code SHALL be added or retired.

### Non-Functional: Security

- NFR-S1: every text of a branch document or of a subprocess that a report prints SHALL keep
  the exit of its report plane. The usage report value SHALL carry such text as untrusted
  text, never as a plain string.

### Non-Functional: Cost

- NFR-C1: no token is spent and no cost figure is added. The cost a report prints SHALL be the
  usage fold's, as today.

## Operator Experience Criteria

- UX1: the summary line of a parked pickup reads `outcome=awaitingHuman (escalation:
  attemptsExhausted)`. The guide of the log shows that form.
- UX2: a sweep verdict line reads `role=main` for the box of a round, and the reason reads
  `unowned running main`.
- UX3: `gnomish usage` on a record that cannot be read prints what `gnomish status` prints for
  it, and exits 7.
- UX6: the batch summary of `gnomish take` and the drain report read `parked (escalation): …`
  for a parked task.
- UX4: the refusal of `gnomish usage` over differing totals ends with one line for each
  skipped commit: the short commit id and why its `state.json` could not be read.
- UX5: the release notes list every alteration "What Changes" names, with the old and the new
  form, and say which scripts are affected: one that greps the summary line or a result line
  for `ESCALATION`, one that reads `role` of a `sweepAction` line, and one that tests exit code
  1 of `gnomish usage`.

## Success Metrics

- M1: the six red specs of task group 1 are green, each on the input that showed the
  difference before the fix.
- M2: `grep -rn "ExecutorRole.TRANSFORM" application/src/main/java/com/github/oinsio/gnomish/status
  application/src/main/java/com/github/oinsio/gnomish/usage
  application/src/main/java/com/github/oinsio/gnomish/app/UsageTextRenderer.java` returns no
  line: no renderer picks the participants of an agent time, because the rule is a query of
  the round in `domain`.
  The line "execution finished" of `status/LoggingEventListener.java:138` prints the wall time
  of one execution (`ExecutorUsage`), which is no figure of a round, and it stays.
- M3: the classes `serveobservability/TaskOutcome`, `serveobservability/LedgerTokenUsage` and
  `app/take/TaskSummaryAssembler` no longer exist, and `grep -rn "Kept in sync with"
  application/src/main/java/com/github/oinsio/gnomish/status/SummaryAccumulatorListener.java`
  returns no line.
- M4: the six word tables no longer exist: `LedgerJsonMapper.toOutcome`,
  `LedgerJsonMapper.toParkReason`, `LedgerAggregator.parseOutcome`,
  `BoardLabels.parkReasonLabel`, `SweepVerdictEmitter.roleLabel` and
  `TaskBranchLister.outcomeLabel`. A grep for each name over the main sources returns no line.
- M5: `gnomish status <task>`, `gnomish run --resume <task>` and `gnomish usage <task>` exit 7
  for one branch with an unsupported `state.json`, in one spec. The spec of task 1.4 holds one
  feature for each row of the table of design D9, and each is green.
- M6: `grep -rn "\.passes(" --include="*.java" --include="*.groovy" .` returns no line that
  names `SarifLevel`.
- M7: the golden-output specs of `status`, the task list, `usage` in three forms, the board,
  `boxes`, the summary line, the finish comment, the three ledger lines and the dashboard page
  pass with no edit, except the lines the declared alterations change.

## Open Questions

- Q1: the summary line prints the park reason in upper case today, and a stable scenario and
  the operator guide quote that form. This change prints the lower-case word, because three of
  the four places already do and two of them are JSON documents that scripts read. The other
  way is to keep `ESCALATION` in the log and make the board, the ledger and the dashboard
  follow it, which changes two JSON documents. The proposal takes the lower-case word. The
  owner confirms or reverses it before task 4.2 starts.
- Q2: the follow-up of NG1 has the working name `own-ledger-and-snapshot-formats`. The owner
  schedules it and its order with `model-daemon-conditions`. The advice recorded in NG1 is two
  changes, with the formats first. The conditions first costs one more hand-kept pair until
  the formats follow. One merged change costs a change past the bound of one initiative.
- Q3: `gnomish status` exits 7 for a branch with no register and for a register that is not an
  ancestor of the tip. `gnomish usage` prints a report with exit 0 for both today, and this
  change keeps that, because no record is at fault and the owner's decision of 2026-12-24 is
  about a record that cannot be read. The other way is that `gnomish usage` refuses both as
  `gnomish status` does. That is two more exit codes changed from 0 to 7, and for a branch
  with no register it reverses FR24 of `harden-verification-integrity`. The proposal keeps
  exit 0. The owner confirms or reverses it before task 5.2 starts.
- Q4: for a registered commit with a `task.json` and no `state.json`, and for one with no
  factory file, `gnomish usage` exits 1 today by an exception, as read from the code, and
  `gnomish status` exits 0. This change gives the empty usage report and exit 0. The other
  way is to keep exit 1, which needs a throw written on purpose for a shape that is not at
  fault. The owner confirms the alteration before task 5.2 starts.
