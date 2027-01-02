# Operator Guide: Moving a Task Between Stages by a Signal

<!-- implements FR1, FR2, FR3, FR4, FR7, FR8, FR10, FR11, FR14, FR15, FR16, UX1, UX2, UX4 of add-signal-transitions -->

A stage that passes hands the task to the next stage. Sometimes that is wrong. A review finds a defect that the
implementation stage has to fix, or the implementation shows that the plan cannot work. For such cases a stage
declares **transition rules**. A rule says: when this stage ends with this signal, send the task to that stage.
A signal is only a name. The stage that gives it never says where the task goes, because the pipeline decides
that.

This guide covers how to declare rules and side stages, what stops a loop, how you give a signal yourself, and
what you see. The terms are defined in the [glossary](../glossary.md). The reasons behind the design are in
[ADR 0024](../adr/0024-stage-transitions-by-signal.md).

## An example pipeline

```mermaid
flowchart LR
    plan["plan"] --> implement["implement"]
    implement --> review["review"]
    review --> finish(["end"])
    review -->|"needs-revision"| implement
    implement -->|"plan-invalid"| revise["revise-plan (side stage)"]
    revise --> implement
```

An arrow with no label is an exit, which a pass with no signal takes. An arrow with a label is a rule. In
`.gnomish/pipeline.yaml` the main line stands under `stages` and the side stage under `side`:

```yaml
stages:
  - plan
  - implement
  - review
side:
  - revise-plan
```

The stage `plan` is an ordinary stage with the output `plan`. The three other manifests are:

```yaml
# .gnomish/stages/implement/stage.yaml
purpose: turn the plan into code
inputs:
  - {kind: internal, producerOutputId: plan}
  - {kind: internal, producerOutputId: revised-plan, optional: true}   # absent on the first visit
outputs: [{id: implementation}]
executor: {type: agent-cli, model: claude-opus-4-1}
instructions: stages/implement/instructions.md
verify: [{type: command, command: ./gradlew check}]
decisions:                  # the arbiter, needed because a rule lists it
  executor: {type: agent-cli, model: claude-opus-4-1}
  rulesFile: stages/implement/decision-rules.md
on:
  plan-invalid:
    goto: revise-plan
    by: [stage, arbiter, human]
    limit: 2
    option: "The plan is wrong: send it back for revision"
advancement: auto
---
# .gnomish/stages/review/stage.yaml
purpose: review the implementation against the plan
inputs:
  - {kind: internal, producerOutputId: plan}
  - {kind: internal, producerOutputId: implementation}
executor: {type: agent-cli, model: claude-opus-4-1}
instructions: stages/review/instructions.md
verify: [{type: command, command: test -f review.md}]
on:
  needs-revision: {goto: implement, by: [stage, human]}
advancement: auto
---
# .gnomish/stages/revise-plan/stage.yaml
purpose: correct the plan where the implementation could not follow it
inputs: [{kind: internal, producerOutputId: plan}]
outputs: [{id: revised-plan}]
executor: {type: agent-cli, model: claude-opus-4-1}
instructions: stages/revise-plan/instructions.md
verify: [{type: command, command: test -f plan.md}]
exit: implement
advancement: auto
```

## Declaring rules

A rule is an entry of `on:` in the stage's manifest. Its key is the signal's name.

| Key | Meaning |
|---|---|
| `goto` | The stage the task goes to. It may be any declared stage: an earlier one, a later one, a side stage or the stage itself. |
| `by` | Who may give the signal: `stage`, `arbiter`, `human`, at least one of them. |
| `limit` | How often the rule may fire before a human has to look. When it is absent, `autonomy.transitionRuleLimit` applies. |
| `option` | The text offered to the arbiter. It is required when `by` lists `arbiter` and refused otherwise. |

