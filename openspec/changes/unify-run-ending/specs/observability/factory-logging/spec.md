# Spec Delta: observability/factory-logging

## ADDED Requirements

### Requirement: One event for one step of a park and of a release
A park the tracker did not take SHALL be logged under one event code for each cause (the claim was lost, the retries were given up, the tracker refused), whichever place of the run asked for the park, and the line SHALL name that place. A release of a claim that failed SHALL be logged under one event code, and the line SHALL name why the claim was being released.
**Implements**: FR21, NFR-O1 of unify-run-ending
**Notes**: The codes of the five places that parked by themselves and of the five places that logged a failed release are retired, not refilled, as the catalog's rule asks.

#### Scenario: A park owed after a tripped fuse and after a quarantine share a code
- **WHEN** the tracker stays unreachable past the bound for the park of a tripped abort fuse, and in a second run for the park of a quarantined branch
- **THEN** both ERROR lines carry the same event code, and each names its own place

#### Scenario: A failed release has one code
- **WHEN** the release of a claim fails after an unmet operator precondition, and in a second run after a provider hold
- **THEN** both ERROR lines carry the same event code, and each names why the claim was being released

#### Scenario: A retired code is never written
- **WHEN** any path of a run logs a park that was not written or a release that failed
- **THEN** the line carries none of the ten retired codes
