# Spec Delta: pipeline/decision-arbiter

## ADDED Requirements

### Requirement: The advisory note is posted again only for a visit a decision opened
A pickup SHALL post an arbiter decision's advisory note again only when the tip records no
outcome, no round of the current visit, and a visit opened by a decision whose author is an
arbiter. It SHALL read the opening from the visit record.
**Implements**: FR3 of model-task-run-aggregate

#### Scenario: A kill after an arbiter's decision commit posts the note at the next pickup
- **WHEN** a pickup meets a tip whose visit was opened by an arbiter's decision and no round has run
- **THEN** it posts that decision's advisory note before it runs a round

#### Scenario: A bare return after an older arbiter decision posts no note
- **WHEN** a pickup meets a tip whose visit was opened by a return with no reply and whose last decision is an arbiter's
- **THEN** it posts no advisory note
