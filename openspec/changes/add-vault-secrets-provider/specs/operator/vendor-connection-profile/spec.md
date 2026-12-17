# operator/vendor-connection-profile

## ADDED Requirements

### Requirement: A GitHub connection may set its retry
A GitHub connection SHALL accept the keys `retry-attempts` and `retry-first-wait`, in a `factory.connections.<name>` profile or inline in a port's subsection. They set the number of attempts for a request the vendor did not answer and the wait before the second attempt. Absent the keys, the connection SHALL keep four attempts and a first wait of 500 ms.
**Implements**: FR13 of add-vault-secrets-provider
**Notes**: Each further wait is twice the one before, every wait is randomised, and `retry-attempts` is at most 10.
**Notes**: The keys read like the ones of the secrets store, `factory.secrets.vault.retry-attempts` and `retry-first-wait`, and the same arithmetic computes both waits.

#### Scenario: A profile's retry applies to every port that uses it
- **WHEN** `factory.connections.ghe` sets `retry-attempts: 6` and `retry-first-wait: 2s`, and the tracker subsection and the `github-actions` subsection both declare `connection: ghe`
- **THEN** a request of either port that the vendor does not answer is attempted six times, with a first wait of about 2 s

#### Scenario: A connection without the keys keeps the defaults
- **WHEN** a GitHub connection sets neither key and the vendor answers no attempt
- **THEN** four attempts are made, with waits of about 500 ms, 1 s and 2 s

#### Scenario: A malformed retry key is a located error
- **WHEN** a connection sets `retry-attempts: 0`, a `retry-attempts` above 10 or not a whole number, or a `retry-first-wait` that is not a positive duration
- **THEN** loading fails with a located error naming the key and the accepted form

#### Scenario: A rate-limit pause is still honoured
- **WHEN** the vendor answers with a rate limit whose pause is at most 8 s and longer than the computed wait
- **THEN** the next attempt is made no sooner than the pause
