# Proposal: decouple-core-from-claude

## Why

The factory runs one agent CLI, and the core knows which one. A stage that declares
`type: agent-cli` never says which agent it wants: the domain model answers `claude` for it
(`StageDefinition.Executor#registryName()`). The composition root builds exactly one agent entry.
The operator has one setting for one binary, `factory.agent-cli-binary`, whose default is the
word `claude`. The doctor asks the Claude dialect directly which secrets an agent needs. The
round runner itself writes Claude's `settings.json` into the round's configuration directory.

The operator wants the factory to work with a second agent CLI, OpenAI Codex, as it works with
Claude. That is not possible while the core answers "which agent" itself. This change makes the
answer explicit and moves every piece of Claude knowledge into the Claude dialect. It also
extends the dialect contract with the three things a second dialect is known to need: files the
runner places for a round, the CLI version a round observed, and one contract suite every dialect
passes. The Codex dialect is the next change and adds no core work of its own.

The change also settles what an earlier change left open. `extract-agent-round-runner` promised
that the CLI's own version would appear in the records once the Claude dialect moved out of the
factory's process (its NG1). The operator decided not to move it out, so the version needs
another way into the record.

## What Changes

- **ADDED** **BREAKING** (manifest): an `agent-cli` executor block names its agent with the key
  `agent`: `executor: {type: agent-cli, agent: claude, model: …}`. The key is required. No agent
  is the default. The same block serves a stage, a `judge` check and a `decisions` section.
- **REMOVED** **BREAKING** (manifest): the executor type `api`. It never ran a round. `type: api`
  becomes an unknown executor type.
- **ADDED**: an **agent catalog**, the one place that knows which agents exist. It maps an agent's
  name to its dialect, its default program name, its settings schema and its secret names. No
  source outside the catalog refers to a dialect.
- **ADDED** (operator configuration): a block per agent, `factory.agents.<name>`, with the keys
  `binary` and `extra-args`.
- **REMOVED** **BREAKING** (operator configuration): `factory.agent-cli-binary`. It becomes a key
  no component defines.
- **MODIFIED**: the executor registry holds one entry for each agent the pipeline law names, and
  none for an agent it does not name.
- **MODIFIED**: `gnomish doctor` checks the program and the credential of each agent the law
  names, and reports the installed CLI version beside the versions the dialect was tested with.
- **ADDED** (dialect contract): a dialect declares the files a round needs, and the runner places
  them. The Claude dialect declares its own configuration file, which the runner wrote for it
  until now.
- **ADDED** (dialect contract): a dialect reports the CLI version a round observed. The factory
  shows it in the round's records and never pins it. A version below the dialect's declared lower
  bound is warned about. A version above the tested one is only shown.
- **ADDED**: one contract suite that every dialect passes, over the dialect's own recorded
  streams.
- **MODIFIED**: the reference recipe of the sandbox image installs the agent CLIs the operator
  lists.

Old forms get the ordinary errors: an `agent-cli` block without `agent` is a missing field, and
`factory.agent-cli-binary` is an undefined key. There is no transition period and no hint in
code. The release notes carry the two steps.

## Capabilities

### New Capabilities

- `executor/agent-catalog`: which agents the factory knows, what the catalog holds for each, and
  the rule that nothing outside it names an agent.

### Modified Capabilities

- `pipeline/pipeline-config`: the executor block gains `agent`; the type `api` leaves the sanity
  rules; an agent block resolves to the registry entry its `agent` names.
- `pipeline/stage-engine`: the scenarios of "A record names the executor by its registry entry"
  name the agent; a round's record carries the observed tool version.
- `executor/agent-executor`: the registry holds one agent executor per agent the law names.
- `executor/agent-round-runner`: the dialect contract gains round files, the observed CLI
  version, the lower-bound warning, tolerant reading and the shared contract suite.
- `executor/claude-dialect`: the dialect declares its configuration file and reports its CLI
  version.
