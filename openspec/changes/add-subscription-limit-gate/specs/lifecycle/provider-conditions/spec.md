# provider-conditions

## Purpose

How the factory records that a model provider's account is held — out of quota or out of
credit — as one condition task in the tracker, who that record holds and until when, how it is
closed, and when it calls a human. The physical mapping of a condition task lives in the tracker
adapters; the signal that starts it is the executor contract's provider hold.

```mermaid
stateDiagram-v2
    [*] --> Holding: a round met a hold
    Holding --> Due: its time has come
    Holding --> [*]: a human closes it
    Due --> [*]: a covered round succeeds
    Due --> Holding: a covered round meets a hold
    Due --> CalledHuman: third strike
    CalledHuman --> [*]: a human closes it
```

## ADDED Requirements

### Requirement: A provider hold is recorded as a condition task
When a round ends on a provider hold in a run that has a tracker, the factory SHALL record one
condition task for the round's executor and that executor's account: the reason, the model
scope, the reset instant when the hold names one, the recording instance and the time of
recording. When a condition task of the same executor, account and model scope is open, the
factory SHALL update that one instead of recording another.
**Implements**: FR5, G3 of add-subscription-limit-gate
**Notes**: A provider hold is an executor result of class `infrastructure` whose reason is `quota` or `credit` (`executor/wire-contract`).

#### Scenario: The first hold of an account records a condition task
- **WHEN** a stage round ends on a quota hold and no condition task of its executor and account is open
- **THEN** one condition task is open naming that executor, that account, the reason `quota`, the hold's model scope, its reset instant and the recording instance

#### Scenario: A second hold of the same account updates the open condition task
- **WHEN** a round ends on a hold while a condition task of its executor, its account and the hold's model scope is open
- **THEN** that condition task carries the later reset instant and no second one is recorded

#### Scenario: A hold of another scope records its own condition
- **WHEN** a round ends on an all-model hold while a condition of its executor and account covering `fable` is in force
- **THEN** two condition tasks are open, each with its own model scope and reset instant, and the `fable` one is unchanged

#### Scenario: A run without a tracker records nothing
- **WHEN** a round of `gnomish run` ends on a provider hold
- **THEN** no condition task is recorded

### Requirement: An account is named by the operator or is default
The account of an executor SHALL be the value of the operator setting
`factory.provider-accounts.<executor name>` when it is set, and `default` otherwise. A condition
task SHALL carry no credential and no value derived from one.
**Implements**: FR12 of add-subscription-limit-gate
**Notes**: No executor can report its provider account before a claim (proposal NG8); two factories on different accounts tell each other apart by this setting.

#### Scenario: An unset account is default
- **WHEN** a hold is recorded by a factory whose configuration names no account for the executor
- **THEN** the condition task names the account `default`

#### Scenario: A configured account is used
- **WHEN** a hold is recorded by a factory configured with an account name for the executor
- **THEN** the condition task names that account

#### Scenario: No credential reaches a condition task
- **WHEN** a condition task is recorded by a factory whose executor runs under a token
- **THEN** neither the condition task's title nor its record contains the token or a digest of it

### Requirement: A condition is in force by its time or by a human
A condition SHALL be in force for a factory while it is open, names an executor the factory's
pipeline declares and the factory's account for that executor, and one of these holds: its reset
instant plus 60 seconds is later than the factory's clock; it has no reset instant; it has
called a human. A condition that is not in force SHALL hold nothing.
**Implements**: FR6, NFR-R4 of add-subscription-limit-gate

#### Scenario: A condition holds until its time
- **WHEN** a condition of the factory's executor and account has a reset instant in the future
- **THEN** it is in force for that factory

#### Scenario: A condition whose time has come holds nothing
- **WHEN** a condition's reset instant is more than 60 seconds in the past and it has called no human
- **THEN** it is not in force, although it is still open

#### Scenario: A clock that runs slightly behind does not resume early
- **WHEN** the factory's clock reads 30 seconds past a condition's reset instant
- **THEN** the condition is still in force

#### Scenario: A condition of another account holds nothing
- **WHEN** an open condition names an account other than the factory's for that executor
- **THEN** it is not in force for that factory

#### Scenario: A condition of an executor the pipeline does not declare holds nothing
- **WHEN** an open condition names an executor the factory's pipeline does not declare
- **THEN** it is not in force for that factory

