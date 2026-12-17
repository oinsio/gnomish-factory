# sandbox/sandbox-base-image

## MODIFIED Requirements

### Requirement: The reference recipe builds on the base
The reference recipe SHALL build `FROM` the base of the factory version it ships with, add a JDK and Node (grafted from official images or installed), each agent CLI package the operator lists, and end with `gnomish-trust-ca` followed by `gnomish-verify-image`. It SHALL NOT restate any contract item the base provides.
**Implements**: FR9, UX1 of add-sandbox-base-image; FR18 of decouple-core-from-claude

#### Scenario: Recipe builds and verifies
- **WHEN** the recipe is built with default arguments
- **THEN** the build succeeds, `gnomish-verify-image` passes, and the image carries the base's contract label

#### Scenario: The recipe installs every listed agent CLI
- **WHEN** the recipe is built with two agent CLI packages in its list
- **THEN** both programs are on `PATH` in the image, and `gnomish-verify-image` passes
