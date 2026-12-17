# Design: decouple-core-from-claude

## Context

See `proposal.md`, "Why". The facts below were read from the code on 2026-12-17.

- `StageDefinition.Executor#registryName()` in `:domain` returns `BuiltInExecutors.CLAUDE` for
  the types `AGENT_CLI` and `API`. Its callers are `ExecutorDispatch`,
  `ResumeVerificationStageExecutor`, `DeclaredExecutors`, `VerifyCheck` and `DescribedExecutors`.
- `BuiltInExecutors` holds eight names, `claude` among them, and `CHECK_NAMES`, which is the
  list without `claude`. Readers: `ExecutorRegistry`, `ExecutorDeclarations`, `ProviderAccounts`,
  `VerdictCheckRule`, `DescribedExecutors`.
- `ClaudeEntry` in `:bootstrap` builds the one agent entry, and `ExecutorRegistry.of` takes it as
  one `RegistryEntry` argument.
- `factory.agent-cli-binary` is read by `ClaudeEntry` and by `AgentCliDoctorCheck`.
- `AgentCredentials` in `adapters/agent` asks `ClaudeEnvironment` directly. Its one production
  caller is `AgentCredentialDoctorCheck`.
- `ManualRunConfiguration` hands `ClaudeSettings::validate` to the pipeline loader as the
  settings judge of every agent block.
- `IsolationArgv` in the runner writes the file `settings.json` with the content `{}` into the
  directory named by the describe's configuration-directory variable. That file is Claude's.
- The type `api` is accepted by `ExecutorBlockShape` and then refused by `ApiExecutorRule` as
  "not yet supported". The mapper also uses `ExecutorType.API` as the placeholder for an absent
  block.
- A round's result travels as `ExecutorResult` (`:executor-contract`), is mapped to the domain's
  `ExecutionResult`, and leaves through `EngineEvent.ExecutionFinished` to the log line
  (`LoggingEventListener`) and the ledger line (`RoundOutcomeLedgerWriter`).
- The test fixtures already hold a second dialect, `FakeDialect`.

Decisions taken with the operator on 2026-12-17 and treated as fixed: the manifest form
`type: agent-cli` with `agent`; no default agent; no transition period; a closed set of built-in
dialects; the operator's extra arguments are never refused; the version is shown and never
pinned; a warning only below the lower bound.

## Goals / Non-Goals

**Goals:** the ones of the proposal. At design level: every consumer of "which agents exist"
takes the answer from one owner, and the compiler or an architecture spec refuses the old ways.

**Non-Goals:** the ones of the proposal. No change to how a round is bounded, judged or
recorded apart from the one new field.

## Decisions

**D1. `agent` is the name of the registry entry.** (FR1 to FR4, NFR-R1.) Design D12 of
`extract-agent-round-runner` made an agent block resolve to one registry entry under a reserved
name, and made every record carry that name. This change keeps both and moves the choice of the
name from the core to the manifest: `StageDefinition.Executor` gains the component `agent`, and
`registryName()` answers it for an agent block. The block's Java model, its DTO, its mapper and
its rules stay the one set that serves a stage, a `judge` check and a `decisions` section.

Rules, at the tier where the sibling rule for `name` already lives: `agent` is required on an
`agent-cli` block, unknown names are listed against the known ones (`ExecutorBlockShape`, which
needs the names, see D3), and `agent` on another type is refused beside the `command` and `model`
refusals of `StageMechanismRule`.

Records do not change for the agent `claude`: a round is `claude@built-in` before and after, so
no stored record is rewritten and no task in flight sees a difference.

*Alternative zero, no key, the core keeps answering:* it costs nothing per run and it makes a
second agent impossible without a second type word.
*Alternative rejected, one key `name` for agents as for programs:* rejected by the operator. A
`name` on an agent block would be looked up among the law's `executors:` declarations by every
reader of today's rule, and `type: agent-cli` with `agent` and `model` reads unambiguously.
*Alternative rejected, `type: claude`:* the type word names the mechanism, and the three checks
keyed on the type (`model` required, `command` forbidden, settings judged) would be repeated per
agent.

