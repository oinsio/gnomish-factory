# executor/conformance-kit

## ADDED Requirements

### Requirement: Quota-hold case is driven by the operator's hold settings
The conformance kit SHALL run a quota-hold case under the settings the command's
`--hold-settings` option carries: one `start`, which SHALL pass only when its result is
`failed/infrastructure` with the reason `quota`, a `resumeAt` and a non-empty `modelScope`, in a
document the result schema accepts. Without the option the case SHALL be reported as not
applicable, and no request SHALL be sent for it.
**Implements**: FR3 of add-subscription-limit-gate
**Notes**: No request reveals which case it serves, so the operator names the settings under which the candidate reports a hold, as with `--pending-settings`.

#### Scenario: Reference executor passes the quota-hold case
- **WHEN** the kit runs against the reference executor with hold settings
- **THEN** the quota-hold case passes

#### Scenario: Fake that reports an unreadable hold fails the quota-hold case
- **WHEN** the kit runs with hold settings against the fake configured to break the quota-hold case
- **THEN** exactly that case fails with a detail naming the breach of the result schema

#### Scenario: Quota-hold case needs the hold settings
- **WHEN** the kit runs with no hold settings
- **THEN** it reports the quota-hold case as not applicable and sends no request for it
