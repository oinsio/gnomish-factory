# Spec Delta: executor/infrastructure-retry

## ADDED Requirements

### Requirement: A stage round lost to its environment is issued once more
A stage round whose `start` ends `failed/infrastructure` with the reason `environment` SHALL be issued again once, in a newly created box, by the one owner that issues a request again. When the repeat ends with that reason too, its result SHALL be returned and no third request SHALL be issued. Neither try SHALL burn a stage attempt. A result with any other reason, with no reason, or of any other status or class SHALL be returned as it is.
**Implements**: FR14, NFR-R5, NFR-O3, NFR-C1 of own-sandbox-box
**Notes**: The count belongs to one round of one run. A round that was recorded between two losses shows that the runtime ran a whole round, so the next round starts its own count (design D14).

#### Scenario: A round whose box died is completed in a second box
- **WHEN** the container and the guard of a stage round's box die during the round's request while the runtime answers, and the same round in a new box completes
- **THEN** the round is recorded once with the result of the second try, two boxes were created for it, the attempt counter is unchanged by the first try, and the task is not escalated

#### Scenario: A second environment failure of the round escalates
- **WHEN** a stage round and its one repeat both end with the reason `environment`
- **THEN** the task escalates cannot-execute, its reason names `environment`, two tries and the last failure with the runtime's words, the attempt counter is unchanged, and no third request is issued

#### Scenario: A round whose box could not be created during an outage is issued once more
- **WHEN** the runtime is unreachable when the box of a later round of the task would be created, and it answers again within the wait
- **THEN** the round runs in a box created after that answer, and no stage attempt is burned

#### Scenario: A later round of the same run has its own repeat
- **WHEN** a round was issued again and recorded, and a later round of the same run ends with the reason `environment`
- **THEN** that later round is issued once more too

#### Scenario: A repeated round writes one operator line
- **WHEN** a stage round is issued a second time
- **THEN** exactly one operator line, at INFO, names the round's executor, the role `transform`, the reason `environment`, try 2 and the wait before it

#### Scenario: Usage of the lost try is kept
- **WHEN** the first try of a stage round reported usage before its box died, and the repeat completes
- **THEN** the round's recorded usage is the sum of both tries

### Requirement: The runtime answers before a request is issued again
Before a request or a stage round of a container-bound run is issued again, the owner SHALL ask the container runtime whether it answers, and SHALL issue nothing while it does not. It SHALL ask again on its waits, for at most five minutes. When the runtime has not answered by then, the run SHALL end with the typed container-runtime precondition result: the claim is released with no abort marker and no fuse charge, nothing is escalated, and no round is recorded.
**Implements**: FR15, NFR-R5, NFR-P4, UX7 of own-sandbox-box
**Notes**: The factory cannot start the runtime. It asks the runtime the one question that decides "docker unavailable" (`sandbox/docker-answers`), and a new box is the only thing it starts (design D15).

#### Scenario: A runtime that returns within the wait gets its round issued again
- **WHEN** the runtime is unreachable when a stage round is lost, and it answers again after one minute
- **THEN** the round is issued once more after that answer, in a new box, and the run does not end

#### Scenario: A runtime that stays down ends the run as the operator's precondition
- **WHEN** the runtime is lost during a stage round and does not answer for five minutes
- **THEN** the run ends with the typed precondition result, the claim is released with no abort marker, no escalation report and no fuse charge, under `serve` the container-runtime condition opens, and `take` and `run` exit with 8

#### Scenario: A released task is not claimed while the runtime stays down
- **WHEN** a slot's run ended on that precondition under `serve` and the runtime still does not answer
- **THEN** the feed claims no task until the probe of the container-runtime condition passes, and the released task is then resumed with the box of its lost round settled by the resume

#### Scenario: A check waits for the runtime as a stage round does
- **WHEN** the fresh box of a check cannot be created because the runtime is unreachable, and the runtime answers again within the wait
- **THEN** the check's request is issued again after that answer, and the try counts as one of the two retries of the request

#### Scenario: A runtime that answers costs one question
- **WHEN** a request is issued again while the runtime answers
- **THEN** the owner asks the runtime once before that try and waits no longer than the wait of the try

### Requirement: The box of a lost round is settled before the round is issued again
Before a lost stage round is issued again, the factory SHALL settle the round's box as a resume settles a kept box: stop it, read its guard, salvage its work onto the task branch, and remove it. The repeat SHALL open on the branch tip that carries that work. A box whose work could not be salvaged SHALL stay, and its round SHALL NOT be issued again. A round whose closing snapshot was registered before the failure SHALL NOT be issued again.
**Implements**: FR16, NFR-R6 of own-sandbox-box
**Notes**: The steps and their order are those of "One path stops and removes a box" of `sandbox/sandbox-lifecycle`, under the resume's rule (design D16).

#### Scenario: Commits harvested before the loss are not made again
- **WHEN** the mid-round harvest admitted a commit of a round, the round's box is then lost, and the round is issued again
- **THEN** the second box starts from a tip that carries that commit, and the commit is on the task branch once

