# git/git-task-persistence

## ADDED Requirements

### Requirement: The retry of a git network question is configurable
The number of times the factory asks a git network question whose outcome was never established SHALL be `factory.git-retry-attempts`, 3 by default, and the wait before the second asking SHALL be `factory.git-retry-first-wait`, 500 ms by default. Each further wait SHALL be twice the one before, and every wait SHALL be randomised. Both keys SHALL be `any` keys, and the number of attempts SHALL be from 1 to 10.
**Implements**: FR14 of add-vault-secrets-provider
**Notes**: The keys read like the ones of the secrets store and of a GitHub connection, and the same arithmetic computes all three waits.

#### Scenario: The defaults keep today's git retry
- **WHEN** neither key is set and origin answers no fetch
- **THEN** the fetch is asked three times, with waits of about 500 ms and 1 s

#### Scenario: A project file stretches the git retry
- **WHEN** a project file sets `factory.git-retry-attempts: 6` and `factory.git-retry-first-wait: 2s`, and origin answers no fetch
- **THEN** the fetch is asked six times, with waits of about 2, 4, 8, 16 and 32 seconds

#### Scenario: A git retry key out of range stops startup
- **WHEN** `factory.git-retry-attempts` is 0 or 11, or `factory.git-retry-first-wait` is not a positive duration
- **THEN** startup stops with a configuration violation naming the key and the accepted values

#### Scenario: A git command that answered is asked once under any setting
- **WHEN** `factory.git-retry-attempts` is 6 and a push is refused by origin with an answer
- **THEN** the push is asked exactly once
