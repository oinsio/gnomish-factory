## ADDED Requirements

### Requirement: A program executor's credential needs the operator's grant
A credential name in `executors.<name>.credentials` SHALL be a request of the law. It SHALL be
granted only when the operator's `factory.sandbox.executor-credentials` lists the name. A name
the list does not hold SHALL be a located load error at the declaration, naming the operator key.
The describe agreement and the withholding of a credential the run declares for the factory's
own connections SHALL apply to a listed name as before.
**Implements**: FR7, NFR-S1, NFR-R1, NFR-O1 of require-operator-grant-for-law-secrets
**Notes**: The law also grants the egress of its own box (design D10 of define-executor-contract), so the operator's list says which secrets the law may hand to a program at all.

#### Scenario: An unlisted credential is refused at load
- **WHEN** `executors.acme.credentials` names `ACME_API_KEY` and `factory.sandbox.executor-credentials` does not hold it
- **THEN** loading reports a located error at `executors.acme.credentials[0]` naming `factory.sandbox.executor-credentials`, and no describe runs

#### Scenario: A listed credential reaches its executor
- **WHEN** the operator's list holds `ACME_API_KEY`, and the executor's describe declares it
- **THEN** the key is delivered to that executor's process and to no other

#### Scenario: A variable of the factory's environment is not reachable by name
- **WHEN** a law declares `VAULT_TOKEN` or `AWS_SECRET_ACCESS_KEY` for its executor and the operator's list holds neither
- **THEN** loading reports the located error and the secrets provider is not asked for the name

#### Scenario: A listed factory credential stays withheld
- **WHEN** the operator's list holds the name the run declares as its tracker credential
- **THEN** the grant is refused as withheld, as it is for any credential the run declares for the factory's own connections
