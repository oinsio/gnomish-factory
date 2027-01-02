# Spec Delta: pipeline/stage-transitions

## Purpose

Transitions between pipeline stages by named signal: who may give a signal, where the task goes on
it, how many times, what stops a loop, and what the stage it reaches is told.

## ADDED Requirements

### Requirement: A signal from a stage round moves the task by its rule
A stage round MAY end with one signal. When the round passes verification, the law holds a rule
for that stage and signal, and the rule allows the source `stage`, the engine SHALL move the task
to the rule's target stage in place of the stage's exit. A signal of a round that fails
verification SHALL be ignored.
**Implements**: FR5 of add-signal-transitions

#### Scenario: A passing round with a signal goes to the rule's target
- **WHEN** a round of `review` passes verification with the signal `needs-revision` and the law maps it to `implement`
- **THEN** the next stage run is `implement`, in a new visit

#### Scenario: A passing round with no signal takes the stage's exit
- **WHEN** a round of `review` passes verification with no signal
- **THEN** the next stage run is the exit of `review`

#### Scenario: A failed round's signal is ignored
- **WHEN** a round ends with the signal `needs-revision` and its verify chain fails
- **THEN** the round burns an attempt, the position stays at the stage, and no transition is counted

#### Scenario: A signal the law does not list for the stage is a malformed answer
- **WHEN** a round's answer names a signal that the stage's rules do not allow the source `stage` to give
- **THEN** the answer is refused as malformed and no transition is taken

### Requirement: A transition is one durable write
A transition SHALL be recorded in the commit that records its cause: the round commit for a
stage's signal, the decision commit for an arbiter's or a human's signal, the approval commit at a
gate. That commit SHALL carry the target position, the opened visit with `openedBy` `signalled`,
the rule, the source, and the raised counts together.
**Implements**: FR6, NFR-R1, NFR-R2 of add-signal-transitions

#### Scenario: The round commit of a signalled pass carries the transition
- **WHEN** a round passes with a signal whose rule holds
- **THEN** that round's commit records the target stage as the position, a visit opened `signalled` naming the rule and the source `stage`, and both counts raised by one

#### Scenario: A kill after the transition commit resumes at the target
- **WHEN** the factory is killed after that commit and another instance picks the task up
- **THEN** it runs the target stage and the counts are unchanged

#### Scenario: A second recovery pass changes nothing
- **WHEN** the recovery of that tip runs twice
- **THEN** the second pass writes no commit and the counts are unchanged

### Requirement: A stage's signal survives a kill on both media
A round's `signal` answer SHALL be read from the task branch by a resume, on a host and in a box
alike: the round's snapshot SHALL carry the answer file under the round's token, and an
interrupted verification SHALL honour the recorded signal with no second run of the stage's
executor.
**Implements**: FR5, NFR-R1 of add-signal-transitions

#### Scenario: A signalled host round killed before its round commit keeps the signal
- **WHEN** a host round answers with a signal, its snapshot lands, and the factory is killed before the round commit
- **THEN** the next pickup verifies that snapshot with no agent run and, on a pass, takes the signal's transition

#### Scenario: A signalled host round waits for a polled check
- **WHEN** a host round answers with a signal and a check of its verify chain answers pending
- **THEN** the pending commit lands on the round's snapshot, and when the check passes the transition is taken

#### Scenario: An ignore rule does not hide the answer file
- **WHEN** a round answers with a signal while an ignore rule of the project, of the round's own edits or of the operator covers the state directory
- **THEN** the round's snapshot carries the answer file, and a resume reads the signal

#### Scenario: An ignored stray file under the state directory is still a violation
- **WHEN** a round leaves a file under the state directory other than its own answer file, and an ignore rule covers it
- **THEN** the round's boundary reports a violation naming the path

#### Scenario: Another file under the state directory is still a violation on a host
- **WHEN** a host round changes a path under the state directory other than its own answer file
- **THEN** the round's boundary reports a violation naming the path

