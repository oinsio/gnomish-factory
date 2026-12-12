# Spec Delta

## ADDED Requirements

### Requirement: Guard denials found by the sweep are counted in the ledger
The ledger line of a removal that read a guard SHALL carry the number of denial records the guard held, and SHALL carry none of their destinations.
**Implements**: NFR-O3, NFR-S4 of fix-egress-denial-channel
**Notes**: The ledger carries no task content; the destinations are in the factory log, under the task key.

#### Scenario: A removal that found denials carries their count
- **WHEN** the sweep removes a guard that held two denial records
- **THEN** that removal's ledger line carries the count two and no host name

#### Scenario: A removal that read no guard carries no count
- **WHEN** the sweep removes an object that is not a guard, or a guard it could not read
- **THEN** the ledger line carries no count, and a reader of an older line without the field reads it the same way
