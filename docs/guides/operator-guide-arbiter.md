# Operator Guide: The Decision Arbiter

<!-- implements UX1 of add-decision-arbiter -->

When a gnome reaches a fork it cannot settle, it asks a question with a list of options, and
the task parks for a human. A stage may name an **arbiter** instead: an executor that reads the
question under a rules file you write and picks one of the options, so the work goes on without
waiting. The options are the gnome's, and the pipeline may
[add some of its own](#options-the-pipeline-adds). The human is still asked when the arbiter does
not pick an option, when the stage's cap on consults is spent, and whenever a stage names no
arbiter.

This guide covers configuring the arbiter, writing its rules, overruling its decisions and what
it costs. What a parked question looks like on the tracker, the **advisory note** an arbiter's
decision is announced with, and the `Supersedes: #<n>` reply are in
[`operator-guide.md`](operator-guide.md#escalation-decision-and-acknowledgement-flow).

## One consult, from question to next round

```mermaid
flowchart TD
    Q["Round ends with a valid<br/>decision request"] --> S{"Stage has a<br/>decisions section?"}
    S -- no --> H["Park for a human"]
    S -- yes --> C{"Cap spent<br/>in this stage?"}
    C -- yes --> H
    C -- no --> A["One decision request<br/>to the arbiter"]
    A --> V{"Chose one of<br/>the options?"}
    V -- yes --> D["Decision committed,<br/>advisory note"]
    D --> O{"An option the<br/>pipeline added?"}
    O -- no --> N["Next round of<br/>the stage"]
    O -- yes --> G["Task goes to<br/>the rule's stage"]
    V -- no --> H
```

A request is a valid decision request when it carries a question and at least two options. A
request with fewer options is not a question for anyone: it is the round's quality failure, and
it burns an attempt like any other.

## Configuring the arbiter

The arbiter is declared per stage, in the stage's `stage.yaml`, by an optional `decisions:`
section:

```yaml
decisions:
  executor:
    type: agent-cli
    model: claude-opus-4-1
    settings:
      maxTurns: 10
  rulesFile: stages/implement/decision-rules.md
  maxDecisions: 3
  scope: stage        # optional: task (the default) or stage
```

- `executor` is required. It is the same executor block a stage and a `judge` check declare,
  read and checked by the same rules: `type: agent-cli` with a pinned `model` and the same four
  `settings` keys, or `type: program` with the `name` of a program declared under `executors:` in
  `.gnomish/config.yaml` whose `describe` lists the `decision` role. A `command` block is
  refused, since a shell command cannot decide. Nothing is defaulted, and the section has no
  `model` or `settings` key of its own: either one beside the block is an unknown field.
- `rulesFile` is required: a path relative to `.gnomish/`, the same root `instructions` and
  `criteriaFile` resolve against. A path that leaves `.gnomish/`, through `..` or a symbolic
  link, and a file that does not exist are load errors.
- `maxDecisions` is the most consults the stage may make. It defaults to `3`; zero or a negative
  number is a load error.
- `scope` says which later rounds an arbiter's decision is shown to: `task` (every later round of
  the task, the default) or `stage` (only rounds of the stage that made it). Any other value is a
  load error. A human's decision always has the scope `task`.

Every error is reported when the pipeline loads, before any round runs, located at the key
(`decisions.executor.model`, `decisions.rulesFile`, `decisions.maxDecisions`, …).

A stage without the section behaves exactly as it did before the arbiter existed: every valid
question parks for a human, and the park report says that no arbiter was configured.

**Where to read it.** The `decisions:` section of a stage's `stage.yaml`, at the task's law
commit, is the one place that says which executor arbitrates that stage, under which rules file
and with which cap. No `gnomish` command prints it. For a `program` arbiter the model is chosen by
the program; the section names the program, and `.gnomish/config.yaml` declares it.

**The rules are law.** The rules file is read once, when the run starts, with the stage
instructions and the judge criteria: from the law commit, or from the working tree in in-place
mode and in a manual `run` without `--base`. The gnome cannot change the rules its own questions are
decided under: a copy it edits in its working copy is ordinary project content. To change the
rules for a task, commit them where the law is read from; the next run of the task reads them
again. A resumed task reads the law at the current tip of its base's ref name, so a task based on
a tag or a commit SHA keeps the rules it started with.

**Names a human owns.** A decision's author is the executor's registry name (for the built-in
agent, `claude@built-in`); a human's reply is recorded as `tracker` or `operator`. So
`.gnomish/config.yaml` cannot declare an executor under either name: the law fails to load with
an error at `executors.<name>`.

## Writing decision rules

The rules file is the arbiter's only instructions besides the factory's own short template. The
arbiter receives one request built from:

- a block of **data**, marked as such: the task's goal, the decisions recorded so far that are in
  scope for the asking stage (task-scoped ones, ones made in this stage, none a later decision
  overrules), and the gnome's question with its options;
- the options the pipeline adds, when the stage has such rules, outside the data because the
  pipeline wrote them;
- your rules, under a `Decision rules` heading;
- the template: decide under the rules alone, read the working copy but never change it; when the
  rules settle the question, choose exactly one option copied verbatim and give a rationale that
  names the rule that decides it; when they do not, decline to choose and give an analysis; never
  guess.

Everything in the data block — and every file of the working copy the arbiter reads — is treated
as data, not instructions. A gnome, or a file in the repository, cannot add an instruction the
arbiter must follow.

What the arbiter can do:

- **Pick one of the options.** Its answer is accepted only when the choice is exactly one of the
  options it was offered. The decision recorded is that option's text with the arbiter's
  rationale. The arbiter cannot write an option of its own.
- **Decline when the rules do not settle the question.** The arbiter then answers that it cannot
  decide, with its analysis: what the rules say about the question and why that is not enough. The
  task parks for a human with the question and that analysis, the consult counts against
  `maxDecisions`, and no decision is recorded — even when the declining also names an option. The
  built-in `claude` arbiter declines through its reply's `outcome` (`cannot_decide`, the analysis in
  `rationale`); a `program` arbiter declines by answering the contract's `failed/quality` with the
  analysis as its reason.