#### Scenario: A condition without a reset instant holds until closed
- **WHEN** a condition of the factory's executor and account carries no reset instant
- **THEN** it is in force until it is closed

### Requirement: Open conditions of one account are read as one
Every reader SHALL fold the open condition tasks of one executor, account and model scope into
one condition: the latest reset instant (none when any of them has none), the highest strike
count, a called human when any of them has called one. Tasks of one account with different
scopes SHALL be read as different conditions. Closing a condition SHALL close every one of its
tasks.
**Implements**: NFR-R2 of add-subscription-limit-gate
**Notes**: The tracker offers no compare-and-swap on "the one open condition of an account and scope", so two instances may each record one; the fold makes the duplicate harmless (design D10). A provider's limits differ by scope — a five-hour limit on every model, a weekly one on a family — so each scope is a condition of its own (design D20).
**Notes**: The reason a folded condition shows is the one of the task recorded last; it decides nothing.

#### Scenario: Two instances record the same hold at once
- **WHEN** two instances each record a condition task for one executor and account at the same moment
- **THEN** every factory reads one condition with the later reset instant

#### Scenario: A task without a reset instant outlasts one with it
- **WHEN** two condition tasks of one executor, account and model scope are open, one with a reset instant in the past and one with none
- **THEN** every factory reads one condition with no reset instant, in force until it is closed

#### Scenario: One close ends every duplicate
- **WHEN** a covered round succeeds while two condition tasks of one executor, account and model scope are open and due
- **THEN** both are closed

#### Scenario: Conditions of different scopes hold separately
- **WHEN** an all-model condition whose time has come and a `fable` condition in force are open for one executor and account
- **THEN** a round configured for another model starts and a round configured for a `fable` model does not

### Requirement: A condition is closed by success or by a human
The factory SHALL close a condition after a round it covers — a stage round, an executor check
or a consult — completes with usage its executor reported: that is the proof the hold is over. A condition a human closed SHALL hold nothing from the next read.
The factory SHALL close a condition on no other ground — not on its time alone, and not on a
round it does not cover.
**Implements**: FR10, G5 of add-subscription-limit-gate
**Notes**: Before a condition's time only an explicit `take <ref>` starts a round it covers (`tracker/tracker-take`), so an early close is always the consequence of a human's action.

#### Scenario: The first successful round after the time closes the condition
- **WHEN** a condition's time has come and a round it covers completes
- **THEN** the condition task is closed

#### Scenario: A round the condition does not cover closes nothing
- **WHEN** a condition covers the model family `fable` and a round configured for another model completes
- **THEN** the condition task stays open

#### Scenario: A human ends the hold with one action
- **WHEN** a human closes a condition task that is in force
- **THEN** on its next read every factory of that account claims and starts rounds again

#### Scenario: A successful explicit take ends the hold for every task
- **WHEN** a round the condition covers completes under an explicit `take <ref>` while the condition is in force
- **THEN** the condition task is closed and the tasks it held are claimable by the factories of that account

#### Scenario: An answered consult closes the condition
- **WHEN** a condition's time has come and a consult it covers returns a decision
- **THEN** the condition task is closed

#### Scenario: A resumed verification closes nothing
- **WHEN** a condition's time has come and a pickup resumes an interrupted verification of a stage the condition covers, starting no executor
- **THEN** the condition task stays open

#### Scenario: A round with no configured model closes only an all-model condition
- **WHEN** a round whose executor has no configured model completes while one condition of its executor and account covers every model and another covers `fable`
- **THEN** the all-model condition task is closed and the other stays open

#### Scenario: A condition recorded during the round is not closed by it
- **WHEN** another instance records a condition of the round's executor and account after the round was admitted, and the round completes
- **THEN** that condition task stays open

#### Scenario: Time alone closes nothing
- **WHEN** a condition's time has come and no round it covers has run
- **THEN** the condition task is still open

### Requirement: No request probes a hold
The factory SHALL make no request to a provider in order to learn whether a hold has ended. The
only request made under a condition whose time has come is a round of a claimed task.
**Implements**: FR10, NFR-C1 of add-subscription-limit-gate

