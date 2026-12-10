# executor/claude-dialect

## ADDED Requirements

### Requirement: A provider hold is read from the typed event
When the stream carries a rate-limit event whose status is `rejected`, the dialect SHALL end the
round as a provider hold with the reason `quota`, the event's reset instant when it carries one,
and the model scope its limit type names. When no such event is present and the stream's typed
error category is the billing one, the reason SHALL be `credit`. The dialect SHALL read no reset
time from text.
**Implements**: FR1 of add-subscription-limit-gate

#### Scenario: A rejected five-hour limit is a quota hold for every model
- **WHEN** the stream carries a rate-limit event with status `rejected`, a reset instant and the limit type `five_hour`
- **THEN** the round's result is `failed/infrastructure` with the reason `quota`, that reset instant and no model scope

#### Scenario: A rejected family limit names its family
- **WHEN** the stream carries a rejected rate-limit event with the limit type `seven_day_opus`
- **THEN** the round's result carries the model scope `opus`

#### Scenario: An unknown limit type covers every model
- **WHEN** the stream carries a rejected rate-limit event whose limit type is absent or is not of the form `seven_day_<family>`
- **THEN** the round's result carries no model scope

#### Scenario: An allowed rate-limit event is not a hold
- **WHEN** the stream carries only rate-limit events whose status is `allowed` and ends with an ordinary result line
- **THEN** the round completes

#### Scenario: A rejected event without a reset instant is a hold without a time
- **WHEN** the stream carries a rejected rate-limit event with no reset instant
- **THEN** the round's result is a `quota` hold with no reset instant

#### Scenario: A billing error is a credit hold
- **WHEN** the stream's typed error category is the billing one and it carries no rejected rate-limit event
- **THEN** the round's result is `failed/infrastructure` with the reason `credit` and no reset instant

#### Scenario: The limit sentence is not parsed
- **WHEN** the stream carries no rate-limit event and its final text says a limit resets at a wall-clock time
- **THEN** the round's result carries no reset instant

### Requirement: An error-flagged result is a broken round
A result line the CLI flags as an error SHALL end the round as `failed/infrastructure`, whatever
its subtype and whether or not it carries a result text, unless the stream carries a provider
hold. Such a round SHALL never complete, and its final text SHALL never be judged as an answer.
**Implements**: FR2, G1 of add-subscription-limit-gate
**Notes**: The CLI ends a round an API error terminated with `subtype: "success"` and `is_error: true`; read by the subtype alone it was a completed round with a malformed answer, which burned a stage attempt.

#### Scenario: A success subtype with the error flag is broken
- **WHEN** the stream ends with a result line of subtype `success` flagged as an error and carrying a result text
- **THEN** the round's result is `failed/infrastructure` and no answer is read from the text

#### Scenario: An error-flagged result burns no stage attempt
- **WHEN** a stage round's stream ends with a result line flagged as an error
- **THEN** the stage's attempt count is unchanged

#### Scenario: An unflagged result is judged as before
- **WHEN** the stream ends with a result line of subtype `success` not flagged as an error
- **THEN** the round completes and its answer is judged