**D2. The type `api` is deleted, and nothing stands for an absent block.** (FR5.) What
`ExecutorType.API` and `ApiExecutorRule` do today, and where each duty goes:

| Duty today | Where it is (`file`) | After this change |
|---|---|---|
| `api` is an accepted type word | `ExecutorBlockShape.EXECUTOR_TYPES` | deleted; `type: api` gets the existing "unknown executor" error, which lists the three types |
| an `api` stage is refused as "not yet supported" | `ApiExecutorRule`, called from the pipeline's rule set | the class is deleted; the refusal is the one above, one tier earlier |
| `model` is required for `api` | `StageMechanismRule` (`case API`) | the arm is deleted |
| `command` is forbidden on `api` | `StageMechanismRule`, `BlankMechanismFields.OTHER_TYPES` | follows `EXECUTOR_TYPES` |
| an `api` judge or decisions block "resolves to no executor" | `ExecutorRoleRule` (`case API`) | the arm is deleted |
| `api` resolves to the name `claude` | `StageDefinition.Executor#registryName` | the arm is deleted (D1) |
| the placeholder of an absent block | `StageDefinitionMapper.mapExecutor` and `mapExecutorType` (`null, default -> API`) | see below |

The placeholder is the one duty that needs a carrier. An absent stage block is already reported
by the structural tier, and an absent judge block by `mapJudgeExecutor`; the definition is then
discarded before any domain rule runs. The mapper still has to return a block for the discarded
definition. It returns a private constant of the mapper, named for what it is (an absent block),
of the type `command` with a blank command. `mapExecutorType` loses its `default` arm that
invents a type: an unknown word cannot reach it, because the structural tier refused it.

*Alternative rejected, keep `API` as an internal placeholder only:* a type constant the manifest
cannot spell and every `switch` must still answer is the escape hatch `implementation.md` item 3
names.

**D3. One catalog owns the set of agents.** (FR6, FR7, FR10, FR11, G1, G2.) A new class in
`adapters/agent`, the **agent catalog**, holds one entry per agent: the name, a factory of the
dialect over the agent's operator settings and the run's child environment, the default program
name, the settings judge, the secret names, the supported CLI versions (D9) and the version
probe (D10). It is the only production source that refers to a dialect's package.

The set of names travels to the modules that cannot see `adapters/agent` as a value of
`:domain`, `AgentNames`: a closed set of names, built once at the composition root from the
catalog. `BuiltInExecutors` keeps the seven names that are not agents. `CHECK_NAMES` is deleted,
because it equals `NAMES` once `claude` leaves.

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| The agent catalog (`adapters/agent`) | the set of agent names (`AgentNames`, `:domain`) | nothing: compiled in | `ExecutorBlockShape` (unknown agent); `ExecutorDeclarations` (a declaration under an agent's name); `ExecutorRegistry` (the same refusal as a safety net); `ProviderAccounts` (the names a `factory.provider-accounts` key may use); `DescribedExecutors` (an agent's describe version is `built-in`, shown and never pinned); the grading of `factory.agents` (D5) | `BuiltInExecutors.CLAUDE`, `BuiltInExecutors.CHECK_NAMES` and the `claude` member of `NAMES` are deleted; `VerdictCheckRule` reads `NAMES` | the type: no consumer takes a `Set<String>`. `AgentNamesOwnerSpec` (`:bootstrap`): the string `"claude"` and the identifier `Claude` appear in no production source of `:domain` and `:application`, comments stripped, both trees asserted reached |
| The agent catalog | an agent's entry (the catalog's entry type) | the run's child-environment allowlist, the agent's operator settings | the run's agent entries (the class that replaces `ClaudeEntry`); `AgentSettingsValidator` through a role interface the loader's module declares; `AgentCredentials`; `AgentCliDoctorCheck`; `AgentCredentialDoctorCheck` | `ClaudeEntry`; `ClaudeSettings::validate` in `ManualRunConfiguration`; `ClaudeEnvironment` in `AgentCredentials`; `ClaudeDialect.of` outside the catalog | the same spec: a reference to `adapter.agent.claude` appears in production sources only in the catalog and in that package, every allowlisted file asserted reached |
| `StageDefinition.Executor#registryName` | the registry name of a block (`String`, as today) | nothing | `ExecutorDispatch`, `ResumeVerificationStageExecutor`, `DeclaredExecutors`, `VerifyCheck`, `DescribedExecutors` | the `AGENT_CLI, API -> CLAUDE` arm | the compiler: the constant no longer exists |