- `executor/wire-contract`: a result may carry the version of the tool the executor ran.
- `operator/operator-configuration`: the block `factory.agents.<name>`.
- `cli/operator-doctor`: the agent checks run per named agent and report the CLI version.
- `sandbox/sandbox-base-image`: the reference recipe installs a list of agent CLIs.

## Goals

- **G1**: The modules `:domain` and `:application` name no agent. An architecture spec proves it.
- **G2**: Adding an agent means adding its dialect package and one catalog entry. No other
  production source changes.
- **G3**: A manifest says which agent runs every agent round. Nothing is defaulted.
- **G4**: A round's record tells which CLI version ran it.
- **G5**: The dialect contract holds what the Codex dialect is known to need, so that the next
  change adds a dialect and no core work.

## Non-Goals

- **NG1**: The Codex dialect itself. This change adds no second production dialect. The fake
  dialect of the test fixtures is the second implementation the contract suite runs against.
- **NG2**: Moving the Claude dialect out of the factory's process. This withdraws NG1 of
  `extract-agent-round-runner` (`externalize-claude-executor`), by the operator's decision of
  2026-12-17. The name `claude` stays reserved for the dialect. What that non-goal promised, the
  CLI's version in the records, is delivered here in another way (FR13).
- **NG3**: Dialects as plug-ins. The set of agents is closed and compiled in. A third party
  connects a tool through the external program contract.
- **NG4**: A transition period for the old manifest form and the old operator key.
- **NG5**: Refusing an operator's extra argument that contradicts a dialect's own flag. The
  operator's settings are the operator's responsibility. The factory shows them.
- **NG6**: Operator keys that only one dialect reads, such as a configuration file for Codex.
  Pickup: the change that adds the dialect that reads the key adds it under
  `factory.agents.<name>`.
- **NG7**: A version probe inside a box. The round's record shows the version a round observed in
  its stream. `gnomish doctor` probes the program on the host only. Pickup: the change that adds a
  dialect whose stream carries no version must give that dialect another source for a round's
  version.
- **NG8**: A role check per agent at load. Every dialect of this change serves the three roles.
  Pickup: the change that adds a dialect which does not serve one of the roles `transform`,
  `verdict` and `decision` must refuse such a block at load from the dialect's describe.
- **NG9**: Rewriting this repository's own manifests under `.gnomish/`. They run a pinned
  released factory and are the operator's to edit (`.claude/rules/rule-edits.md`).
- **NG10**: Renaming the Claude-specific folders of the published base image
  (`/etc/claude-code`, `~/.claude`). The base ships no agent CLI, and a recipe declares the
  folders of any other agent it installs.
- **NG11**: Isolating repo-local agent policy files in the working copy. NG4 of
  `extract-agent-round-runner` and NG1 of `fix-operator-blockers` deferred it; this change moves
  the owner of the round's configuration file and does not change what is isolated. The pickup
  condition is unchanged.

## Users & Scenarios

- **U1 (pipeline author)**: writes `executor: {type: agent-cli, agent: claude, model: …}` in a
  stage manifest, in a `judge` check and in a `decisions` section, and reads a located error when
  the key is missing or names an agent the factory does not know.
- **U2 (operator)**: installs the agent CLI in a non-standard place and sets
  `factory.agents.claude.binary`. `gnomish doctor` reports where the program resolves, its
  version and the versions the dialect was tested with.
- **U3 (operator, upgrading)**: starts the new factory with an old manifest or the old key and
  reads the ordinary error that names the field or the key.
- **U4 (operator, after a CLI update)**: reads a failed round's line and sees which CLI version
  ran it, and whether that version is below the dialect's lower bound.
- **U5 (dialect author)**: adds a dialect package and a catalog entry, runs the contract suite
  over the dialect's recorded streams, and changes no other production source.

## Requirements

### Functional

