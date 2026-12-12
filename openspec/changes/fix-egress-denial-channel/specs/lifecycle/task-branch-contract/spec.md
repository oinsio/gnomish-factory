# Spec Delta

## MODIFIED Requirements

### Requirement: Classifier is the single entry to branch state
Every reader of task-branch state — take routing, resume, reconciliation, status, usage, the read of recorded denial identities — SHALL obtain the shape only through the classifier, and per-shape handling SHALL be exhaustive by construction: adding a shape SHALL force every reader to handle it, with no default or catch-all branch.
**Implements**: FR2 of harden-task-branch-contract; FR12 of fix-egress-denial-channel

#### Scenario: No reader bypasses the classifier
- **WHEN** any reading path inspects a task branch tip
- **THEN** the shape it acts on is the classifier's verdict, never an ad-hoc file-presence check

#### Scenario: New shape cannot be silently ignored
- **WHEN** a new shape is added to the closed set
- **THEN** every per-shape handler fails to build until it names the new shape explicitly