The identity spec of the first two rows is the scenario "A second agent of the catalog is
honoured by every consumer" of `executor/agent-catalog`: the factory is assembled through its
production composition over a catalog that also holds the fake agent, and the loader, the
registry, the operator configuration, the provider accounts and the doctor each accept it. A
consumer that kept its own list fails that spec.

The loader's module (`:adapters`) cannot depend on `adapters/agent`, which depends on it. So the
loader declares a role interface for what it needs of the catalog, the names and a settings
judge per agent, and the catalog implements it. It replaces the bare `CheckSettingsValidator`
argument of `GnomishDirPipelineSource` that `ManualRunConfiguration` fills today.

A run builds an entry only for the agents its law names, read from the definition's blocks
(FR10). `ExecutorRegistry.of` takes the collection in place of the one `RegistryEntry`.

*Alternative zero, no catalog, each consumer asks the dialect it needs:* that is today's shape
with one agent, and it is the six leaks listed in Context.
*Alternative rejected, discovery through `ServiceLoader`:* the tracker's shape. ADR 0020 keeps
built-in executors a closed set compiled into the core, and the operator decided against
dialects as plug-ins (NG3).
*Alternative rejected, an enum of agents in `:domain`:* the core would name every agent, which
is what G1 removes.

**D4. Each agent's credentials come from its own entry.** (FR11, NFR-S1.) A round's grant is
already computed from the describe of the round's dialect (`AgentRound.credentials`), so a round
of one agent cannot receive what only another declares. What changes is the doctor: the
credential check runs once per agent the law names and reads the entry's secret names.

*Alternative rejected, one check over the union of every agent's secrets:* it reports "present"
when the secret of an agent the law does not name is the only one set.

**D5. `factory.agents.<name>` replaces `factory.agent-cli-binary`.** (FR8, FR9, NFR-O3, NFR-S2.)
The block holds `binary` and `extra-args`, at the level `factory.agent-cli-binary` has today.
The key and its default (`FactoryPropertyDefaults.DEFAULT_AGENT_CLI_BINARY`, the word `claude`)
are deleted from `FactoryProperties`; the default program of an agent is its name, owned by the
catalog. The names under `factory.agents` are graded at startup against `AgentNames`, as
`ProviderAccounts` grades its keys.

The runner hands the program and the extra arguments to the dialect with the request, and the
dialect places the arguments where it documents. The runner then appends the policy-disabling
flags last, as `IsolationArgv.appendedTo` does today. That order is not a refusal: every
argument of the operator is passed. It only keeps a flag of the operator from being followed by
nothing of the factory's.

*Alternative zero, no operator block:* the program is then always the agent's name on `PATH`,
and an operator with the CLI in a non-standard place has no setting. The existing key shows the
need is real.
*Alternative rejected, the runner appends the extra arguments itself:* where an argument may
stand is the CLI's grammar, and a CLI that takes a positional prompt needs them before it.
*Alternative rejected, an `env` key per agent:* `factory.sandbox.env-passthrough` already
carries variables into a round.

**D6. The names in the dialect's package say whose they are.** (FR6.) Seven classes of the
package `adapter.agent.claude` carry names that claim the whole agent layer: `AgentEvent`,
`AgentCommandLine`, `AgentProgressEmitter`, `AgentRoundResultExtractor`,
`AgentInvocationOptions`, `TokenUsageMapper`, `ToolTraceBuilder`. Each gains the prefix `Claude`.
The javadoc outside the package that links to them (`AgentProgressEvent`, `ToolUsageAggregator`,
`CompositeAgentProgressListener`, `LoggingAgentProgressListener`, `JudgeVerdictExtractor`,
`MidRoundPushListener`) is reworded to name the dialect contract, not a class of one dialect.

