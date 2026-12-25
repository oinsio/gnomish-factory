# Spec Delta: build-system/module-layering

## ADDED Requirements

### Requirement: The composition root holds no step of a run's end
`bootstrap` SHALL hold no order of steps at the end of a run, no step of the settlement of leftovers or of kept denials, and no test of which execution medium a run uses outside the one factory of media. A build check SHALL fail on a class of `bootstrap` that does.
**Implements**: FR14, FR15 of drive-task-run-over-medium

#### Scenario: A terminal step written in bootstrap fails the build
- **WHEN** a class of `bootstrap` calls the closing of a run, or the stop or the release of an execution medium
- **THEN** the architecture check fails and names the file

#### Scenario: A second test of the medium fails the build
- **WHEN** a class other than the factory of media switches over the execution mode to choose a part of a run
- **THEN** the architecture check fails and names the file
