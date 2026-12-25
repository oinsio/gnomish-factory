# Spec Delta: git/git-task-persistence

<!-- Layered on "The register moves forward under its own expected value" as modified by refuse-task-with-gone-branch (sequenced before this change). -->

## MODIFIED Requirements

### Requirement: The register moves forward under its own expected value
Every write of a task's register in a clone SHALL be one ref transaction naming the expected value of the branch and of the register, both from one reading of the pair, and SHALL set the register only to a descendant of the commit it named. There SHALL be two exceptions, each naming its values in its event: the discard of a diverged local line under a tenure, which sets the register to origin's observed one, and the removal of a left register.
**Implements**: FR19 of harden-verification-integrity; FR3 of refuse-task-with-gone-branch; FR1, FR4 of model-branch-register-pair
**Notes**: One class owns every ref transaction over a task branch, for a write through a task worktree and for a write over the object store alike; the branch moves without its register only at a mid-round admission and at the creation of an absent head (design D23 of harden-verification-integrity, design D3 of model-branch-register-pair).
**Notes**: Which writer reads the pair again after a lost reading and which fails is the capability git/branch-register-pair, requirement "A lost race is repeated only by a writer that builds its content again".
**Notes**: A left register is a factory register in a ref store that holds no branch of its task: no local branch in a clone, no branch at origin (glossary).
**Notes**: The removal of a left register names the register's value and the absence of the local branch, which is the expected value of a branch that does not exist (design D3, D7 of refuse-task-with-gone-branch).

#### Scenario: A register write that lost its reading lands nothing
- **WHEN** the register moved between a writer's reading of the pair and its ref transaction
- **THEN** neither the branch nor the register moves, and the writer reads the pair again when its content is built from the reading alone, and fails with the step named otherwise

#### Scenario: A fetched register below the clone's is not written
- **WHEN** a reconcile observes origin's register as a strict ancestor of the clone's
- **THEN** the clone's register stays, and one warning names both values

#### Scenario: The branch moves alone in two named places
- **WHEN** the production sources are scanned for the callers of a move of a task branch that leaves its register out
- **THEN** the mid-round admission and the creation of an absent head are the only ones found, and one file builds every ref transaction over a task branch

#### Scenario: A left register is removed under the value read
- **WHEN** a left register is removed from a clone
- **THEN** one ref transaction deletes it under the value that was read and verifies that the clone holds no local branch of the task, and one INFO line names the task, the ref and the commit it held