### Requirement: Limits bound the transitions of a task
The engine SHALL count signalled transitions per rule and for the task since the last human act,
and SHALL keep a lifetime total. A transition that would exceed its rule's limit or the task's
limit SHALL NOT be taken: the task SHALL park with a transition-stopped report naming the rule,
the limit and every transition since the last human act.
**Implements**: FR7, NFR-C1 of add-signal-transitions

#### Scenario: The sixth firing of a rule with the default limit parks the task
- **WHEN** a rule with no declared limit has fired five times since the last human act and fires again
- **THEN** the task parks with a transition-stopped report naming that rule and the limit 5, and the position stays at the stage

#### Scenario: The sixteenth transition of a task parks it
- **WHEN** fifteen transitions over several rules have been taken since the last human act and another rule fires for the first time
- **THEN** the task parks with a transition-stopped report naming the task limit 15

#### Scenario: A rule's own limit overrides the default
- **WHEN** a rule declares `limit: 2` and fires a third time
- **THEN** the task parks naming the limit 2

#### Scenario: The report lists the transitions
- **WHEN** a task parks on a spent limit after three transitions
- **THEN** the report lists three entries, each with its rule, its source and its visit number

### Requirement: A human act resets the working counts
A human reply, a return of an escalation with no reply and a gate approval SHALL set the per-rule
counts and the task count to zero. The lifetime total SHALL never be reset. An arbiter's decision
SHALL reset none of them. A return of an aborted task SHALL reset none of them, since it opens no
visit.
**Implements**: FR8 of add-signal-transitions

#### Scenario: A reply after a spent limit lets the rule fire again
- **WHEN** a task parked on a spent rule limit receives a human reply and the rule fires again
- **THEN** the transition is taken and the rule's count is 1

#### Scenario: The lifetime total survives the reset
- **WHEN** six transitions were taken before a human reply and one after it
- **THEN** the lifetime total is 7

#### Scenario: An arbiter's decision resets nothing
- **WHEN** an arbiter decides a question after two transitions of a rule
- **THEN** the rule's count is still 2

#### Scenario: A return of an aborted task resets nothing
- **WHEN** a task whose recorded outcome is aborted is returned with no reply after two transitions of a rule
- **THEN** the task continues in the same visit and the rule's count is still 2

### Requirement: A human reply names a signal
A reply whose first non-blank line, the whitespace around it dropped, is `Signal: <name>` SHALL
give that signal when the law holds a rule for the task's stage and that signal that allows the
source `human`. The reply SHALL be recorded as a decision, its body the whole reply. Any other
line that begins with `signal`, letter case ignored, SHALL give no signal and SHALL be reported
with one warning naming the task and the line.
**Implements**: FR10, NFR-S2 of add-signal-transitions

#### Scenario: A reply with a signal line moves a parked task
- **WHEN** a task parked at `implement` receives a reply whose first line is `Signal: plan-invalid` and the law maps it for `human` to `revise-plan`
- **THEN** the decision commit records the reply, a visit opened `signalled` with the source `human`, and the position `revise-plan`

#### Scenario: A mistyped signal at a park is an ordinary decision
- **WHEN** a parked task receives a reply whose first line is `signal:plan-invalid`
- **THEN** the reply is recorded as an ordinary decision, the task resumes at its stage, and one warning names the line

#### Scenario: A signal the law does not give to a human is not followed
- **WHEN** a reply's first line names a signal whose rule for that stage allows only `arbiter`
- **THEN** the reply is recorded as an ordinary decision and one warning names the line

### Requirement: A gate follows the pending signal and reads the reply
At a `manual` stage a passing round's signal SHALL be recorded as pending and the task SHALL stop
at the gate. An approval SHALL move the task by the pending signal's rule, or to the stage's exit
when none is pending. A reply at a gate SHALL be recorded as a decision; a first line
`Signal: <name>` SHALL route by that signal in place of the pending one. A mistyped signal line SHALL
approve nothing and leave no acknowledge.
**Implements**: FR11 of add-signal-transitions

#### Scenario: Approval follows the pending signal
- **WHEN** a `manual` stage passed with the signal `needs-revision` and the gate is approved with no reply
- **THEN** the approval commit records the rule's target as the position and a visit opened `signalled`

