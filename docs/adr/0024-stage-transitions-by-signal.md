# ADR 0024: A pipeline moves a task between stages by a named signal

Status: accepted (2026-12-18). Introduced by `model-task-run-aggregate` (design D14), which is the
first change to cite it. Extended 2026-12-28 by `add-signal-transitions` (its design D1, D2, D6 and
D8) with decisions 4 to 7: the form of a rule, its target, the limits, and the arbiter's options.
This ADR reverses NG5 of the archived `add-stage-engine`, which said that a review that demands
rework is a verify check of the producing stage and never moves the task backwards. It is recorded
here because a change's `design.md` archives with the change and governs nothing afterwards.

## Context

A pipeline is a list of stages that a task passes in order. A stage that passes hands the task to
the next stage, and nothing can send it back. So when a stage finds that earlier work is wrong, the
only exit it has is to park the task and ask a human.

This repository's own factory showed what that costs. On seven task branches the factory parked a
task 49 times. 32 of those parks were questions from the gnome. 27 of the 32 questions were caused
by a plan that the implementation stage could not follow. Each answer was a manual revision of the
plan on the task branch, and the median wait for an answer was 13 hours. The same limit shaped the
pipeline itself. A review cannot send its findings back to the stage that wrote the work, so a
separate "fix" stage follows every review, and nothing reviews the fix.

| Measure                                         | Count |
|-------------------------------------------------|-------|
| Task branches read                              | 7     |
| Parks for a human                               | 49    |
| Parks that were a question from the gnome       | 32    |
| Questions caused by a plan the stage could not follow | 27 |
| Median wait for the human answer                | 13 hours |

Before a pipeline may jump between stages, the code that moves a task has to be ready for it. The
rest of this section describes that code as it was before `model-task-run-aggregate`. An audit of it
on 2026-12-17 and 2026-12-18 found six decisions that each have several owners, or that are
inferred from the shape of the state instead of being recorded. Every component was
correct on its own and every spec was green, so nothing showed the scatter. A forward-only pipeline
hides it, because there the inferences happen to be true.

| # | Decision                                   | How the code decided it then                                                                  |
|---|--------------------------------------------|-----------------------------------------------------------------------------------------------|
| 1 | The next position after a pass             | `StageAttemptLoop` records `Advancement.positionAfter`, and `Engine.runStages` calls `Advancement.nextStage` again for its loop. `TaskState.advanceTo` accepts any position. |
| 2 | The start position of a task               | `stages().getFirst()` is spelled in eight production files.                                   |
| 3 | Whether a new stage visit began            | `TaskState.startOfStage()` infers it from "the last round is `PASSED`".                       |
| 4 | Whether a human decision opened the visit  | `BranchShapeClassifier` and `TrackerAdvisoryNote` both infer it from "no rounds are recorded and a decision exists". |
| 5 | When the attempt counter starts again      | `TaskState.resetAttempts()` has six callers in two modules.                                   |
| 6 | Whether the attempts are spent             | `EnginePreflight` and `StageAttemptLoop` each compare the attempts used with the limit.        |

Each of these breaks on the first jump. A task that a review sends back to the implementation
stage enters a stage that already has a passed round. The test for a new visit (row 3) then reads
the new visit as a closed one. A task that a signal sends back after an older human answer has no
rounds and holds a decision. The test for a visit a human opened (row 4) then calls the branch
answered. A rule for jumps built on this code would have to be written in seven places.

## Decision

1. **A pipeline is no longer forward-only.** A pipeline may declare transitions between its stages.
   A stage, the arbiter or a human gives a named signal, and the pipeline law says which stage the
   task goes to on that signal. No agent names a stage. An agent names a signal from a closed list
   that the factory renders from the frozen law, and the law names the target. Every transition is
   bounded by limits, and a pipeline whose declared transitions the factory can show to be broken
   is refused at load. A pipeline that declares no transition runs as before. The rules,
   the targets, the limits and the arbiter's part are decisions 4 to 7 below.
2. **The code that moves a task is put in order first, in a change of its own.**
   `model-task-run-aggregate` changes no behaviour an operator sees, except one correction of a
   branch shape. It removes the six causes:
   - one owner chooses the next position and the start position, and the run state has no method
     that accepts an arbitrary position;
   - every stage visit has a number the engine mints and a recorded opening, written in the commit
     that opens the visit, and each round names the visit it ran in;
   - the readers that inferred a visit from the shape of the state read the record instead;
   - the counter starts again only through transitions named after domain events;
   - one rule judges whether the attempts are spent.
3. **The order is two changes, and then the pipeline of this repository.**

   | Step | Change                     | What it does                                                        |
   |------|----------------------------|---------------------------------------------------------------------|
   | 1    | `model-task-run-aggregate` | Records the stage visit and gives each decision of the area one owner. |
   | 2    | `add-signal-transitions`   | Adds transition rules, signals, limits and load checks on that record. |
   | 3    | Operator work under `.gnomish/` | Reshapes this repository's pipeline: rules for the reviews, a side stage for plan revision, the arbiter's rules file. |

   The second change depends on the first, because its transitions open stage visits and its
   reports read them. The third step is done by the operator after the second change merges,
   because no stage may edit `.gnomish/`.