#### Scenario: Nothing is launched while a condition is in force
- **WHEN** a condition covering every model is in force for a `serve` daemon across ten feed cycles
- **THEN** the agent CLI is launched zero times

### Requirement: Repeated holds call a human
When a round ends on a hold of a condition's executor, account and model scope after that
condition's time has come, the condition SHALL be updated with the new hold and SHALL count one strike. A round that ends on a
hold while the time has not come SHALL add no strike. At three strikes with no closing between,
the condition SHALL call a human and SHALL be in force until a human closes it.
**Implements**: FR11 of add-subscription-limit-gate

#### Scenario: A resumption that meets a hold again is a strike
- **WHEN** a condition's time has come and the first round it covers ends on a hold
- **THEN** the condition carries the new reset instant and one more strike

#### Scenario: A round refused by a condition is no strike
- **WHEN** a round is not started because a condition in force covers it
- **THEN** the condition task is not rewritten, its strike count is unchanged, and the task is marked as held by it

#### Scenario: A reason this version does not know still holds
- **WHEN** an open condition's record names a reason token the factory does not know
- **THEN** the condition holds as any other and the factory's lines name it as a quota hold

#### Scenario: Several slots reporting one rejection count once
- **WHEN** two rounds end on a hold in turn after a condition's time has come
- **THEN** the condition's strike count grew by one

#### Scenario: The third strike calls a human
- **WHEN** a condition with two strikes takes a third
- **THEN** the condition task is in the tracker's needs-human state and is in force whatever its reset instant

#### Scenario: A weekly limit behind a five-hour one is one strike
- **WHEN** a five-hour hold's time comes and the first round ends on a weekly hold of the same model scope
- **THEN** the condition holds until the weekly reset with one strike and calls no human

### Requirement: The hold is recorded before the task is given back
The factory SHALL record the condition first, then mark the stopped task as held by it with a
note for the human, then release the claim. A second recording of the same hold SHALL change
nothing.
**Implements**: NFR-R1, NFR-O2, UX3 of add-subscription-limit-gate

#### Scenario: A stopped task carries a note
- **WHEN** a task is stopped by a provider hold
- **THEN** the task carries a note naming the executor, the account, the limit and the reset time, and wears no needs-human label

#### Scenario: A kill between the record and the release leaves a named state
- **WHEN** the instance is killed after recording the condition and before releasing the claim
- **THEN** the task is a stale claim the reaper returns, and the condition holds it afterwards

#### Scenario: Recording twice equals recording once
- **WHEN** the same hold is recorded twice for one task
- **THEN** the condition task and the task's marker are what one recording left

### Requirement: A hold is reported once per instance
An instance SHALL write one operator line when a condition first holds it, naming the executor,
the account, the reason, the model scope and the reset time, and one line when no condition
holds it any longer. It SHALL write no line per feed cycle while held: a hold that lasts is
repeated only as a periodic roll-up at the same level, with the count of reads it covers.
**Implements**: NFR-O1 of add-subscription-limit-gate
**Notes**: The roll-up is the repeat suppressor's, at its period for the feed's interval; a changed set of holding conditions is a new first line.

#### Scenario: A held feed writes one line
- **WHEN** a condition is in force for a `serve` daemon across ten feed cycles within one roll-up period
- **THEN** exactly one line reports the hold

#### Scenario: A hold that lasts is rolled up
- **WHEN** a condition holds a `serve` daemon for longer than the roll-up period
- **THEN** one more line at the warning level names the hold and the number of feed reads it has lasted, and none is written per cycle

#### Scenario: The end of the hold writes one line
- **WHEN** the condition holding a daemon is closed
- **THEN** one line reports that nothing holds the daemon

### Requirement: A condition only holds
A condition task's content SHALL be read as untrusted text. A condition task whose record cannot
be read SHALL hold nothing and SHALL be reported once. No field of a condition SHALL reach a
prompt, a command line or a claim, and a condition SHALL never cause a round to start.
**Implements**: NFR-S1 of add-subscription-limit-gate

#### Scenario: An unreadable record holds nothing
- **WHEN** an open condition task's record cannot be parsed
- **THEN** no factory is held by it and one operator line names the condition task

#### Scenario: A condition's text never reaches a prompt
- **WHEN** a round starts after a condition was closed
- **THEN** no part of the condition task's text is in the round's request
