# Operator Guide: Inspecting Tasks (`gnomish status` / `gnomish usage`)

This guide is the reference for the two read-only subcommands that report on a
task from its git branch: `gnomish status` (current state) and `gnomish usage`
(resource/cost usage). Both work without a tracker, reading directly from the
branch the same way `gnomish run --resume` does — via `git show`/git history
only, never a worktree checkout or a local branch creation (the one exception is
a narrow fetch fallback, described below). Neither ever mutates the clone.

The other read surfaces are elsewhere: `gnomish board` (a Kanban view over the
tracker) is covered in [`operator-guide.md`](operator-guide.md), and
`gnomish dashboard` (a self-contained HTML page) in
[`operator-guide-dashboard.md`](operator-guide-dashboard.md).

Unlike `run`, `--dir=<path>` has **no default** for either subcommand — omitting
it is a usage error (exit code 2). The path must be a registered clone (see
[`operator-guide.md` → *Setting up a project*](operator-guide.md#setting-up-a-project));
a symlink to one resolves to it, and an unregistered path exits 2 with the
`gnomish project add` line to paste.

## `gnomish status`

```bash
gnomish status --dir=<clone-dir> [<task>] [--json]
```

- **List mode** (`<task>` omitted): prints a table over all `gnomish/*` branches, local and remote-tracking alike, deduplicated per task (the local tip wins when both exist). The listing fetches nothing per branch, so a task held only as a remote-tracking ref, whose register no fetch has brought into this clone yet, lists as `Unregistered` — its outcome column says the branch was fetched without its factory register and that `gnomish status <task>` fetches it — until a single-task `status` or any other command touching the task fetches the register. A local branch without its register lists the same way, but the factory's branch lookup fetches nothing for a local branch, so a `status` does not change it (see [A finished task whose branch cleanup was cut short](operator-guide.md#a-finished-task-whose-branch-cleanup-was-cut-short)).

  | Column   | Meaning                                                    |
  |----------|------------------------------------------------------------|
  | task     | task id (the branch name for a branch with no readable id) |
  | shape    | the branch's classified shape, and for a readable branch the state of its run (see below) |
  | stage    | current pipeline stage                                     |
  | attempts | attempts recorded so far                                   |
  | outcome  | last recorded outcome, or the diagnosis of a bad branch    |

  Every `gnomish/*` branch produces exactly one row whatever state it is in — a
  delivered branch whose cleanup commit stripped `.gnomish-task/`, a freshly
  created one with no round yet, an in-flight one, a parked one, and a branch
  whose files cannot be read. One unreadable branch degrades to its own
  diagnostic row naming its shape; it never fails the listing of the others.
  A branch whose refs git refused to read has no shape to name. Its row shows `Unread` in the
  `shape` column, the branch name as the task, no stage, `0` attempts, and "could not be read"
  with git's own reason as the outcome. The exit code is the one a `Corrupt` row gives.

  A readable branch shows the state of its run in the `shape` column: `Created`, `InProgress`,
  `Answered`, `AwaitingApproval`, `Parked`, `Aborted` or `CompletedUncleaned`. `Parked` is a task
  that waits for a human to return it. `Aborted` is a task whose last pickup failed, and the
  factory retries it itself.

- **Single-task mode** (`<task>` given): reads `.gnomish-task/` straight off `gnomish/<task>` via `git show` — no worktree is materialized, no checkout happens, no local branch is created. If no local branch exists, `status` fetches exactly `gnomish/<task>` and its register together (`git clone` does not copy the register); a remote-tracking ref is used only when that fetch does not deliver, and a branch read that way without its register reports `Unregistered` with the same diagnosis as in list mode, naming `gnomish status <task>` as the step that fetches the register, and exits with code 7, as every shape that refuses inspection does (below). A branch still `Unregistered` after that fetch means origin delivered no register for the task, could not be reached, or answered while the fetch still failed. `status` says which when git reported it: inspect it before you return the task to the ready state. A local branch is read as it is, with no fetch. Text and `--json` output are two renders of one StatusReport (`"version": 1`), built from the state recorded at the commit the task's factory register (`refs/gnomish-factory/<task>`) names — the factory's latest commit of the task, never a commit the gnome added on top — so a running task shows its last recorded round, not what it is doing right now — plus the task's worktree path if one currently exists. This is the only status path: `gnomish run` reads no input and has no in-process status command (see [`operator-guide-run.md`](operator-guide-run.md)).
- **Totals in the text render**: the text names the task's totals on one line, in the words and figures of the canonical task summary's `task:` part (see [`operator-guide-observability.md` → *The task summary line*](operator-guide-observability.md#the-task-summary-line)), followed by the cost — `Totals: rounds=<N>, tokens={<model>=<input>/<output>/<cache write>/<cache read>, …}; cost $<priced>` when the cost is complete, `…; cost at least $<priced>; cost incomplete: <N> tokens unpriced` (or `usage not reported`) when it is a lower bound. Models are listed in model-id order with exact figures; a task with no reported tokens reads `tokens=unreported`, never zeros. `--json` carries the same figures as `totals.rounds`, `totals.cost.complete` and `totals.cost.unpricedTokens`.

- **Transitions, pending signal and the law they are read against**: a task that was sent to a stage
  by a signal shows how often, and against which limits. A task parked at a gate shows the signal it
  waits with and the stage an approval leads to.

  ```
  Visit: 5 (opened signalled by review/needs-revision, signal from the stage)
  Law at 446cbbaa7f7f528d563e720bec16f2488fe960fc
  Transitions since the last human act:
    review/needs-revision: 2 of 5
    task: 2 of 15
    lifetime: 2
  Pending signal: changes-needed (from the stage); an approval leads to implement
  ```

  When a human returns the task at that stage, or a decision is recorded there, the next visit was not
  opened by the signal, but the signal is still why the task stands at the stage. The line then reads,
  for example, `Visit: 6 (opened resumed; stage entered by review/needs-revision, signal from the
  stage)`. In `--json` the fields `rule` and `source` of `currentStage.visit` stay beside the
  `opening`. They are gone once the task leaves the stage.

  The counts and the pending signal come from the task branch. The limits, and the stage an approval
  leads to, come from the pipeline law at the tip of the base ref the task is pinned to, as your clone
  holds it. The `Law at` line names that commit. It stands above the transitions and the pending
  signal, and it is printed only when at least one of them is. `status` does not fetch the base ref
  for it, so a law that moved at origin is not seen until you fetch.

  For a task whose base is not the default branch, the limits and the approval's stage shown here may
  differ from those the next run applies. The reason is in
  [the transitions guide](operator-guide-transitions.md#when-the-pipeline-changes-under-a-task).

  When the law cannot be read, the same line says why, for example `Law not read: the pipeline does not
  load at <commit>: 2 problems, the first: …`. The other reasons are a base ref your clone does not
  hold and a law git could not read. The counts stay and each limit reads `(limit unknown)`, the
  pending signal stays and the stage it leads to is unknown, and the exit code does not change. `--json`
  carries the same facts, with the law in a section of its own, `law`, before `transitions` and
  `pendingSignal`. The summary a running command prints is read against the law of that run, so it has
  no law line. List mode reads no law.

- **Every shape renders**: the branch's shape is classified before anything is read from it, so `status` reports a delivered branch as delivered and a freshly created one as pending instead of failing on state files that shape does not have. For those branches the output is the shape itself:

  ```
  Task: PROJ-1
  Shape: Delivered
  ```

- **A branch that refuses inspection**: the four quarantine shapes — `Corrupt`, `UnsupportedVersion`, `Unknown`, `Unregistered` — print a `Diagnosis:` line and exit with code 7. For `Corrupt` and `UnsupportedVersion` it names the offending file and the observed versus expected content (for `UnsupportedVersion`, the observed and supported versions). `Unknown` also covers a branch whose top is not a descendant of the commit its register names; the diagnosis names both commits. A branch carrying task files with no register at all is `Unregistered`, not `Unknown`: its diagnosis names the missing register and the branch tip. No stack trace, and nothing in the clone is mutated. Example:

  ```
  Task: PROJ-1
  Shape: UnsupportedVersion
  Diagnosis: task.json declaring version 1 where this factory supports 2
  ```

  Exit code 7 means "the branch is there but this factory cannot read it" — distinct from code 6 ("no such branch") and code 1 (the tool itself broke).

- **Task not found**: if no `gnomish/<task>` branch exists — typically because its PR was already squash-merged and the branch deleted, see [Merging a gnome's task branch](operator-guide-run.md#merging-a-gnomes-task-branch) — `status` prints `task not found: <task>` and exits with code 6. This is a normal, expected outcome of a task's lifecycle, not an error to investigate.

## `gnomish usage`

```bash
gnomish usage --dir=<clone-dir> <task> [--json | --markdown]
```

Unlike `status`, `<task>` is mandatory here — there is no list mode.

`usage` reconstructs per-stage/per-round resource usage by walking the git history of `.gnomish-task/state.json` on the task branch, chronologically from oldest to newest, up to the commit the task's factory register names (a `state.json` the gnome committed above it is not a round, and a branch with no register reports no rounds) — not by parsing commit messages. A commit counts as a "round record" when its `state.json` shows a new attempt (the attempts list grew, or the pipeline position advanced to a new stage visit); salvage, `task.json`, and cleanup commits are naturally skipped since they don't add a new attempt record. `usage` only makes sense in git mode — a `--mode=in-place` run has no branch or history to reconstruct from.

**Text output** (default) is a stage/round table — each round's tokens summed over its participants and models, and the executor's wall time — followed by the `Totals:` line of the walked rounds, in the form the text of `gnomish status` prints (above).

**Markdown output** (`--markdown`) is the usage report. The factory posts the same text itself, in the task's finish comment in the tracker when the task is delivered (see below), so a project needs no stage of its own for it; a project that also wants the report somewhere else, on a pull request for instance, posts the output of this command there. `--json` and `--markdown` are mutually exclusive. The report, under the heading `## Factory usage`, holds:

1. two lines a human reads without the tables: the time elapsed since the first round started (time parked for a human included) with the summed agent time and checks time, then the rounds, the tokens and the cost — `Elapsed from the first round: 1 h 2 min 5 s, time parked for a human included; agent time 41 min 10 s, checks time 6 min 2 s.` and `Rounds 27, tokens 141.2M, cost $38.40.`;
2. a per-stage table (rounds, agent time, checks time, tokens, cost) with a total row;
3. a per-role table (`transform (gnome)`, `verdict (judge)`, `decision (arbiter)`, `effect` — the labels in brackets are only how the report shows the roles) and a per-model table, each with input, output, cache write, cache read and their total, inside one collapsed block (`Tokens per role and per model`);
4. a source line naming how many rounds recorded on the task branch the figures were folded from, and that the fold was checked against the task's recorded totals.

The figures are compact: a figure of 1000 and above is rounded half up to one decimal with a unit (`1.0k`, `141.2M`), and a duration is spelled in hours, minutes and seconds, a unit of zero left out (`1 h 2 min`, `59 s`). The exact figures stay in `--json`. Every token and cost figure comes from the same usage fold as `totals`, so the stage rows, the role rows and the model rows each add up to the snapshot. A cost that is not complete is printed as a lower bound: `at least $<priced>; cost incomplete: <N> tokens unpriced`, or `at least $<priced>; cost incomplete: usage not reported` when a round reported no usage at all. A task with no recorded round prints the heading and `No rounds are recorded on the task branch.` If the walked rounds fold to other totals than the task records, the command renders no report and exits with an error naming both sets of figures.

**The usage in the tracker.** Only the finish report, posted when the task is delivered, carries usage; the checkpoint report and the escalation report carry none. The finish comment holds the parts above, with one difference: its elapsed time ends where the last recorded round ends (that round's start plus its agent and checks time), not at the clock, so a finish posted again by a later pickup states the same times. When the comment would exceed the tracker's comment budget, the role and model tables are left out first, then the stage table, each replaced by a line naming `gnomish usage` as the place to read the full usage, and only then is the round listing shortened; the two lines of totals are always kept. When the history cannot be read, or its rounds fold to other totals than the task records, the comment carries the heading and one line `Usage unavailable — <reason>` instead, and is still posted.

**JSON output** (`--json`) exposes full granularity under its own `"version": 1` mini-contract — a separate schema from the `status` StatusReport, not reused:

```json
{
  "version": 1,
  "taskId": "<string>",
  "rows": [
    {
      "stage": "<name>",
      "round": 1,
      "result": "<string>",
      "startedAt": "<ISO-8601 UTC>",
      "checks": [ "..." ],
      "usage": [
        {
          "role": "transform",
          "executor": "<name>",
          "provenance": "reported",
          "wallMillis": 0,
          "byTool": [ "..." ],
          "byModel": {
            "<model>": { "input": 0, "output": 0, "cacheCreation": 0, "cacheRead": 0, "costUsd": 0.0 }
          }
        },
        { "role": "verdict", "executor": "<name>", "vote": 0, "provenance": "absent", "byTool": [], "byModel": {} }
      ]
    }
  ],
  "totals": {
    "byRole": {
      "<role>": { "<model>": { "input": 0, "output": 0, "cacheCreation": 0, "cacheRead": 0 } }
    },
    "cost": { "priced": 0.0, "unpricedTokens": {}, "complete": true },
    "rounds": 1,
    "through": "<round token>"
  }
}
```

Each row's `usage` lists one participant entry per executor invocation of the round: the stage's executor as a `transform` entry, then each judge vote as its own `verdict` entry with its `vote` index. `vote` appears on a `verdict` entry only and `wallMillis` only when known; an entry with provenance `absent` reported nothing and carries an empty `byModel` — unknown, never zero; `costUsd` appears only where the executor priced the model. `state.json` and `status --json` spell the entries the same way.

`totals` is the usage snapshot — the one usage fold over every walked round, every participant included: tokens by role and model (never priced there), the cost as a lower bound (`priced` sums the costs the executors reported, `unpricedTokens` names per role and model the tokens reported without a cost, and `complete` is false whenever a token went unpriced or an entry reported nothing), `rounds` folded and `through`, the token of the last folded round (omitted when none had one). `state.json` and `status --json` carry the task's recorded snapshot in the same shape.

**Unreadable history**: a historical commit whose `state.json` cannot be read — an unsupported envelope version, a half-written or hand-edited document — is skipped with a WARN naming the commit, and the walk continues. The table and totals render from the readable commits; only the rounds that broken commit itself would have contributed are missing. A branch whose `task.json` has an unsupported version, such as a branch of release 0.1.0, has no walk at all: `usage` prints `task.json: unsupported version 1 (supported: 2)` and exits with code 1, because the walk reads the range of the task's history from that file.

**Task not found**: same as `status` — `usage` prints `task not found: <task>` and exits with code 6 when the branch is gone, which is normal after a squash-merged PR, not a bug.
