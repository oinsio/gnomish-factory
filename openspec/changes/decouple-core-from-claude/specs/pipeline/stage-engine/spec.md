# pipeline/stage-engine

## ADDED Requirements

### Requirement: A round's record carries the observed tool version
When an executor's result reports the version of the tool it ran, the round's log line and ledger line SHALL carry it as `toolVersion=<version>`, rendered as untrusted text. The task state SHALL hold no observed version, and no version check SHALL compare one. A result that reports none SHALL leave the field out.
**Implements**: FR13, NFR-O1, NFR-R2, NFR-R3, NFR-S3, UX4 of decouple-core-from-claude

#### Scenario: An agent round's lines carry the observed version
- **WHEN** a round of an `agent-cli` stage of the agent `claude` ends with a result whose tool version is `2.1.347`
- **THEN** its log line and its ledger line carry `executor=claude@built-in role=transform` and `toolVersion=2.1.347`

#### Scenario: A judge check's ledger line carries the observed version
- **WHEN** a `judge` check of the agent `claude` ends with a result whose tool version is `2.1.347`
- **THEN** its ledger line carries `executor=claude@built-in role=verdict` and `toolVersion=2.1.347`

#### Scenario: A round that observed no version carries no field
- **WHEN** a round ends with a result that reports no tool version
- **THEN** its log line and its ledger line carry no `toolVersion` field, and the round's outcome is what it was without the field

#### Scenario: The observed version is not pinned
- **WHEN** two rounds of one task report the tool versions `2.1.332` and `2.1.347`
- **THEN** the task state's `executorVersions` carries no entry for the agent, and the second round raises no pipeline mismatch

#### Scenario: A hostile version text is neutralized
- **WHEN** a result's tool version holds a line break and a control character
- **THEN** the log line and the ledger line carry it neutralized, on one line

## MODIFIED Requirements

### Requirement: A record names the executor by its registry entry
Every record of a round or of an executor check — the log line, the ledger line, the usage
participant entry and the pending record — SHALL name the executor by the registry entry its
executor block resolved to, the name dispatch resolved, and a line that carries a version SHALL
carry that entry's describe version, which for a built-in and for an agent is `built-in`.
**Implements**: NFR-O1, FR14 of extract-agent-round-runner; FR4, NFR-R1 of decouple-core-from-claude
**Notes**: The type word of a block (`agent-cli`) and its `agent` are how a law asks for an executor; the entry an agent block resolves to is named by its `agent`; rounds recorded before this requirement keep it in their participant entries.

#### Scenario: An agent stage's round is named claude
- **WHEN** a stage whose executor block is `type: agent-cli` with `agent: claude` completes a round
- **THEN** its log line and its ledger line carry `executor=claude@built-in role=transform`, and the round's `transform` participant entry names `claude`

#### Scenario: A judge check's ledger line carries the version
- **WHEN** a `judge` check whose executor block is `type: agent-cli` with `agent: claude` ends
- **THEN** its ledger line carries `executor=claude@built-in role=verdict`, and its `verdict` participant entry names `claude`

#### Scenario: A program check's ledger line carries the described version
- **WHEN** an executor check of a `program` executor described with version `1` ends
- **THEN** its ledger line carries `executor=<name>@1 role=verdict`

#### Scenario: A built-in's version is not pinned
- **WHEN** a task's rounds ran an `agent-cli` stage and a `judge` check of the agent `claude`
- **THEN** the task state's `executorVersions` carries no entry for `claude`