#### Scenario: Work the lost box still held is carried into the repeat
- **WHEN** the volume of a lost box holds a commit that was not harvested
- **THEN** that work is salvaged onto the task branch before the second box is created, and the second box starts from it

#### Scenario: A lost box whose work cannot be salvaged stops the repeat
- **WHEN** the salvage of a lost box does not reach the task branch
- **THEN** the round is not issued again, the box and its volume are still there for the next resume, and the task escalates cannot-execute with the first failure and the words of the salvage

#### Scenario: The denials of the lost box are recorded once
- **WHEN** the guard of a lost box holds a denial, and the repeat of the round completes
- **THEN** the task's record carries that denial once, and no second record of the task repeats it

#### Scenario: A round lost after its closing snapshot is not run again
- **WHEN** the runtime is lost after the closing snapshot of a round was registered and before its box was stopped
- **THEN** the round's executor is not run again in this run, the task escalates as before, and the next pickup verifies the registered snapshot

### Requirement: Only a start is issued again
The factory SHALL never issue a `poll` again in place of a failed one, and SHALL never start again a request whose `start` answered `pending`: a pending run is continued only by its pending record. The engine SHALL NOT repeat a round by itself: a stage round is issued again only by the retry owner, above the round's binding.
**Implements**: FR12 of add-decision-arbiter; FR14 of own-sandbox-box
**Notes**: The poll is deferred with its pickup condition (NG7 of add-decision-arbiter). The stage round was deferred as NG5 of add-decision-arbiter, and own-sandbox-box takes it up.

#### Scenario: A failed poll is not retried
- **WHEN** the poll of a pending check ends `failed/infrastructure` with the reason `environment`
- **THEN** no second poll and no new `start` is issued for it, and the check is cannot-verify

#### Scenario: A stage round that went pending is not started again
- **WHEN** the `start` of a stage round answers `pending` and the guard of its box is found dead after the request
- **THEN** no second `start` is issued, and the task escalates cannot-execute

#### Scenario: A stage round that failed for another reason is issued once
- **WHEN** a stage round ends `failed/infrastructure` with the reason `no-result`, `deadline` or `refused`, or with no reason
- **THEN** the round is issued once and the task escalates cannot-execute

## MODIFIED Requirements

### Requirement: A request is retried only for an environment failure
A `verdict` or `decision` request whose `start` ends `failed/infrastructure` with the reason
`environment` SHALL be issued again, at most twice, each time in a newly bound box, after
waits of 2 s and then 10 s and once the container runtime answers. A result with any other
reason, with no reason, or of any other status or class SHALL be returned as it is.
**Implements**: FR12, NFR-R2 of add-decision-arbiter; FR15 of own-sandbox-box
**Notes**: Why only `environment`, and why a count and no time window, is design D14 of add-decision-arbiter. The question to the runtime is "The runtime answers before a request is issued again".

#### Scenario: A check whose guard died passes in a second box
- **WHEN** the guard of a judge check's box dies during the request and the same request in a new box completes with a passing verdict
- **THEN** the check passes, two boxes were bound and released, and no stage attempt is burned

#### Scenario: A consult whose box did not start is consulted in a second box
- **WHEN** a consult's fresh box cannot be materialized once and the second materialize succeeds
- **THEN** the consult's verdict is the second try's, and one consult is recorded

#### Scenario: A third environment failure is returned
- **WHEN** a check's request and both of its retries end with the reason `environment`
- **THEN** the check is cannot-verify, its reason naming `environment`, three tries and the last failure, and no fourth request is issued

#### Scenario: A failure without a result is not retried
- **WHEN** a check's request ends `failed/infrastructure` with the reason `no-result`
- **THEN** the request is issued once and the check is cannot-verify

#### Scenario: A failed self-check is not retried
- **WHEN** a self-check probe fails in a check's fresh box
- **THEN** the request is issued once, one box is kept for inspection, and the check is cannot-verify

#### Scenario: A discarded pending answer is not started again
- **WHEN** a program check's `start` answers `pending` and its box's guard is found dead after the request
- **THEN** no second `start` is issued and the check is cannot-verify

#### Scenario: A failure without a reason is not retried
- **WHEN** an external executor's result is `failed/infrastructure` with no `infrastructureReason`
- **THEN** the request is issued once

## REMOVED Requirements

### Requirement: Only the start of a verdict or decision request is retried
**Reason**: The requirement forbade every repeat of a stage round. The owner decided on 2026-12-24 that a stage round lost to its environment is issued once more (design D14 of own-sandbox-box, which takes up NG5 of add-decision-arbiter). The fate of its two scenarios: "A stage round is not retried" is *dropped*, by design D14: a stage round with the reason `environment` is now issued again once ("A round whose box died is completed in a second box" of "A stage round lost to its environment is issued once more"), and what still holds of it is stated by "A stage round that failed for another reason is issued once" of "Only a start is issued again". "A failed poll is not retried" is *moved*, with its title kept, to the requirement "Only a start is issued again" of this capability.
**Migration**: The marker of "A stage round is not retried" in `SandboxRoundOutageSpec` moves to the scenarios named above. The marker of "A failed poll is not retried" stays where it is.