- **FR1**: An executor block of type `agent-cli` SHALL carry the key `agent`. Its value SHALL be
  the name of an agent the catalog knows. A missing key and an unknown name SHALL each be a
  located load error; the error for an unknown name SHALL list the known agents.
- **FR2**: The key `agent` SHALL be a located load error on a block of any other type.
- **FR3**: The rules of FR1 and FR2 SHALL apply alike to a stage's block, a `judge` check's block
  and a `decisions` section's block, through the one mapper and the one rule set.
- **FR4**: An agent block SHALL resolve to the registry entry named by its `agent`. Every record
  that names an executor SHALL carry that name. A law that declares an executor under an agent's
  name SHALL be refused at load.
- **FR5**: The executor type `api` SHALL NOT exist. A block that declares it SHALL get the load
  error of an unknown executor type.
- **FR6**: One catalog SHALL hold, for each agent: the dialect, the default program name, the
  settings schema and the names of its secrets. No production source outside the catalog and the
  dialect's own package SHALL refer to a dialect, and the modules `:domain` and `:application`
  SHALL name no agent.
- **FR7**: The settings of an agent block SHALL be checked against the schema of the agent it
  names.
- **FR8**: The operator MAY set `factory.agents.<name>.binary` and
  `factory.agents.<name>.extra-args`. Without `binary` the program SHALL be the agent's name,
  resolved on the `PATH` a round receives. A block for a name the catalog does not know SHALL be
  a configuration violation that lists the known agents. `factory.agent-cli-binary` SHALL be a
  key no component defines.
- **FR9**: The factory SHALL pass the operator's extra arguments to the agent CLI at the place
  the dialect documents, and SHALL NOT refuse any of them.
- **FR10**: A run SHALL register one agent executor for each agent the pipeline law names, and
  SHALL neither look up the program nor require a credential of an agent the law does not name.
- **FR11**: The credentials an agent round receives, and the credential `gnomish doctor` checks,
  SHALL be those the named agent's dialect declares.
- **FR12**: A dialect SHALL declare the files a round needs, each by a name and its content. The
  runner SHALL place them in the round's own directory before the launch. The dialect SHALL learn
  each file's path without touching the disk. The runner SHALL write no file of its own choosing
  for a dialect.
- **FR13**: A dialect SHALL report the CLI version a round observed, when the round's stream
  carries one. The factory SHALL show it in the round's log line and ledger line and SHALL never
  pin it: no task state holds it and no version check compares it.
- **FR14**: A dialect SHALL declare the lowest CLI version it supports and the newest it was
  tested with. A round whose observed version is below the lower bound SHALL raise a warning. A
  version above the tested one SHALL raise none.
- **FR15**: A line the dialect cannot read, whether an unknown event or a line that is no
  complete record, SHALL never fail a round by itself.
- **FR16**: Every dialect SHALL pass one contract suite, written from what the runner relies on,
  over the dialect's own recorded streams. A dialect SHALL declare where it differs through the
  suite's declared options, never by skipping a feature.
- **FR17**: `gnomish doctor` SHALL report, for each agent the law names: where its program
  resolves, on a host-bound pipeline; its installed version beside the tested versions; and the
  presence of one of its credentials, on a container-bound pipeline.
- **FR18**: The reference recipe of the sandbox image SHALL install each agent CLI package the
  operator lists.
- **FR19**: The release notes SHALL name the two operator steps: add `agent` to every `agent-cli`
  block, and move `factory.agent-cli-binary` to `factory.agents.<name>.binary`.

### Non-Functional: Performance

- **NFR-P1**: The change SHALL add no process launch to a round. The observed version is read
  from the stream the round already produces.

### Non-Functional: Reliability

- **NFR-R1**: Records written before this change SHALL keep their meaning without a rewrite. An
  agent round of the agent `claude` is recorded as `claude@built-in` before and after.
