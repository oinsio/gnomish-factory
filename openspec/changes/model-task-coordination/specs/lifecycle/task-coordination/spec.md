# Spec Delta: lifecycle/task-coordination

## Purpose

How the factory reads the coordination record of a task in the tracker: the thread of a task and
the rules read from it, the tenure of a claim and the one book of tenures a process holds, and
the answer to whether a ready task may be taken now.

## ADDED Requirements

### Requirement: The thread of a task is the one source of its coordination facts
The thread of a task SHALL be one value: its markers in posting order, the state labels that index them, and the replies of humans between them. Every coordination fact the factory reads about a task SHALL be an answer of that value: the claim, the boundaries, the abort count, the returned and finished facts, the held fact, the park reason, the shape and the logical state.
**Implements**: FR1, G1 of model-task-coordination

#### Scenario: Two reads of one thread agree on every fact
- **WHEN** the same thread is read through `fetchTask` and through the listing that contains its task
- **THEN** both reads report the same holder, the same abort count, the same boundaries and the same shape

#### Scenario: Generated threads never split the readers
- **WHEN** threads are generated over arbitrary marker sequences and label sets and each is read through every read operation of the port
- **THEN** no generated thread yields two different answers to one question

### Requirement: A thread is read in posting order
Every rule over a thread SHALL order its markers by the posting order of the tracker. No rule SHALL order markers by a time that a writer stamped into a marker.
**Implements**: FR2, NFR-R1 of model-task-coordination
**Notes**: A marker's own time is the writer's clock. It is shown to humans and used for the backoff deadline, and it decides no order.

#### Scenario: A claim stamped by a fast clock does not outlive its park
- **WHEN** instance A claimed a task with a clock five minutes ahead and parked it, a human returned it, and instance B claimed it one minute later by a correct clock
- **THEN** every read names B as the holder

#### Scenario: A marker stamped in the past keeps its place
- **WHEN** an abort marker carries a time earlier than the claim marker posted before it
- **THEN** the abort still ends the tenure of that claim

### Requirement: The live claim is the lowest claim epoch after the last boundary
The live claim of a thread SHALL be the claim marker with the lowest claim epoch among the claim markers posted after the last boundary marker. A thread with no live claim and a claim marker left on it SHALL have a dead claim that names the last claim marker's instance. A thread with no claim marker SHALL have no claim.
**Implements**: FR3 of model-task-coordination
**Notes**: The boundary markers are abort, park, finish and stale claim removed.

#### Scenario: The loser of a claim race left its marker behind
- **WHEN** two claim markers follow the last boundary, because the losing instance died before it removed its own
- **THEN** every read names the instance of the lower claim epoch as the holder, and the claim race itself answers the same winner

#### Scenario: A claim before the last boundary is a dead claim
- **WHEN** the only claim marker on a thread precedes an abort marker
- **THEN** the claim of the thread is dead and names that claim's instance

#### Scenario: A thread without a claim marker has no claim
- **WHEN** a thread carries no claim marker
- **THEN** the claim of the thread is none

#### Scenario: Progress does not disturb claim-holder resolution
- **WHEN** a thread reads claim by A, then progress
- **THEN** the live claim is still A's, because a progress marker is no boundary

### Requirement: The abort count of a thread has one rule
The abort count of a thread SHALL be the number of abort markers posted after its latest progress marker, and the number of all its abort markers when it has none. The count SHALL NOT depend on which instance wrote an abort or a claim, nor on which operation reads the thread.
**Implements**: FR4, G3 of model-task-coordination

#### Scenario: Feed reader resets on progress
- **WHEN** a thread reads claim, abort, progress, abort and the ready listing reports its abort facts
- **THEN** the reported count is one

#### Scenario: fetchTask reader resets on progress
- **WHEN** the same thread is read through `fetchTask`
- **THEN** the reported count is one

#### Scenario: Aborts of two instances with no progress count together
- **WHEN** a thread reads claim by A, abort by A, claim by B, and B reads the task through `fetchTask` while it holds the claim
- **THEN** the reported count is one, and after B's own abort every read reports two