#### Scenario: Approval with no pending signal takes the exit
- **WHEN** a `manual` stage passed with no signal and the gate is approved
- **THEN** the approval commit records the stage's exit as the position

#### Scenario: A reply at a gate with a signal line routes the task
- **WHEN** a gate after `review-plan` receives a reply whose first line is `Signal: needs-revision`
- **THEN** the task goes to that rule's target and the reply is recorded as a decision

#### Scenario: A reply at a gate without a signal line is recorded and approves
- **WHEN** a gate is approved with a reply that carries no signal line
- **THEN** the reply is recorded as a decision and the task follows the pending signal or the exit

#### Scenario: A mistyped signal at a gate approves nothing
- **WHEN** a gate receives a reply whose first line is `Signal:needs-revision`
- **THEN** no commit is written, the task stays at the gate, and one warning names the line

#### Scenario: A mistyped signal returned through the tracker parks the gate again
- **WHEN** `take` claims a returned checkpoint whose last reply after the last ack begins `Signal:needs-revision`
- **THEN** no acknowledge is posted, no commit is written, no stage runs, and the task is parked again as `CHECKPOINT` with one warning naming the line

#### Scenario: A reply at a gate may overrule a decision
- **WHEN** a gate receives a reply whose first line is `Supersedes: #2`
- **THEN** the reply is recorded as a decision that supersedes record 2 and the task follows the pending signal or the exit

### Requirement: A stage entered by a signal is told why
The briefing of every round at a stage the task entered by a signal SHALL carry the signal, its
source, the stage it came from, the decision's text when the source is the arbiter or a human,
and the findings the signal carried, until the task leaves the stage. A visit opened by a return
or a decision at that stage SHALL keep the reason. The briefing SHALL carry what the visit record
holds, handed to it by the engine in the executor request.
**Implements**: FR12 of add-signal-transitions

#### Scenario: The author stage reads the review's findings
- **WHEN** `implement` is entered by `needs-revision` from `review` with two findings
- **THEN** the briefing of its first round names the signal, the stage `review`, the source `stage` and both findings

#### Scenario: A later round of the same visit still carries the reason
- **WHEN** the first round of that visit fails verification and a second round runs
- **THEN** the second round's briefing carries the same reason

#### Scenario: A visit a human's return opened keeps the reason
- **WHEN** the attempts of that visit run out, the task is parked and a human returns it with or without a reply
- **THEN** the briefing of the first round of the new visit names the signal, the stage `review`, the source `stage` and both findings

#### Scenario: A visit an arbiter's decision opened keeps the reason
- **WHEN** a round of that visit stops with a question and the arbiter chooses an option that is no rule's
- **THEN** the briefing of the next round carries the same reason beside the decision

#### Scenario: A stage reached by advancement after a signalled visit carries no reason
- **WHEN** `implement` passes and the task advances to the next stage
- **THEN** that stage's briefing carries no entry reason

#### Scenario: A visit opened otherwise carries no such section
- **WHEN** a stage is entered by an ordinary advancement
- **THEN** its briefing carries no entry reason

### Requirement: The entry reason names the decision that gave the signal
A visit opened by a signal an arbiter or a human gave SHALL record the number of the decision that
gave it, in the commit that records the decision. The briefing SHALL carry that decision's text,
whatever the decision's scope. When a later decision overrules it, the briefing SHALL name the
decision that overruled it in place of the text.
**Implements**: FR12 of add-signal-transitions

#### Scenario: A refused later decision with the same signal is not taken for the entry decision
- **WHEN** an arbiter's signal for a rule that leads back to its own stage is followed with rationale A, a later arbiter's decision gives the same signal with rationale B and the limit refuses it, and a human's reply opens the next visit
- **THEN** the briefing's entry reason carries rationale A and not rationale B

#### Scenario: A decision of stage scope reaches the stage it opened
- **WHEN** an arbiter's decision of scope `stage` taken at `review` gives a signal that sends the task to `implement`
- **THEN** the briefing of `implement` carries the decision's text in its entry reason