- **NFR-R2**: A task in flight across the upgrade SHALL NOT see a pipeline mismatch because of
  the observed version: it is no part of the task state.
- **NFR-R3**: A round whose stream carries no version SHALL complete as it does today, with the
  version absent from its records.

### Non-Functional: Observability

- **NFR-O1**: A round's log line and ledger line SHALL carry the observed version as
  `toolVersion=<version>` when one was observed.
- **NFR-O2**: The reason of an agent round that failed as `infrastructure` SHALL name the
  observed version, or say that none was observed, and the dialect's tested versions.
- **NFR-O3**: When the operator sets a program or extra arguments for an agent, the round's log
  line and the doctor's line SHALL show them.
- **NFR-O4**: The lower-bound warning SHALL be an operator event of the event catalog, with the
  agent, the observed version and the lower bound.

### Non-Functional: Security

- **NFR-S1**: A credential of one agent SHALL NOT reach a round of another agent.
- **NFR-S2**: The flags that disable repo-local policy sources SHALL stay the last arguments of
  every agent launch, after the operator's extra arguments.
- **NFR-S3**: The observed version is text the CLI wrote. It SHALL be carried and rendered as
  untrusted text everywhere.
- **NFR-S4**: A round file's name SHALL be one path segment. A name with a separator or a
  relative step SHALL be refused before anything is written.

### Non-Functional: Cost

- **NFR-C1**: The change SHALL add no model call. The contract suite and every new spec run on
  recorded streams.

## Operator Experience Criteria

- **UX1**: A manifest without `agent` fails with one located error that names the stage, the
  field `executor.agent` and nothing else.
- **UX2**: An unknown agent name fails with a located error that lists the agents the factory
  knows.
- **UX3**: `gnomish doctor` prints one line per named agent, in the form
  `claude resolves to /opt/claude/bin/claude, version 2.1.347, tested 2.1.312 to 2.1.332`.
- **UX4**: A round's line reads `executor=claude@built-in role=transform toolVersion=2.1.347`.
- **UX5**: The operator guide documents, per dialect, where the extra arguments are placed and
  which flags the dialect itself sets.

## Success Metrics

- **M1**: `grep -rn "Claude\|\"claude\"" domain/src/main application/src/main`, comments
  stripped, prints nothing, and the architecture spec that holds the scan is green.
- **M2**: Outside `adapters/agent/.../claude` and the catalog, no production source imports the
  package `adapter.agent.claude`. The same spec holds this scan.
- **M3**: The contract suite runs against two dialects, the Claude dialect and the fake dialect,
  with every feature executed for both.
- **M4**: `grep -rn "agent-cli-binary\|agentCliBinary\|ExecutorType.API\|ApiExecutorRule"` over
  the production and test sources prints nothing.
- **M5**: The root `./gradlew check` is green.

## Open Questions

None. The decisions taken with the operator on 2026-12-17 are recorded in `design.md`.

## Impact

- **Code**: `:domain` (`pipeline`, `engine`), `:application` (`FactoryProperties`,
  `ProviderAccounts`, the event listener and the ledger writer), `:adapters` (the pipeline
  loader), `adapters/agent` (the runner, the Claude dialect, the new catalog),
  `:executor-contract` (one optional result field), `:bootstrap` (the registry, the doctor
  checks, the composition), `:test-fixtures` (the fake dialect, the contract suite).
- **Manifests**: every stage manifest of every test fixture and of `docs/reference-pipelines.md`
  gains `agent`.
- **Docs**: `README.md`, the operator guide, the adapter author guide, the glossary, the release
  notes, the reference recipe under `docs/examples/sandbox-image/`.
- **Operators**: two steps, named in the release notes (FR19).
- **Other open changes**: none modifies a requirement this change modifies.
  `add-sandbox-cloud-executor` and `add-vault-secrets-provider` mention the old operator key or
  the old block form only in prose; task 9.3 sweeps the unarchived changes for them.