#### Scenario: A park does not reset the count
- **WHEN** a thread reads two aborts, a park, a claim after the human's return, and one more abort, with no progress marker
- **THEN** the reported count is three

### Requirement: The boundaries of a thread are read by one rule
The tenure boundary of a thread SHALL be the kind of its last boundary marker, whatever claim markers follow it. The open boundary of a thread SHALL be that same kind when no claim marker follows it, and none otherwise.
**Implements**: FR1 of model-task-coordination
**Notes**: The tenure boundary is what a receipt probe reads. The open boundary is what the classification reads.

#### Scenario: A claim closes the open boundary and keeps the tenure boundary
- **WHEN** a thread reads claim, park, claim
- **THEN** its tenure boundary is park and it has no open boundary

#### Scenario: An index repair marker is no boundary
- **WHEN** a thread reads claim, finish, index repair
- **THEN** its tenure boundary and its open boundary are both finish

### Requirement: The returned, finished and held facts are read by one rule
A thread SHALL be returned when it carries a park marker or a stale-claim-removed marker, and finished when it carries a finish marker. A thread SHALL be held by the condition of its latest held marker, unless a claim marker follows that marker or a later marker names a tenure newer than the one the held marker was written under.
**Implements**: FR1 of model-task-coordination

#### Scenario: A parked and later finished thread is both
- **WHEN** a thread carries a park marker and a later finish marker
- **THEN** it is returned and it is finished

#### Scenario: A removed claim still clears the held fact
- **WHEN** a held marker is followed by a stale-claim-removed marker that names a newer tenure, and the claim marker of that tenure is gone
- **THEN** the thread is held by nothing

#### Scenario: The removal of the held tenure keeps the held fact
- **WHEN** a held marker is followed by a stale-claim-removed marker that names the tenure the held marker was written under
- **THEN** the thread is still held by the condition of the marker

### Requirement: Replies are collected by position after the last acknowledgement
The replies a thread owes to the factory SHALL be the replies of humans posted after its last acknowledgement marker, in posting order, and all its replies when it has none.
**Implements**: FR1, FR2 of model-task-coordination

#### Scenario: A reply stamped before the acknowledgement but posted after it is collected
- **WHEN** a reply posted after the last acknowledgement marker carries an earlier time than that marker
- **THEN** the reply is collected

### Requirement: A thread classifies once for every reader
A thread SHALL classify into exactly one tracker shape by one function over its labels, its claim and its open boundary. The board, the take, the reaper and the sandbox sweep SHALL read that classification and SHALL hold none of their own.
**Implements**: FR5 of model-task-coordination
**Notes**: The ten shapes and their recovery owners are those of "Total tracker-shape classification with one recovery owner" in `lifecycle/claim-heartbeat`.

#### Scenario: The board and the reaper name one shape for a lagging index
- **WHEN** a task wears the working label and its thread reads claim, park
- **THEN** the reaper classifies it as index lagging behind the park, and the board shows the same shape for it

#### Scenario: A ready task with a live claim is not in the queue
- **WHEN** a task wears the ready label and its thread carries a live claim
- **THEN** every reader classifies it as an abandoned claim whose recovery owner is the reaper

#### Scenario: A ready task with a park in its history is returned
- **WHEN** a task wears the ready label, carries no live claim, and its thread is returned or finished
- **THEN** every reader classifies it as returned, and its recovery owner is the queue

### Requirement: The logical state of a task is one projection of its thread
The logical state of a task SHALL be one projection of its thread: gone when the task is closed, and otherwise working, awaiting a human, finished or ready by its labels, in that order of precedence. A working state SHALL name the instance of the thread's claim, and an awaiting state the reason of its latest park marker. A read SHALL NOT fail because a thread lacks a marker that its labels imply.
**Implements**: FR6 of model-task-coordination

#### Scenario: A needs-human label without a park marker is parked with no reason
- **WHEN** a human set the needs-human label on a task whose thread carries no park marker
- **THEN** the task is listed as awaiting a human with no recorded reason, and the listing of every other task is complete