- **The stage** gives a signal at the end of a round. An agent and a program can, and a stage of type `command`
  cannot. The factory tells the agent which names it may give. The signal counts only when every check of the
  stage passes. A failed round is run again as always, and its signal is ignored. A name the stage has no rule
  for makes the answer malformed.
- **The arbiter** gives a signal by choosing an option of a rule. See
  [the arbiter guide](operator-guide-arbiter.md#options-the-pipeline-adds).
- **A human** gives a signal by a line in a reply. See [below](#giving-a-signal-yourself).

**Side stages.** A stage under `side` is off the main line. A task enters it by a rule, or by the exit of
another side stage. The pass of a main-line stage never leads to it. Its manifest must say where a pass with no
signal leads: `exit: <stage>`, or `exit: end` for the end of the pipeline. A main-line stage declares no `exit`.

**Inputs.** The factory checks that a required input has a producer on every path to its stage. An input that
only a later visit has is marked `optional: true`, as `revised-plan` is above.

## Load errors and their fixes

All of these but one are found when the pipeline loads, before a task is touched. An error prints as
`<file>: <place>: <message>`. An error in one file can hide errors in the graph, so load again after a fix.
[`gnomish doctor`](operator-guide.md#checking-a-setup-gnomish-doctor) reports them without starting a task. A
place under `side` is in `pipeline.yaml`, one under `autonomy` in the file the row names, and every other in the
stage's `stage.yaml`. The names in the table are examples, and "…" stands for the rest of a message that says
how to fix it.

| Place | Message | Fix |
|---|---|---|
| `side[x]` | stage 'x' is listed under both 'stages' and 'side'; list it under one of them | Remove one entry. |
| `side[x]` | duplicate side stage name 'x' declared 2 times; stage names must be unique | Remove the repeat. |
| `side[x]` | side stage 'x' has no manifest; expected stages/x/stage.yaml | Write the manifest, or remove the entry. |
| `side[x]` | side stage 'x' is reached by no path from the start of the pipeline: … | Add a rule with `goto: x` to a stage the task can reach, or remove `x`. |
| `autonomy.transitionRuleLimit`, `autonomy.transitionTaskLimit` in `config.yaml` | non-positive transition rule limit 0; the resolved limit must be at least 1 ("task limit" for the second key) | Set 1 or more, or remove the key. |
| The same two keys in a `stage.yaml` | 'transitionRuleLimit' is a config.yaml key; a stage declares a rule's own 'limit' under 'on' | Move the key to `config.yaml`, or use `limit`. |
| `stages/x` | dangling stage directory 'x' is in neither 'stages' nor 'side' of pipeline.yaml; … | List the stage, or delete the directory. |
| `exit` | main-line stage 'x' declares an exit; … | Remove `exit`, or move the stage to `side`. |
| `exit` | side stage 'x' declares no exit; declare 'exit: \<stage>' or 'exit: end' | Add the key. |
| `exit` | the exit of side stage 'x' names 'y', which is in neither 'stages' nor 'side' of pipeline.yaml; … | Correct the name, or declare `y`. |
| `exit` | stages 'x', 'y' have no path to the end of the pipeline: … | Give one of them an exit or a rule that leads out. |
| `exit` | stages 'x' -> 'y' -> 'x' form a cycle of exits with no transition rule on it, … | Give one of them an exit that leaves the cycle. A loop must pass a rule, because only rules are counted. |
| `on.S` | 'S' is not a signal name; a signal name consists of lowercase letters, digits and hyphens, begins with a letter or a digit and is at most 64 characters long | Rename the signal. |
| `on.s` | signal 's' declares no rule; declare 'goto' and 'by' | Add both keys. |
| `on.s.goto` | missing required field 'goto' | Name the target stage. |
| `on.s.goto` | the rule for signal 's' of stage 'x' goes to 'y', which is in neither 'stages' nor 'side' of pipeline.yaml; … | Correct the name, or declare `y`. |
| `on.s.by` | rule 's' lists no source under 'by'; allowed sources are stage, arbiter, human | List at least one source. |
| `on.s.by[0]` | rule 's' lists unknown source 'gnome'; allowed sources are stage, arbiter, human | Correct the word. |
| `on.s.by` | rule 's' lists 'stage' under 'by', but executor type 'command' resolves to the built-in executor 'command', which gives no signal; … | Change the executor, or remove `stage` from `by`. |
| `on.s.by` | executor 'p' does not declare the capability 'signals', which rule 's' of stage 'x' needs because its 'by' lists 'stage'; … | Use a program that gives signals, or remove `stage` from `by`. This one appears when a run starts, because the program has to be asked. |
| `on.s.limit` | non-positive transition rule limit 0; the resolved limit must be at least 1 | Set 1 or more, or remove the key. |
| `on.s.option` | rule 's' lists 'arbiter' under 'by' and declares no 'option'; … | Write the text, or remove `arbiter`. |
| `on.s.option` | rule 's' declares 'option' but does not list 'arbiter' under 'by'; … | Remove `option`, or add `arbiter`. |
| `inputs[i]` | required internal input 'i' of stage 'x' has no producer on the path 'a' -> 'x': only stage 'b' produces it; … | Mark the input `optional: true`, or add a producer on that path. |

Two more errors concern a rule for the arbiter. They are in
[the arbiter guide](operator-guide-arbiter.md#options-the-pipeline-adds). A misspelt key inside a rule is
reported as `unknown field '<key>'`.

## What stops a loop

A review can send the work back again and again. Three things stop it, and each parks the task for you. The
counts start at zero for a new task and are kept on the task branch.

- **The rule limit.** One rule may fire this many times. It is the rule's own `limit`, else
  `autonomy.transitionRuleLimit` of `.gnomish/config.yaml`, else 5.
- **The task limit.** All rules of the task together may fire this many times. It is
  `autonomy.transitionTaskLimit` of the same file, else 15. It catches two loops that take turns.
- **No progress.** One rule fired three times in a row, and each time the round reported the same defect at
  level `error`. Firings of other rules in between do not break the series. A firing without that defect does,
  and so does one the arbiter or a human gave. The three is fixed.

An act of a human sets the counts to zero: a reply, a return of an escalated task or an approval. An arbiter's
decision does not, and neither does the return of an aborted task, which the factory may make itself. The
lifetime total is never reset, and no limit uses it.

The report of a stop names the rule, the reason and every transition since you last acted:

```text
Transition stopped: no progress, the rule fired 3 times in a row with the same blocking finding.
Rule: stage build, signal again
Repeated findings:
  - load may answer null (src/Foo.java:12)
  - the changelog is not updated
Transitions since the last human act:
  - visit 2: stage build, signal again, by stage
  - visit 4: stage build, signal again, by stage
A reply may name one of these signals on its first line:
Signal: again
Signal: rework
```

The firing that was stopped is not in the list, because it moved nothing. For a limit the first line reads
`Transition stopped: the rule limit (5) is reached.` or `Transition stopped: the task limit (15) is reached.`,
and no findings are listed.

This park needs a reply. A task moved back without one is parked again with the same report. You can:

- reply in your own words, and the stage runs again with your decision and with fresh counts;
- open the reply with one of the listed `Signal:` lines, and the task goes to that rule's stage;
- raise the limit in the pipeline, when the loop was doing useful work, and then reply.

### Findings and their names

A review gives findings with its signal. The round at the target stage reads them in its briefing, under "Why
this stage runs". Later rounds there read them too, until the task leaves the stage.

The factory recognises a finding in a later round by three things: its rule identifier, its file and its symbol.
The wording and the line do not count, because both change between rounds. So **list the rule identifiers a
reviewer may use in the instructions of the review stage**, for example `null-safety` or `missing-test`, and say
that one kind of defect always gets the same one. When the identifiers drift, the stop for no progress never
comes, and only the limits end the loop. A finding with no rule identifier takes no part in it.

## Giving a signal yourself

Reply to a parked task, or use `gnomish run --resume=<task> --decision="…"`. The first line that is not blank
reads exactly so, and the rest is your decision:

```text
Signal: needs-revision
The second finding matters most. Leave the public API as it is.
```

It works when a rule of the task's stage has this signal and lists `human` under `by`. The report of a question,
a stopped transition or a checkpoint lists the lines you may use. A first line that begins with the word
`signal` in any letter case and is not such a line is a mistake, and the factory says so:

| Where the task waits | With a mistyped line | Log line |
|---|---|---|
| Parked at a stage | The reply is recorded as an ordinary decision, and the stage runs again. | `[GF227]` |
| At a manual checkpoint | Nothing is recorded, and the checkpoint stays closed until you reply again. | `[GF228]` |

**At a manual checkpoint** the signal of the round waits with its findings. Your approval follows it. With no
waiting signal, the approval takes the exit. A reply that opens with another signal replaces the waiting one,
and its findings are dropped, because your text is now the reason. The whole flow is in
[Manual checkpoints](operator-guide.md#manual-checkpoints-awaiting-approval).

## What you see

`gnomish status` shows how the current visit was opened, the counts against their limits, the waiting signal and
the stage an approval leads to. The lines are explained in
[the inspect guide](operator-guide-inspect.md#gnomish-status). Three more appear when something is wrong:

- A count whose rule was removed ends with `(rule gone from the law)`.
- A waiting signal whose rule was removed ends with
  `its rule is gone from the law, so an approval leads to no stage`.
- A stop reads `Last escalation: transition stopped: stage review, signal needs-revision, rule limit 5`. After
  no progress, each defect follows on a line `repeated finding: …`.

In the log, a transition is the INFO line
`transition taken: task=…, stage=…, signal=…, source=…, target=…, visit=…`. A stop is the warning
`[GF226] transition refused: …, limit=…, value=…`, where `limit` is `rule`, `task` or `no-progress`.

In the files on the task branch these fields carry the same facts. A field with nothing to say is left out:

| File | Field | What it holds |
|---|---|---|
| `state.json` | `visit.reason` | The rule (`stage`, `signal`) and the `source` that sent the task to this stage. |
| `state.json` | `visit.decision` | The number of the decision that gave the signal, when the arbiter or a human gave it. |
| `state.json` | `visit.findings` | The findings a round gave with the signal. |
| `state.json` | `transitions` | The counts `perRule` and `task`, the total `lifetime`, and in `sinceHumanAct` the visits they count. |
| `state.json` | `pendingSignal` | The signal that waits at a checkpoint: `signal`, `source`, `findings`. |
| `state.json` | `refusedTransition` | The signal that was stopped: `stage`, `signal`, `source`, `findings`. |
| `task.json` | an escalation of type `transitionStopped` | The `rule`, the `reason`, the `limit`, the `transitions` and the repeated `findings`. |

## When the pipeline changes under a task

You may remove a rule, or its source, while a task relies on it. The factory then guesses nothing. It runs no
stage and parks the task with a report that names the rule. What to do depends on where the task is:

- **At a manual checkpoint** put the rule back and approve again, or reply with another `Signal:` line the
  report lists. A plain approval cannot open it.
- **At a stage the signal sent it to** put the rule back, or return the task as it is. Your return says that the
  stage is to run, so it runs.

A rule that still exists with another target is followed to the new target. When `gnomish run` parks a task this
way it exits 10, and [its guide](operator-guide-run.md) describes the resume.

**A known difference.** `take` and `serve` run a returned task under the stages, rules and limits of the
repository's default branch, even when the task is based on another branch. `gnomish run --resume` uses the
pipeline in the clone's working tree. `gnomish status` reads the task's own base branch, so it may show other
limits and another target. Until this is fixed, keep `.gnomish/` the same on every branch you base tasks on.