#### Scenario: An overruled entry decision is named and not printed
- **WHEN** a human's reply at the target stage overrules the decision that sent the task there
- **THEN** the entry reason of the next briefing names the overruling decision by its number and does not carry the overruled text

#### Scenario: A signal a stage gave names no decision
- **WHEN** a stage is entered by a signal whose source is `stage`
- **THEN** the visit records no decision number and the entry reason carries no decision text

### Requirement: Findings travel with a signal and carry a fingerprint
A signal MAY carry findings as a SARIF 2.1.0 document. For each result that names a rule, the
factory SHALL compute a fingerprint from the result's rule identifier (`ruleId`, else `rule.id`),
the artifact of its first location and the fully qualified name of that location's first logical
location, else its name. A result that names no rule, or a blank one, SHALL get no fingerprint.
**Implements**: FR13 of add-signal-transitions

#### Scenario: The same defect reported twice has one fingerprint
- **WHEN** two firings report a result with the same rule identifier, artifact and logical location and different messages and lines
- **THEN** both results carry the same fingerprint

#### Scenario: A result with no rule identifier has no fingerprint
- **WHEN** a result names no rule
- **THEN** it is recorded and briefed with no fingerprint

#### Scenario: Two symbols that share a short name have two fingerprints
- **WHEN** two results name the same rule and artifact and the fully qualified names `Foo.load` and `Bar.load`
- **THEN** they carry different fingerprints

#### Scenario: A rule named only in the rule object gets a fingerprint
- **WHEN** a result carries no `ruleId` and a `rule` object whose `id` is `missing-null-check`
- **THEN** it carries the fingerprint of a result whose `ruleId` is `missing-null-check` with the same artifact and symbol

#### Scenario: Texts that differ only in where one ends have two fingerprints
- **WHEN** one result names the rule `a` and the artifact `bc`, and another the rule `ab` and the artifact `c`, neither with a symbol
- **THEN** they carry different fingerprints

#### Scenario: Findings that are not valid SARIF refuse the answer
- **WHEN** a signal's findings are present and are not a valid SARIF document
- **THEN** the answer is refused as malformed and no transition is taken

### Requirement: The same finding three times parks the task
When a rule fires and one fingerprint has been carried at level `error` by each of that rule's
last three firings, this one included, the transition SHALL NOT be taken and the task SHALL park
with a transition-stopped report whose reason is no progress, naming those findings. When a
limit is spent at the same firing, the reason SHALL still be no progress.
**Implements**: FR14 of add-signal-transitions

#### Scenario: The third firing with the same blocking finding parks
- **WHEN** a rule fires for the third time in a row carrying a result with one fingerprint at level `error`
- **THEN** the task parks before the rule's limit is spent, and the report names that finding

#### Scenario: A finding that disappears for one firing does not park
- **WHEN** a fingerprint is carried by the first and the third of three firings and not by the second
- **THEN** the third transition is taken

#### Scenario: A warning-level finding does not park
- **WHEN** the same fingerprint is carried at level `warning` by three firings
- **THEN** the third transition is taken

#### Scenario: A fingerprint carried twice by one firing counts once
- **WHEN** a firing carries two results with one fingerprint, one at level `warning` and one at level `error`
- **THEN** the firing counts once for that fingerprint, as blocking

#### Scenario: A firing a decision gave breaks the series
- **WHEN** a rule fires twice with one fingerprint at level `error`, then by a decision of the arbiter, then again by the stage with that fingerprint
- **THEN** the last transition is taken

#### Scenario: No progress is named when a limit is spent too
- **WHEN** the third firing in a row with one fingerprint at level `error` is also the firing that exceeds the rule's limit
- **THEN** the task parks with the reason no progress, and the report names that finding