#### Scenario: A working label without a claim names no holder
- **WHEN** a task wears the working label and its thread has no claim
- **THEN** the task is working with no holder named, and no reader is given an invented name

### Requirement: The thread of a closed task carries its closure reason
The thread of a task that is closed SHALL carry the reason the tracker gave for the closure, when it gave one, as text the core does not interpret. The logical state of such a task SHALL be gone with that reason. The thread of a task the tracker does not hold SHALL be gone with no reason.
**Implements**: FR20 of model-task-coordination
**Notes**: On GitHub the reason is the `state_reason` of the issue. This keeps the scenario "A closed issue is a revocation carrying its state reason" of `tracker/github-tracker` true.

#### Scenario: A task closed by a human is gone with the tracker's reason
- **WHEN** a human closes a task the factory is working and the tracker names a reason for the closure
- **THEN** the logical state read from the thread is gone with that reason, and the stop note of the revoked run names it

#### Scenario: A task the tracker does not hold is gone with no reason
- **WHEN** the thread of a task that the tracker does not hold is read
- **THEN** the logical state is gone, with no closure reason

### Requirement: State writes follow one transition table
Every write that changes the state of a task SHALL take the labels that follow it from one table: a claim leads to working, an abort and a stale-claim removal lead to ready, a park leads to needs-human, and a finish leads to delivered. The index repair SHALL bring the labels to what the open boundary implies by that same table, and to ready when a working task has no claim and no open boundary.
**Implements**: FR7 of model-task-coordination

#### Scenario: Each boundary marker implies its labels
- **WHEN** a claimed task is aborted, parked, finished, or has its stale claim removed
- **THEN** its labels after the write are ready, needs-human, delivered and ready

#### Scenario: A repair completes the transition the marker began
- **WHEN** a task wears the working label and its open boundary is a finish
- **THEN** the index repair moves the labels to delivered, and no path runs the finished task again

#### Scenario: A marker that is no boundary moves no label
- **WHEN** a progress, acknowledgement, note, held or index repair marker is written
- **THEN** the labels of the task are as they were

#### Scenario: Only a task in the queue can be claimed
- **WHEN** the table is asked for a claim of a thread whose shape is parked, finished, claimed, revoked or one of the window shapes
- **THEN** it answers that no claim is possible from that shape

### Requirement: An unreadable marker is left out of the thread
A marker that cannot be read SHALL be left out of the thread with one warning, and the read of its task and of any listing SHALL complete.
**Implements**: FR10 of model-task-coordination

#### Scenario: A park marker with an unknown reason word does not fail the listing
- **WHEN** a thread carries a park marker whose reason is a word this version does not know
- **THEN** the marker is left out with a warning, the task is listed as awaiting a human with no recorded reason, and every other task is listed

### Requirement: A tenure is one value held in one book
A tenure SHALL be one value: the task, the instance and the claim epoch the tracker issued. One book SHALL hold the tenures of a process, keyed by the task. The heartbeat, the claim-loss record, the sandbox sweep, the stamp of a box and the shutdown of the daemon SHALL read tenures from that book or carry the value it gave, and none SHALL keep a map of tasks to epochs.
**Implements**: FR11, G4 of model-task-coordination

#### Scenario: The shutdown stops the tenure the book holds
- **WHEN** the daemon is told to stop while a slot holds a task
- **THEN** the stop is recorded under the tenure the book holds for that task, and no second source is asked

#### Scenario: A late answer about a former tenure leaves the present one alone
- **WHEN** a beat made for a former tenure of a task reports the claim gone after the same process claimed the task again
- **THEN** the present tenure stays in the book, stays beaten and is not marked lost

#### Scenario: A second map of tasks to epochs fails the build
- **WHEN** a class outside the book declares a collection that maps a task to a claim epoch
- **THEN** the build fails and names the class