*Alternative rejected, leave the names:* a second dialect would then hold its own `AgentEvent`
beside this one.

**D7. A dialect declares its round files, and the round's directory is the configuration
directory.** (FR12, NFR-S4.) `AgentDialect.render` takes the request and the round's directory as
a value that answers the path of a named file and performs no I/O. It returns the arguments, the
standard input and the files, each a one-segment name with its content. The runner creates the
directory under the environment's scratch root, places the files through the environment's own
file write, and sets the describe's configuration-directory variable to that directory. This is
the directory `IsolationArgv.variables` creates today; the constants `SETTINGS_FILE` and
`SETTINGS` leave the runner, and the Claude dialect declares `settings.json` itself.

What varies per round is the directory's path and, for a role with an answer schema, the
schema. Everything else a dialect could want there is constant, and a dialect may hold it as a
constant.

*Alternative zero, no files, arguments only:* enough for Claude, whose flags take inline JSON.
It leaves the runner writing Claude's settings file, and it cannot serve a CLI whose flags take
only paths.
*Alternative rejected, a second directory for files beside the configuration directory:* two
per-round directories with one lifetime, and the known second dialect keeps its profile file in
its configuration directory.
*Alternative rejected, placeholders in the arguments that the runner substitutes:* a second
small language, and a path that happens to hold the placeholder's text.

**D8. The observed version is a field of the result, beside the executor's name.** (FR13,
NFR-O1, NFR-R2, NFR-S3.) The dialect gains one method that answers the CLI version the round's
events carry, or nothing. The runner writes it into the result as `toolVersion`, an optional
field of `ExecutorResult`. The mapping to the domain's `ExecutionResult`
(`ProgramResultMapping`, `ProgramCompletedAnswer`) carries it,
`EngineEvent.ExecutionFinished` and `CheckOutcome` carry it, and `LoggingEventListener` and
`RoundOutcomeLedgerWriter` render it as `toolVersion=<version>`. `RoundExecutor` is not touched:
its version stays the describe's, `built-in` for an agent, and the task's `executorVersions`
stays on described programs.

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| The dialect's version method, written into the result by the runner | the observed tool version (`UntrustedText`, optional) | the round's parsed events | the runner's result (completed and failed alike); the mapping to `ExecutionResult`; `ExecutionFinished` and `CheckOutcome`; `LoggingEventListener`; `RoundOutcomeLedgerWriter`; the infrastructure reason (D9) | none: the value did not exist. D12 of `extract-agent-round-runner` promised it through `externalize-claude-executor`, withdrawn by NG2 | the type: an `UntrustedText` cannot reach a log line except through its log exit. Identity spec: the scenario "An agent round's lines carry the observed version" on the packaged jar, where the version in the line equals the one in the replayed stream |

The wire contract allows the new field: both sides ignore unknown fields, so a program built
against the current contract is unaffected, and a program may report the field too.

*Alternative zero, no version in the records:* an operator who reads a failed round cannot tell
whether the CLI changed under the factory, which is the first question after a CLI update.
*Alternative rejected, the observed version replaces `built-in` in `claude@built-in`:* the
describe is answered before any round, and a describe version is pinned for programs. D12 of
`extract-agent-round-runner` records why a pinned agent version would be a pipeline mismatch for
every task in flight.
*Alternative rejected, a progress event only:* it reaches the log and not the ledger.
*Alternative rejected, a version probe per round:* a process launch per round (NFR-P1). NG7
names who must revisit this.