### Requirement: A recorded transition whose rule left the law parks the task
When the task's next step rests on a recorded signal whose rule the law bound to this pickup no
longer holds, the pickup SHALL park the task as a pipeline mismatch naming the stage and the
signal. The next step rests on the pending signal at a gate, and at a stage on the signal that
opened the visit and on a signal a limit refused. A rule is gone when the law has none for the
stage and the signal, or when its rule no longer allows the source that gave the signal.
**Implements**: FR15 of add-signal-transitions
**Notes**: `take` and `gnomish run --resume` park alike; the exit code of `run` is stated in `cli/manual-run` (design D25).

#### Scenario: A pending signal with no rule parks at approval
- **WHEN** a gate holds a pending signal and the law read at the approval has no rule for it
- **THEN** the approval writes nothing and the task parks as a pipeline mismatch naming the stage and the signal

#### Scenario: A reply's signal replaces a pending signal whose rule is gone
- **WHEN** a gate holds a pending signal whose rule is gone, and the reply's first line is `Signal: <name>` for a rule the law gives a human at that stage
- **THEN** the reply is recorded as a decision, the task moves to that rule's target, and no mismatch is raised

#### Scenario: A reply to the mismatch report of a gate is read
- **WHEN** a task parked as a pipeline mismatch at a gate whose pending signal lost its rule is returned through the tracker with a reply whose first line is `Signal: <name>` for a rule the law gives a human at that stage
- **THEN** the reply is recorded as a decision and acknowledged, and the task moves to that rule's target

#### Scenario: A misspelt signal line at a gate whose pending rule is gone parks as the mismatch
- **WHEN** a gate holds a pending signal whose rule is gone, and a task returned through the tracker carries a reply whose first line begins with the word `signal` and gives no signal a human may give at that stage
- **THEN** nothing is recorded or acknowledged, and the task parks as a pipeline mismatch whose report names the refused line, the stage, the signal and the `Signal:` lines of the stage

#### Scenario: A reply with no signal does not open a gate whose pending rule is gone
- **WHEN** a gate holds a pending signal whose rule is gone, and the reply carries no signal line
- **THEN** nothing is written, the reply is not acknowledged, and the task parks as a pipeline mismatch naming the stage and the signal

#### Scenario: A visit opened by a signal whose rule is gone parks at the stage
- **WHEN** a pickup finds the task at a stage whose visit a signal opened, and the law has no rule for that signal any more
- **THEN** no round runs and the task parks as a pipeline mismatch naming the stage the signal was given at and the signal

#### Scenario: A rule that no longer allows the source counts as gone
- **WHEN** a gate holds a pending signal a stage gave, and the law's rule for it now allows only a human
- **THEN** the approval writes nothing and the task parks as a pipeline mismatch naming the stage and the signal

#### Scenario: A rule with another target is followed
- **WHEN** a gate holds a pending signal whose rule the law still holds with another target
- **THEN** the approval moves the task to the target the law names at the approval

#### Scenario: A passed gate does not rest on the signal that opened its visit
- **WHEN** a gate holds no pending signal, its stage's visit was opened by a signal, and the law has no rule for that signal any more
- **THEN** the approval is written and the task leaves the gate by the stage's exit

#### Scenario: A parked mismatch continues when the rule is back
- **WHEN** a task parked as a pipeline mismatch is returned after the rule is restored in the law
- **THEN** the return clears the park as a bare return does, with the working counts at zero and the lifetime total kept, and the task continues from its recorded position

#### Scenario: A human's return of a gone rule at a stage runs the stage
- **WHEN** a task parked at a stage as a pipeline mismatch for the signal that opened its visit is returned with no reply, and the law still has no rule for that signal
- **THEN** the return opens a visit `resumed`, which rests on no rule, and the stage runs

### Requirement: Every transition leaves an operator line
The factory SHALL write one catalogued operator line for each transition taken, each transition a
limit or the no-progress exit stopped, and each mistyped or disallowed signal line.
**Implements**: NFR-O1 of add-signal-transitions

#### Scenario: A transition taken is logged once
- **WHEN** a transition is taken
- **THEN** one INFO line names the task, the rule, the source, the target and the visit number

#### Scenario: A recovered transition is not logged again
- **WHEN** a pickup continues from a recorded transition
- **THEN** it writes no second line for that transition