### Requirement: Still ours is asked of the thread with the tenure
The claim on a task SHALL be still ours only when the live claim of its thread carries the instance and the claim epoch of the tenure. The check at a round boundary, the guard of a final write and the acceptance of a beat SHALL ask this one question.
**Implements**: FR12, NFR-R2 of model-task-coordination
**Notes**: The feed still never claims a task that occupies a slot of its own instance ("Scheduler runs N slots over the existing take cycle" of `serve/factory-serve`), so one process holds no two tenures of a task today. This requirement is the second line behind that rule and does not rely on it.

#### Scenario: A former tenure of the same process does not pass the guard
- **WHEN** the guard is asked with a former tenure of an instance, and the live claim of the thread carries a newer claim epoch of the same instance
- **THEN** the guard answers that the claim is lost, and nothing is written under the former tenure

#### Scenario: The holder of the live claim passes the guard
- **WHEN** the live claim of a thread carries the instance and the claim epoch of the asking tenure
- **THEN** the guard answers that the claim is still ours

### Requirement: The owner of a box and a tenure are mapped in one place
The owner stamped on a box and a tenure SHALL be converted in one place, in both directions: a tenure gives the owner its boxes are stamped with, and an owner with a claim epoch gives, for a task, the tenure it names. An owner without a claim epoch SHALL name no tenure.
**Implements**: FR13 of model-task-coordination

#### Scenario: A box of a live tenure is this process's own
- **WHEN** the sweep reads a box whose stamp names this instance and the claim epoch of a tenure the book holds for the box's task
- **THEN** the owner maps to that tenure, and the verdict is "held by a live tenure"

#### Scenario: A box of a manual run names no tenure
- **WHEN** the sweep reads a box whose stamp names an instance and no claim epoch
- **THEN** the owner maps to no tenure

### Requirement: Work intake gives one answer with its reason
For each ready task the factory SHALL give one answer to "may this task be taken now": admitted as returned, admitted as fresh, or refused with exactly one reason. The reasons SHALL be checked in this order: not in the queue, in backoff until a time, finished, held by a condition in force, over the WIP limit.
**Implements**: FR16, G5 of model-task-coordination
**Notes**: "Not in the queue" is a ready-labelled task whose shape has another recovery owner than the queue. A held task and a returned task are admitted without regard to the WIP limit, as before.

#### Scenario: A task with several reasons is refused for the first
- **WHEN** a ready task is finished and inside its backoff
- **THEN** it is refused as in backoff, with the time the backoff ends

#### Scenario: A ready task that still carries a live claim is refused
- **WHEN** a ready-labelled task carries a live claim
- **THEN** it is refused as not in the queue, and the feed makes no claim attempt on it

#### Scenario: A fresh task over the WIP limit is refused and a returned one is admitted
- **WHEN** the open-front count is at the WIP limit and the queue holds a fresh task and a returned task
- **THEN** the fresh task is refused as over the WIP limit and the returned task is admitted

### Requirement: The feed and the board read the same intake answer
The feed of `serve`, `take` without a ref and the board SHALL take the intake answer from one function. A selection with no admitted task SHALL carry the answer of every task, and no caller SHALL run a check again to learn why nothing was admitted.
**Implements**: FR17 of model-task-coordination

#### Scenario: The board prints the reason the feed acts on
- **WHEN** the feed selects nothing from a queue and the board reads the same queue with the same inputs at the same instant
- **THEN** the reason the board prints for each task is the reason the feed's selection carries for it

#### Scenario: An empty selection explains itself
- **WHEN** every ready task is inside its backoff
- **THEN** the selection is empty, it says that every task is in backoff, and the line of `take` and the idle state of `serve` are both built from it

### Requirement: A backoff delay cannot overflow
The delay of a backoff SHALL be the base doubled once for each count after the first, and never more than the cap. For any count the delay SHALL be between zero and the cap, and its computation SHALL NOT fail.
**Implements**: FR18 of model-task-coordination

#### Scenario: A count far past the cap gives the cap
- **WHEN** the delay is asked for the counts 57, 58, 63, 64 and the largest integer
- **THEN** each answer is the cap, and none fails

#### Scenario: Small counts double
- **WHEN** the delay is asked for the counts 0, 1, 2 and 3 with a base of two minutes
- **THEN** the answers are zero, two, four and eight minutes