4. **The law declares rules, and agents name signals.** A stage manifest maps a signal's name to a
   transition rule: the target stage, the sources that may give the signal (the stage, the arbiter, a
   human), an optional limit, and for the arbiter an option text. The factory follows a signal only when
   the stage has a rule for it and the rule lists the source that gave it. So an instruction planted in
   the working copy can at worst give a signal the team declared, from a source the team allowed. A
   stage's signal also counts only when its round passes every check, so no signal skips verification.

   Signal names have one closed grammar: lowercase letters, digits and hyphens, at most 64 characters.
   Every source must be able to give every declared name. A person types it in a reply line, and an
   executor picks it from a closed list. A closed grammar can be widened later without breaking a
   pipeline, and a loose one cannot be narrowed.

   A rule that can never fire is refused at load for the same reason a dead end is. A rule for the stage
   needs an executor that can give a signal, and a rule for the arbiter needs an arbiter at that stage.
5. **A target may be any stage.** It may be an earlier stage, a later one, the stage itself or a **side
   stage**, which stands off the main line. A side stage is entered by a rule, or by the exit of another
   side stage. No pass of a main-line stage leads to it. It declares its own exit, and the exit of a
   main-line stage is the next stage of the list. The factory checks the structure of this graph and
   never its intent, because the team owns its process. It refuses only what it can show to be broken.
6. **Two limits bound the transitions, and a human act starts them again.** The state counts the
   transitions of each rule and of the whole task. The defaults are 5 for a rule and 15 for the task. The
   pipeline's configuration can change both, and a rule can carry its own limit. The rule limit stops one
   loop. The task limit stops several loops that take turns, which no rule limit sees. A transition over
   a limit is not taken, and the task parks for a human with a report that lists the transitions.

   A reply, a return of an escalated task and an approval set both counts to zero, because a human has
   looked. An arbiter's decision does not, or a loop through the arbiter would have no bound. The return
   of an aborted task does not either. The factory makes such returns itself, and the task branch does not
   record who made one. A lifetime total is kept for the operator and is never a limit.
7. **The arbiter is offered the law's options, and answers as before.** At a stage with rules for the
   arbiter, the option texts of those rules follow the gnome's own options. The arbiter still chooses one
   option from a list. A choice of a rule's option gives that rule's signal, and any other choice is an
   ordinary decision. Nothing but a listed option is ever recorded. The case the measurements show most
   often is covered: none of the gnome's options was right, because the plan was wrong.

   Each option text names one rule, so two equal texts at one stage are refused at load. When the gnome
   offers a text that a rule also offers, the choice gives the rule's signal.

The behaviour that follows from these decisions is specified by the capabilities
`pipeline/stage-transitions`, `pipeline/pipeline-config` and `pipeline/decision-arbiter`.

## Consequences

- A wrong plan found by the implementation stage can go back to plan revision without a human,
  when the pipeline declares that transition. The 13-hour wait is paid only when a limit is spent,
  when a rule keeps reporting the same defect, or when neither the gnome nor the law offers the
  arbiter a fitting option.
- A review can send its findings back to the stage that wrote the work, and the fixed work is
  reviewed again. The separate fix stage after every review is no longer needed.
- A task may enter one stage several times. A visit of a stage is therefore a recorded fact with an
  identity, and never a conclusion drawn from the round list.
- A pipeline author now designs a process with cycles. The factory follows it exactly, bounds every
  cycle, and refuses a process with an unreachable stage, a dead end or an unbounded loop.
- Step 1 alone has no visible benefit for an operator. Its value is that step 2 adds each rule in
  one place.

## Alternatives rejected

- **Keep the pipeline forward-only (alternative zero).** Every wrong plan stays a park for a human,
  at a median wait of 13 hours per question, and every review keeps a fix stage that nobody
  reviews.
- **Review as a verify check of the producing stage**, which NG5 of `add-stage-engine` chose. A
  verify check judges one stage's own output against fixed checks. It cannot carry a reviewer's
  findings back as the reason for another visit, and it cannot reach a stage earlier than the one
  it belongs to, such as plan revision.
- **Add transitions in one change, on the present code.** Each rule would be written in seven
  places that choose a position or restart a visit. The inference of an answered branch would
  misfire on the first jump, and every spec would stay green while it did.
- **Let an agent name the target stage.** A stage's output is text the gnome writes, so a planted
  instruction in the working copy could then move a task anywhere. A signal from a closed list,
  with the target in the law, keeps the route in the hands of the team that owns the pipeline.
- **Let a signal have any name.** Refusing only a blank name was considered. Two names that differ in
  letter case or in an inner space could then stand at one stage, and a person's typing mistake would
  give the other signal.
- **Allow backward transitions only.** It forbids the side stage for plan revision, which is the case
  that started this work, and every skip a team wants on purpose.
- **One budget of steps for the whole run.** It ends a loop too, but its report cannot say which loop
  ran away.
- **Reset the counts on every return of an aborted task.** The factory's own retries would then clear the
  limit, and a loop that also fails on infrastructure might never stop.
- **Let the arbiter name a signal directly.** One role would then have two answer vocabularies, and
  something other than a listed option could be recorded.
- **Treat a text that both the gnome and the law offer as undecided.** It parks the task for a human over
  a choice the law already settles.
