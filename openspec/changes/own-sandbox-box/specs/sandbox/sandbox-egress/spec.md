# Spec Delta: sandbox/sandbox-egress

## MODIFIED Requirements

### Requirement: Guard outage is an infrastructure failure
When the guard is unreachable or down, an in-flight request SHALL classify as an infrastructure failure and burn no stage attempt. A check's request and a stage round SHALL be issued again only as the `executor/infrastructure-retry` capability states. The factory SHALL restart a stopped guard when its box is next used.
**Implements**: NFR-R1 of add-sandbox-core; FR15 of extract-agent-round-runner; FR11, FR12 of add-decision-arbiter; FR14 of own-sandbox-box
**Notes**: A stage round escalated at once before own-sandbox-box. A guard that died and a runtime that died look alike from inside a round, so both follow the one rule of the retry capability (design D14 of own-sandbox-box).

#### Scenario: Guard crash burns no attempt
- **WHEN** the guard dies while a stage round is in progress
- **THEN** the round fails as an infrastructure failure, the attempt counter is unchanged, the round is issued again once as the `executor/infrastructure-retry` capability states, the task escalates cannot-execute only when the repeat ends the same way, and a stopped guard is restarted when its box is next used

#### Scenario: A dead guard around a check in a box is cannot-verify
- **WHEN** the guard of the box a `program` or `judge` check runs in is not running before the check's request or after it
- **THEN** the check's request is an infrastructure failure naming the guard, whatever the executor answered — reason `environment`, or `no-result` when the discarded answer was `pending` — the check is cannot-verify once no retry remains, and the attempt counter is unchanged

#### Scenario: A stage round and a check round are probed by one owner
- **WHEN** a stage round and a check round each run in a box with a guard
- **THEN** each is probed before and after its request by the same component, and no executor or round class probes for itself