**D9. A dialect declares the versions it supports, and only the lower bound warns.** (FR14,
NFR-O2, NFR-O4.) Each catalog entry carries two versions: the lowest the dialect supports and
the newest it was tested with. For Claude both are read off the committed reference streams,
which were recorded with 2.1.312 and 2.1.332, and a spec keeps the constants equal to the
streams. The runner compares the observed version with the lower bound and raises one warning
event of the event catalog. A version above the tested one is shown and raises nothing. A text
that is no dotted number is shown and raises nothing. The reason of a `failed/infrastructure`
agent round names the observed version, or says none was observed, and both declared versions.

Rules for a dialect that must serve several version ranges, recorded here so the next dialect
inherits them: a branch by version appears only after a real break; each branch has its own
recorded stream in the contract suite; a branch is deleted when the lower bound rises past it;
and where the CLI announces its capabilities, the dialect reads those and not the number.

*Alternative rejected, a warning for any untested version:* decided against on 2026-12-17. The
CLI is released every few days, so the warning would be permanent, and a permanent warning is
not read.
*Alternative rejected, refuse a round below the lower bound:* the factory never pins the CLI;
the operator owns what is installed.

**D10. The doctor probes the program's version on the host.** (FR17, UX3.) A catalog entry
carries the arguments of the version probe and a reader of its output. `AgentCliDoctorCheck`
runs once per agent the law names: it resolves the program as today, runs the probe through the
same host launch assessment, and prints one line. Measured on 2026-12-17, macOS:
`claude --version` prints `2.1.347 (Claude Code)`. The line is the program's own text and does
not depend on the platform; the reader takes the first dotted number of the first line.

*Alternative rejected, no probe, the doctor shows only where the program resolves:* the
installed version is then known only after the first paid round.

**D11. One contract suite, run by two dialects.** (FR16, G5.) The suite is an abstract Spock
spec in `:test-fixtures`, beside `FakeDialect`. A subclass supplies the dialect, its recorded
streams and its declared options. Its features state what the runner relies on, each written
from the runner's code and not from the Claude specs:

- the describe declares at least one isolation means, or the runner refuses the round;
- the rendered arguments are not empty, and every round file's name is one segment;
- a line the dialect does not recognise yields no event (an unknown event, unknown fields, a
  torn line, plain text);
- usage, answer, status and the observed version do not throw on an empty stream;
- an exit with no result event maps to `failed/infrastructure`;
- every role the describe lists has an answer form;
- replaying a recorded completed stream yields a completed status and the recorded usage.

Options a subclass declares, in the manner of the Hadoop file-system contract: whether the
stream carries a version, whether answers are schema-enforced, whether the dialect declares
round files. A gate spec in `:bootstrap` lists the catalog's agents and fails when one has no
subclass.

*Alternative zero, no shared suite, each dialect keeps its own specs:* the runner's
expectations then live in the head of whoever wrote the first dialect.
*Alternative rejected, extract the suite from the Claude specs:* it would encode Claude's
accidents. The fake dialect, with its different event format, is what keeps the suite honest
before a second production dialect exists.

**D12. The reference recipe takes a list.** (FR18.) `docs/examples/sandbox-image/Dockerfile`
replaces the build argument `AGENT_CLI_PACKAGE` by `AGENT_CLI_PACKAGES`, a space-separated list
whose default is the Claude package, and installs every entry. An entry may pin a version as
`name@version`. The recipe's README says that an agent which keeps state in its own home
directory needs that directory declared with `gnomish-home-dir`.

*Alternative rejected, one build argument per agent:* the recipe would name every agent the
factory knows.

**Sync surfaces.** The scout found three surfaces.

- The row `RoundTimeout` and `AgentSettingsValidator` of `docs/sync-pair-registry.md` (accepted
  `roundTimeout` shapes). This change edits `AgentSettingsValidator`: it judges a block against
  the schema of the agent the block names. What the pair keeps in step does not change. Task 3.4
  checks the row's text against the code as built and corrects it.
- The row `ExecutionResult` (`:domain`) and the status types of `:executor-contract` (the closed
  status taxonomy). This change adds one optional field to both result types and no status, so
  the taxonomy the row keeps in step is untouched. The wire result is mapped to the domain's in
  the `program` package of `adapters/agent` (`ProgramResultMapping`, `ProgramCompletedAnswer`),
  which both a program's and an agent's rounds go through, and that mapping carries the new
  field (D8).
