# Spec Delta

## ADDED Requirements

### Requirement: A lifecycle commit is named by one event
Every commit the task repository writes for a lifecycle write SHALL be named by one lifecycle
event of a closed set, which includes the cleanup of a delivered task, the confirmation of a
terminal tracker write, and the denials a kept guard held. The commit's subject, the word that reports it and the label of its push
SHALL be derived from that event, on the host medium and the container medium alike.
**Implements**: FR1 of fix-untruthful-operator-reports
**Notes**: The subjects are unchanged: `gnomish: cleanup`, `gnomish: task write-confirmed` and `gnomish: task interrupted-denials` keep their text; what changes is that an event of their own names them. The denials commit exists on the container medium only.

#### Scenario: The cleanup has its own event
- **WHEN** the cleanup commit of a delivered task is written on either medium
- **THEN** its subject is `gnomish: cleanup` and the event that names it is the cleanup's, not the completion's

#### Scenario: The confirmation has its own event
- **WHEN** a park's tracker write is confirmed on either medium
- **THEN** the confirming commit's subject is `gnomish: task write-confirmed` and the event that names it is the confirmation's, not a resume's

#### Scenario: The denials commit has its own event
- **WHEN** a kept guard's denials are appended on the container medium
- **THEN** the commit's subject is `gnomish: task interrupted-denials` and the event that names it is the denials write's, not a resume's

#### Scenario: A push names the write it carries
- **WHEN** the cleanup commit or the confirming commit is pushed and the push fails
- **THEN** the warning names the write by its event's word

#### Scenario: No lifecycle event is left without a subject
- **WHEN** every lifecycle event is rendered to a commit subject
- **THEN** each has one subject and no two events share one
