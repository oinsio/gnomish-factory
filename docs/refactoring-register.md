# Refactoring register

The record of refactoring owed: places where a review found a sign of unclear code whose fix
was larger than the change under review. The rule that governs it is
`.claude/rules/code-clarity.md`: the five signs, when a finding becomes an entry here, who
meets an entry and when it leaves. This file holds only the entries.

It lives under `docs/`, not beside the rule, because it is a record of the code and changes
with it. The fix stage of a change adds the entries its audit found. The change that removes
a sign deletes the entry in the same change.

## How to read an entry

```
### <change-name> O<N>: <short title>

- Found: <YYYY-MM-DD>, by the audit of `<change-name>`.
- Sign: the number and name of the sign.
- Evidence: every location that shows it, as `file:line`.
- Cost: what the next change in this area pays while it stays.
- Direction: the shape that removes the sign.
- Pickup: the condition under which a change takes it up.
```

The heading names the change whose audit found the entry and the item's number in that
audit's report, so an entry can be traced to its report in the branch history.

## Entries

### model-task-run-aggregate O1: "This write is an outcome's, and maybe an abort's" is worked out again at each step of a lifecycle write

- Found: 2026-12-21, by the audit of `model-task-run-aggregate` (at `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/GitObjectsTaskRepository.java:179`).
- Sign: 1, a fact inferred again.
- Evidence: "an outcome": `LifecycleWrite.java:172` (`command instanceof RunCommand.End`), `GitObjectsTaskRepository.java:179` (the same test), `GitTaskRepository.java:163` and `GitObjectsTaskRepository.java:197` (the null state of `Land`). "an abort": `GitObjectsTaskRepository.java:201`, `LifecycleRange.java:86` and `TaskLifecycleCommitWriter.java:194` (each `event == TaskLifecycleEvent.ABORTED`). The change added the first four; the last two stood before it.
- Cost: A new kind of write, such as an event that lands `task.json` alone or a second outcome that may close a refused range, needs an edit at each of the seven places in four types. A missed place closes the range by the wrong rule or lands the wrong files, with a green build.
- Direction: The kind of write (clears an outcome, records an outcome, records an abort) becomes one value that the lifecycle write derives from the command once. `LifecycleRange`, the tree edits of each medium and `TaskLifecycleCommitWriter.build` take that value and switch over it with no `default`.
- Pickup: The change that adds a `RunCommand` variant or a `TaskLifecycleEvent`, or that meets NG8 of this proposal (a third medium, or a durable step added to a lifecycle write).

### model-task-run-aggregate O2: The take order, the loaded branch and its state travel together through the resume routes

- Found: 2026-12-21, by the audit of `model-task-run-aggregate` (at `application/src/main/java/com/github/oinsio/gnomish/app/TakeLoadedBranchRoutes.java:112`).
- Sign: 2, a group that travels.
- Evidence: `(TakeOrder order, B branch, TaskState finalState)` at `TakeLoadedBranchRoutes.java:112` (`deliverOwedPark`), `:140` (`finishUncleaned`), `:158` (`resumeParked`), `:181` (`resumeAtGate`); `TakeDecisionResume.java:75` (`resume`), `:113` (`resumeReturned`), `:137` (`ackAndResume`); `ResumeMechanics.java:73` (`resumeWithoutDecision`). The change added the first three; five stood before it.
- Cost: The state is read from the branch (`branch.recorded().stateOrStart(...)`, `TakeLoadedBranchRoutes.java:72`) and then passed beside it, so nothing holds "this branch with the state it records". Each new fact of a loaded take widens eight signatures, two of them on the `ResumeMechanics` port with its two implementations.
- Direction: The loaded branch carries the state it records, or the task run that `ResumedBranch.run` builds from it, so the routes and `TakeDecisionResume` take `(order, branch)`. This changes the `ResumeMechanics` port and the signatures D8 records.
- Pickup: The change that adds a parameter to one of these signatures or a method to `ResumeMechanics`, or that takes up NG2 of this proposal.

### model-task-run-aggregate O3: A null outcome of `TaskRun` means "no outcome is recorded"

- Found: 2026-12-21, by the audit of `model-task-run-aggregate` (at `domain/src/main/java/com/github/oinsio/gnomish/domain/engine/TaskRun.java:43`).
- Sign: 3, a null that carries a case.
- Evidence: The declaration at `TaskRun.java:43` (`@Nullable RecordedOutcome outcome`). The branches: `TaskRun.java:113`, `:177`, `:187` (`case null`), `:204` (`outcome != null`); `LifecycleRefusal.java:50-53` (`recorded == null`); `LifecycleWrite.java:148-149` (`Objects.requireNonNull(land.before().outcome())`); `TaskJsonMapper.java:118` (`outcome == null ? null : …`).
- Cost: A switch over `outcome()` that leaves out `case null` compiles and throws at run time for every run in progress. The next state of a run, such as a signal that awaits its transition in `add-signal-transitions`, has to be told apart from "none" by a second nullable or by a comment.
- Direction: "No outcome recorded" becomes a named case of what a run records, either a variant beside the four of `RecordedOutcome` or an `Optional` at the accessor, so that every reader's switch is exhaustive without `case null`. This revises D17, which gives the component as `@Nullable`, and D8, which moved `RecordedOutcome` "unchanged in shape".
- Pickup: The change that adds a recorded outcome kind, or an engine step that must read the recorded outcome (the pickup condition of NG2).

### add-signal-transitions O1: The take order, the loaded branch and its state gained two more signatures

- Found: 2026-12-30, by the audit of `add-signal-transitions` (at `application/src/main/java/com/github/oinsio/gnomish/app/TakeCheckpointReturn.java:72`).
- Sign: 2, a group that travels. This is the group of register entry "model-task-run-aggregate O2".
- Evidence: `(TakeOrder order, B branch, TaskState finalState)` at `TakeCheckpointReturn.java:72` (`resumeWithReply`, new) and `TakeDecisionResume.java:124-125` (`reparkRestatingQuestion`, added or widened by this change), beside the eight the entry lists, now at `ResumeMechanics.java:73`, `TakeDecisionResume.java:74`, `:111`, `:137`, `TakeLoadedBranchRoutes.java:116`, `:144`, `:162`, `:194`.
- Cost: Ten signatures now pass the state beside the branch that records it. NG10 kept `resumeAtGate` unchanged by putting the reply's route in a new class, which carries the same group.
- Direction: As the entry says: the loaded branch carries the state it records, so the routes take `(order, branch)`. This changes the `ResumeMechanics` port. The entry's Evidence gains the two locations and its line numbers are refreshed.
- Pickup: The change that adds a parameter to one of these ten signatures or a method to `ResumeMechanics`, or that takes up NG2 of `model-task-run-aggregate`.