- `HostRoundEnvironmentSource` and `SandboxRoundEnvironmentSource` carry a `Kept in sync with`
  marker. This change does not touch the round environment contract they keep in step.

The change adds no parallel implementation: one catalog, one runner, one mapper, one suite. The
version comparison of D9 has two consumers, the runner and the doctor, and one implementation
that both call.

**Deferrals of archived proposals.**

- NG1 of `extract-agent-round-runner` (the Claude dialect as an external program) named a
  follow-up, not a condition. Judged against this change: withdrawn by the operator, recorded as
  NG2 of this proposal. Its one promised gain, the CLI version in the records, is taken up
  (D8).
- NG4 of `extract-agent-round-runner` and NG1 of `fix-operator-blockers` (isolating repo-local
  agent policy files): not met by this change, which moves the owner of the round's
  configuration file and changes nothing about what is isolated. Restated as NG11.
- NG2 of `add-sandbox-base-image` (no agent CLI in a published image): still holds. D12 changes
  the recipe, not the base.

## Risks / Trade-offs

- Every stage manifest of every fixture changes. → One sweep task with a grep that must end
  empty (task 2.6), before the rule that requires the key is switched on in the loader's specs.
- The fake agent in a fixture catalog could leak into production. → The catalog's production
  constructor takes no argument; the fixture catalog is built by a named factory in
  `:test-fixtures`, and `AgentNamesOwnerSpec` scans production sources only.
- The file split of `RegistryEntry`, `ExecutorRegistry` and the doctor checks may push a class
  over the size limit. → The class that replaces `ClaudeEntry` is an instance holding the
  catalog and the run's equipment as fields, per the fields-into-parameters clause of
  `process-invariants.md`.
- An operator's extra argument turns off what the dialect relies on (output format, for
  example). → Not prevented, by decision (NG5). The round fails as it would for any broken CLI
  invocation, and the round's line shows the arguments (NFR-O3).
- The lower bound of Claude is the oldest recorded stream, not the oldest version that works. →
  That is the honest statement of what was tested. The warning costs one line.
- A secret in `extra-args` would be shown in a log line. → The operator guide says that
  credentials never go into arguments; `factory.sandbox.env-passthrough` and the secrets
  provider are the places for them.

## Migration Plan

One release, no transition (NG4). An operator adds `agent: claude` to every `agent-cli` block of
the pipeline law, and replaces `factory.agent-cli-binary: <path>` by
`factory.agents.claude.binary: <path>`. A factory started without either step stops at load or
at the configuration report with the ordinary error. Rolling back means the previous release and
the previous manifests; no stored record changes shape, except that a newer ledger line may hold
a `toolVersion` field an older reader ignores.

## Operator follow-up decisions

**D13. This repository's own manifests gain `agent: claude` when the pinned factory moves.**
(NG9.) The stage manifests under `.gnomish/stages/` run the released factory that
`GNOMISH_VERSION` pins. Once the pin names a release that contains this change, each
`executor:` block of type `agent-cli` in those manifests, a stage's, a `judge` check's and a
`decisions` section's, gains the line `agent: claude` directly under its `type: agent-cli` line.
Nothing else in them changes. What the branch verifies in the edit's place: the fixtures and
`docs/reference-pipelines.md` carry the new form and load (task 2.6).

**D14. The stage-description rule names the agent.** `.claude/rules/stage-description.md` lists
what a stage's Mechanism section states. Item 5 of its "Required sections" becomes:

> 5. **Mechanism** — executor type (`agent-cli` / `program` / `command`), the agent's name for
>    an `agent-cli` executor, model and settings, workspace requirements

The quoted line keeps the dash the rule's list already uses for every item. Nothing else in the
rule changes. What the branch verifies in the edit's place: the loader's specs refuse an
`agent-cli` block without `agent` (task 2.3).
