# pipeline/stage-engine — delta for harden-verification-integrity

## MODIFIED Requirements

### Requirement: Ordered fail-fast verification
Verify checks SHALL run strictly in manifest order; the first non-Pass verdict of a blocking
check stops the chain. A check declaring `severity: advisory` SHALL NOT stop the chain.
**Implements**: FR2 of add-stage-engine; FR6 of harden-verification-integrity

#### Scenario: Later checks not reached
- **WHEN** the second of four checks returns Fail
- **THEN** checks three and four are never invoked and the attempt is a quality failure

#### Scenario: An advisory failure does not stop the chain
- **WHEN** the first of two checks is advisory and returns Fail, and the second is blocking
- **THEN** the second check is invoked

## ADDED Requirements

### Requirement: Advisory verdicts do not gate
The verify chain SHALL record an advisory check's verdict and findings in the attempt but SHALL
treat it as passed for control flow: no attempt is burned, and the attempt's recorded result
lists it with its severity.
**Implements**: FR6 of harden-verification-integrity

#### Scenario: Advisory failure in the middle of the chain
- **WHEN** the second of three checks is advisory and fails
- **THEN** the third check runs, the stage's verdict depends on checks one and three only, and
  the attempt record lists all three results with severities

### Requirement: A failure under the free-space condition is not a verdict
When a round ends with a failed result, of its executor or of a check, the engine SHALL ask the runtime's free-space probe once, before the round is recorded. While the free-space condition holds, the round SHALL NOT be recorded: the run SHALL end as an unmet operator precondition naming the runtime disk, with no stage attempt burned and no escalation.
**Implements**: FR15 of harden-verification-integrity
**Notes**: The class comes from the state of the runtime, never from the tool's output, which the gnome can write.

#### Scenario: A check that fails on a full disk burns no attempt
- **WHEN** a check ends non-zero while the runtime's free space is under its threshold
- **THEN** the round is not recorded and the run ends as an unmet operator precondition naming the runtime disk: the stage's attempt count is unchanged, the task is not escalated, and the next pickup verifies the same attempt commit again

#### Scenario: A round that fails on a full disk is run again
- **WHEN** a round's executor ends in a failure of any class while the runtime's free space is under its threshold
- **THEN** the round is not recorded and the run ends as an unmet operator precondition naming the runtime disk, and the next pickup runs the round again under the same attempt number

#### Scenario: A free-space probe that cannot be read leaves the failure its class
- **WHEN** a round ends with a failed result and the free-space probe cannot be read
- **THEN** the result keeps its class and one warning names the probe that could not be read

#### Scenario: A failure with enough free space keeps its class
- **WHEN** a check ends non-zero while the runtime's free space is above its threshold
- **THEN** the result is a quality failure as before

