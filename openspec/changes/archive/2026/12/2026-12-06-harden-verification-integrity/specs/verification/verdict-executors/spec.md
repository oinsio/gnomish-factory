# verdict-executors — delta for harden-verification-integrity

## MODIFIED Requirements

### Requirement: Credentialed verdict executors run in a fresh box
A `program` verdict executor whose describe declares credentials SHALL run in a box created for
its request, with the egress the law's `executors.<name>.egress` grants, bounded by its describe.
A credentialed built-in runs in the factory process under the
in-process egress guard (its operator connection, the connection's `egress` and its describe `egress`); its token SHALL
enter no box.
**Implements**: NFR-S1, FR15, FR17 of migrate-verify-to-executor-contract; FR8, FR10 of harden-verification-integrity

#### Scenario: Secret never enters the gnome's box
- **WHEN** a check names an executor declaring `SONAR_TOKEN`
- **THEN** the executor runs in a fresh box, the token is present there and absent from the
  round box, and the fresh box may reach only the hosts the law grants the executor

#### Scenario: A built-in's token enters no box
- **WHEN** a check names the `github-actions` built-in in container mode
- **THEN** the token is resolved in the factory process, is absent from the round box and from
  any fresh box of the attempt, and the built-in's calls pass the in-process allowlist

### Requirement: A program verdict check outside a fresh box is refused at run assembly
A law whose check names a `program` executor that would run outside a fresh box SHALL be refused
at run assembly with a located error naming the check and the executor, taking the path of a
describe refusal; the refusal SHALL NOT surface as a failure of the check's round.
**Implements**: FR1, FR3 of migrate-verify-to-executor-contract; FR8 of harden-verification-integrity
**Notes**: Outside a fresh box means host mode: in container mode every check runs in a box created from the attempt commit. The located error names the check by its manifest and `verify[<i>]`.
**Notes**: As for a describe refusal, `take` and `serve` park the task with the located report and no attempt burned, and `run` exits as for an invalid law.
**Notes**: Proposal NG14: no task binds a `program` check on the host; the first change that does lifts this refusal for that medium (design D14, D18).
**Notes**: The refusal follows the run-assembly refusal of a built-in's connection (design D18, "Where a refusal at run assembly goes"); the resolution's `IllegalStateException` stays a wiring defect no law can reach.

#### Scenario: A program verdict check outside a fresh box is a located error
- **WHEN** a law's check names a `program` executor and the run would verify it on the host
- **THEN** run assembly refuses with a located error naming the check and the executor, no process of the executor is spawned, `take` and `serve` park the task with no attempt burned, and `run` exits as for an invalid law
