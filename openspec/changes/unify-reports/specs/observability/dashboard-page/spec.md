# Spec Delta: observability/dashboard-page

## ADDED Requirements

### Requirement: The page's token totals are the usage fold's
The dashboard SHALL add the token counts of ledger lines and SHALL total a model's four kinds through the owner of the usage fold, the one that `gnomish usage` and the summary line use. The page SHALL hold no arithmetic of token counts of its own.
**Implements**: FR4, NFR-C1 of unify-reports

#### Scenario: The page's total equals the fold of its lines
- **WHEN** the window holds `taskOutcome` lines of two pickups of one model
- **THEN** the model's total on the page equals the count the usage fold gives for the sum of the two lines' tokens

#### Scenario: The cache share is computed from the fold's figures
- **WHEN** a model's lines carry cache read and cache creation counts
- **THEN** the caption's cache share is the cached count over the model's total, both taken from the usage fold
