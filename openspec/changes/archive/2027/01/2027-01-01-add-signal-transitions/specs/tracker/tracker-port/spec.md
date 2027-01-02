# Spec Delta: tracker/tracker-port

## MODIFIED Requirements

### Requirement: Decision collection anchored to the last ack
`collectDecisions` SHALL return the human reply comments posted after the first park that follows
the factory's last decision ack, or after the task's first park when no ack exists, in posting
order. A task that was never parked SHALL have no reply. `acknowledgeDecision` SHALL post an
"acting on decision" marker such that a subsequent `collectDecisions` is empty until a new human
reply arrives. Pairing heuristics are adapter freedom under this law.
**Implements**: FR12 of add-tracker-port; FR10, FR11 of add-signal-transitions
**Notes**: Until `add-signal-transitions` a thread with no ack was read from its start, so a comment written before the factory first turned to a human counted as a reply (design D26 of add-signal-transitions).

#### Scenario: Ack consumes decisions
- **WHEN** a human posts a decision, the factory calls `acknowledgeDecision`, and
  `collectDecisions` is called again
- **THEN** the second collection is empty

#### Scenario: Stale replies never resurface
- **WHEN** a new escalation is parked after an earlier decision was acknowledged
- **THEN** `collectDecisions` returns only replies posted after the last ack,
  never the previously consumed decision

#### Scenario: A comment posted before the first park is no reply
- **WHEN** a human commented on a task before the factory parked it for the first time, no ack exists, and `collectDecisions` is called after that park
- **THEN** the collection is empty

#### Scenario: A task that was never parked has no reply
- **WHEN** a task carries human comments and no park, and `collectDecisions` is called
- **THEN** the collection is empty

#### Scenario: A reply survives a second park
- **WHEN** a human replies after a park, the factory parks the task again without an ack, and `collectDecisions` is called
- **THEN** the collection holds that reply

#### Scenario: A comment between an ack and the next park is no reply
- **WHEN** a decision was acknowledged, a human comments while the task runs, the factory parks the task, and a human replies after that park
- **THEN** the collection holds only the reply posted after the park