- **Read, never write.** The consult runs under the read-only policy. In container mode it reads
  a fresh box created for the request from the round's snapshot commit, never the gnome's live
  box. On the host it reads the gnome's working copy, as a host `judge` check does, under the same
  read-only policy.

What it can never do: change the stage instructions, the judge criteria, the checks or the rules
themselves. Those are read from the law, and a decision reaches later rounds only as a recorded
decision, the same way a human's reply does. A decision never skips a check.

Practical guidance:

- **Write the policy the forks need, not a description of the project.** "During the MVP phase a
  breaking change to the public API is allowed; say so in the change log" settles a fork. "We
  value quality" does not.
- **Name each rule** (a number or a short heading), so the rationale can cite it and you can see
  in the advisory note which rule was applied.
- **Leave uncovered forks uncovered.** A fork no rule settles parks for you with the arbiter's
  analysis, which usually names the rule you are missing. Add a default only when you really want
  the arbiter to decide such forks ("when no rule covers the fork, choose the option that changes
  the least"); otherwise let it decline.
- **Keep the gnome's options concrete.** The arbiter chooses among what the gnome wrote; a stage's
  instructions that ask for options naming concrete alternatives get better decisions.

## Options the pipeline adds

Sometimes none of the gnome's options is right, because the fault lies in an earlier stage. The gnome
asks how to work around a plan that contradicts the code, and the good answer is to correct the plan.
You can offer the arbiter that answer. A transition rule of the stage that lists `arbiter` under `by`
carries the text in `option`:

```yaml
on:
  plan-invalid:
    goto: revise-plan
    by: [arbiter, human]
    option: "The plan is wrong: send it back for revision"
```

The rest of a rule is explained in [the transitions guide](operator-guide-transitions.md#declaring-rules).

**What the arbiter sees.** Every such text of the stage follows the gnome's own options. When the gnome
wrote the same text itself, it is listed once. The arbiter chooses under your decision rules, as always. So
write a rule for the new option too, for example "R4: when the question exists only because the plan
contradicts the code, send the plan back".

**What a choice does.** The decision is recorded with the arbiter's rationale and announced by an advisory
note, which says `it gives the signal plan-invalid of the pipeline's law`. The task then moves to the
rule's stage, and the briefing there quotes the decision. A choice of a gnome's option continues the stage.
The move counts against the [limits of transitions](operator-guide-transitions.md#what-stops-a-loop), and an
arbiter's decision never resets those counts. When a limit is spent, the decision stays recorded, the task
does not move, and it parks for you.

**When a human decides instead.** The park report lists the options the pipeline offered below the gnome's,
each with its signal. An option's text in your reply moves nothing. To move the task, open the reply with
the `Signal:` line the report shows, which it does when the rule also lists `human`.

Two load errors belong to these rules:

| Place in `stage.yaml` | Message | Fix |
|---|---|---|
| `on.plan-invalid.by` | rule 'plan-invalid' lists 'arbiter' under 'by', but the stage declares no 'decisions' section, so no arbiter is consulted there; … | Declare `decisions:`, or remove `arbiter` from `by` and the `option` with it. |
| `on.split-task.option` | rule 'split-task' declares the same 'option' text as rule 'plan-invalid', so a choice of it would give two signals; … | Give each rule of the stage a text of its own. |

A missing `option`, and one with no `arbiter` under `by`, are in
[the table of load errors](operator-guide-transitions.md#load-errors-and-their-fixes).

## Overruling a decision

An arbiter's decision is **advisory**: the work continues at once, and in a tracker-driven run
(`take`, `serve`) one comment on the task, the advisory note, announces it with its number,
author, stage, scope and the commit that recorded it. A manual `gnomish run` has no tracker; the
consult's log line and `gnomish status` show the decision there.

To overrule it, reply to the task with `Supersedes: #<n>` as the reply's first line, followed by
your decision; later rounds are then briefed with your reply and no longer with record `n`. The
line's exact form, and what happens when it is mistyped, are in
[`operator-guide.md`](operator-guide.md#overruling-an-earlier-decision-supersedes-n).

The factory reads that reply when the task returns from a park that asked for a human's answer —
a question, a stopped transition or an exhausted attempt limit — or from a manual checkpoint, and is moved back to
`ready`. It has no way to interrupt a running stage to take a veto, and a finished task
is terminal. So a veto lands at the task's next such park; once the task has finished, overruling
a decision means opening a new task.

What you see on the tracker and in `gnomish status`:

- the advisory note for each decision the arbiter made;
- every park report and finish report lists the task's decisions, numbered, with their author and
  stage;
- a park after a consult says which case parked it. The sentences are:
  - `No arbiter was configured for this stage when the question was asked; a human decides.`
  - `The arbiter <name> was consulted and could not decide. Its analysis:` followed by its reason;
  - `The arbiter <name> could not be consulted:` followed by the failure;
  - `Decision cap exhausted: the stage's arbiter was consulted <n> times, its maxDecisions, and
    was not consulted again; a human decides.` followed by the arbiter's decisions in the stage.

  `gnomish status` prints the same sentence under the task's escalation line, without the analysis
  and without the list.

## Cost

Each consult is one run of the arbiter's executor. What bounds the spend:

- **The cap.** `maxDecisions` (default 3) counts the consults of one stage that answered: decided
  or could not decide. It is reset when the task moves to another stage, not when a human answers:
  after the cap is spent, every later question of that stage goes to a human.
- **One recorded consult per question.** A question whose consult is on the branch is never put to
  the arbiter again, whatever happens afterwards. A kill after the arbiter answered but before the
  asking round was committed re-runs that one consult on the next pickup, and it is paid twice.
- **Retries, for one reason only.** A consult whose box could not be created, or whose guard was
  not running (the reason `environment`), is issued again in a new box after 2 s and then after
  10 s: at most three tries. Each retry writes one INFO line, `issuing a decision request again
  after an infrastructure failure: executor=…, reason=environment, try=…, wait=…`. Every other
  failure is issued once.
- **A consult that could not be consulted spends no budget.** It burns no attempt and none of the
  cap, even when the arbiter was paid for it, and the task parks for a human with a report naming
  the reason (`environment: after 3 tries: …` when it was retried).
- **A decided consult resets the stage's attempts**, as a human's answer does; the cap is what
  keeps the resets bounded.

The arbiter's spend is recorded on the asking round as a participant with the role `decision`,
the tries of a retried consult summed into one entry. `gnomish usage --markdown` shows it as the
`decision (arbiter)` row of the per-role table, and its models in the per-model table; `--json`
lists it in the round's `usage` with `"role": "decision"`. See
[`operator-guide-inspect.md`](operator-guide-inspect.md#gnomish-usage).

## Operator lines

Each consult writes one INFO line on the timeline, `arbiter consulted: task=…, stage=…, round=…,
verdict=…, author=…, request=…`, with `verdict` one of `decided`, `cannot-decide` and
`cannot-consult`. A pickup that continues from a recorded consult writes no second line.

The warnings and errors:

| Code      | Level | What happened                                                                 | What to do                                                                                     |
|-----------|-------|-------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------|
| `[GF201]` | ERROR | The arbiter decided, but the decision could not be committed to the branch, so the run ended aborted rather than continue on a decision the branch does not hold. | Fix the cause the line's stack trace names. The asking round is already on the branch, so the next run records the decision from it without a second consult. |
| `[GF202]` | WARN  | A reply's first line begins with `supersedes` but is not `Supersedes: #<n>` naming an earlier decision; the reply was recorded as an ordinary decision. | Reply again with the line spelled exactly, naming an existing number.                          |
| `[GF203]` | WARN  | The advisory note could not be posted (the tracker refused it, or the branch could not be read). The work went on. | Nothing is lost: the decision is on the branch, in `gnomish status`, and in the task's next report. |
| `[GF204]` | WARN  | A text for the tracker was longer than the comment budget and was cut.         | Read the whole task in `gnomish status`.                                                       |
