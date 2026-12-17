# executor/wire-contract

## ADDED Requirements

### Requirement: A result may carry the version of the tool it ran
A result of any status MAY carry `toolVersion`, the version of the tool the executor ran for this request, as the tool reported it. The field SHALL be optional and informational: the factory SHALL show it and SHALL take no decision from it. A reader SHALL accept a result without it.
**Implements**: FR13 of decouple-core-from-claude

#### Scenario: A result with a tool version is read back unchanged
- **WHEN** a result that carries `toolVersion` is written and read
- **THEN** the reader holds the same text, as untrusted text

#### Scenario: A result without a tool version is accepted
- **WHEN** a result of any status carries no `toolVersion`
- **THEN** it is read as a valid result that reports no tool version
