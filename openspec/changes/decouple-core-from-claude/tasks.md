# Tasks: decouple-core-from-claude

Per-task verification follows `.claude/rules/verification-scope.md`: compile and format the
touched modules, run the named specs, mutate the task's own classes with `-PpitScope`, and run
the root `check` once, in group 10. Every new scenario gets its marker
`// Scenario: <spec-id> / <title>` in the task that writes its test. Every task that wires a
single-owner mechanism ends its report with the sweep it ran, per
`.claude/rules/implementation.md`.

## 1. The executor block in the domain

- [ ] 1.1 (FR1, FR4; design D1) Add the component `agent` to `StageDefinition.Executor` and make
      `registryName()` answer it for an `AGENT_CLI` block. Write the spec first: an agent block
      resolves to the name its `agent` holds; a `program` and a `command` block resolve as
      today. Callers that must keep compiling and behaving: `ExecutorDispatch`,
      `ResumeVerificationStageExecutor`, `DeclaredExecutors`, `VerifyCheck`,
      `DescribedExecutors`. Verify: the specs of `StageDefinition` and `DescribedExecutors` by
      name, and `:domain:pitestVerifyAllKilled -PpitScope` over the classes changed.
- [ ] 1.2 (FR5; design D2) Delete the type `api`, duty by duty as the table of D2 lists them:
      `ExecutorType.API`; `ApiExecutorRule` and its call in `PipelineValidator`; the `API` arms
      of `StageMechanismRule` and `ExecutorRoleRule`; the `AGENT_CLI, API` arm of
      `registryName`. Add to `StageMechanismRule` the refusal of `agent` on a `program` and a
      `command` block (FR2). Verify: the specs of the three rules by name;
      `grep -rn "ExecutorType.API\|ApiExecutorRule\|case API" --include='*.java' --include='*.groovy' .`
      outside `build/` prints nothing.
- [ ] 1.3 (FR6; design D3, first table row) Add the value `AgentNames` to `:domain`: a closed
      set of agent names with a membership question and a sorted listing. Delete
      `BuiltInExecutors.CLAUDE` and `CHECK_NAMES`, remove `claude` from `NAMES`, and make
      `VerdictCheckRule` read `NAMES`. Give `DescribedExecutors` the agent names, so that an
      agent's name answers the version `built-in` and is never pinned. Verify: the specs of
      `BuiltInExecutors`, `VerdictCheckRule` and `DescribedExecutors` by name, the feature
      "A built-in's version is not pinned" among them; `grep -rn "CHECK_NAMES\|BuiltInExecutors.CLAUDE" .`
      outside `build/` prints nothing.

## 2. The loader

- [ ] 2.1 (FR1, FR3; design D1, D2) Add `agent` to `ExecutorDto` and carry it through
      `StageDefinitionMapper.mapExecutor`, for a stage's block, a `judge` check's and a
      `decisions` section's. Replace the `api` placeholder of an absent block by the mapper's
      private constant of D2, and remove the `default` arm of `mapExecutorType` that invents a
      type. The key is accepted and not yet required. Verify: the mapper's specs by name, with a
      feature for each of the three block sites.
- [ ] 2.2 (FR1; design D1) Sweep every manifest fixture: each `agent-cli` block gains
      `agent: claude` directly after its type. The sweep covers the inline manifests of the
      specs (about 125 files under `src/test/groovy`), the files under `src/test/resources` and
      `test-fixtures`, `docs/reference-pipelines.md`, and the manifest examples of the guides.
      It does not touch `.gnomish/`. Verify: a script that lists every `type: agent-cli` (and the
      flow form `type: agent-cli,`) whose block holds no `agent` prints nothing outside
      `.gnomish/` and `openspec/`; the specs of `:adapters` run green.
- [ ] 2.3 (FR1, FR2, FR3, FR5, UX1, UX2; design D1, D3) Declare in the loader's module the role
      interface for what the loader needs of the catalog: the agent names and a settings judge
      per agent. Make `ExecutorBlockShape` require `agent` on an `agent-cli` block and refuse an
      unknown name with the known agents listed, remove `api` from `EXECUTOR_TYPES`, and let
      `BlankMechanismFields.OTHER_TYPES` follow. Make `ExecutorDeclarations` refuse a declaration
      under an agent's name. `GnomishDirPipelineSource` takes the role interface in place of the
      bare `CheckSettingsValidator` for agent settings. Verify: the specs of `ExecutorBlockShape`,
      `ExecutorDeclarations` and the pipeline source by name, covering the scenarios of
      "An agent block names its agent" and "The executor type api is unknown".
- [ ] 2.4 (FR7; design D3) Make `AgentSettingsValidator` judge each agent block against the
      schema of the agent it names, for the three block sites. Verify: its spec by name, with a
      fixture of two agents whose schemas differ, and the scenario "An agent's settings are
      checked against its own schema".

## 3. The agent catalog

- [ ] 3.1 (FR6, G2; design D3) Add the agent catalog to `adapters/agent` with its entry type:
      name, dialect factory, default program name, settings judge, secret names. It implements
      the loader's role interface of task 2.3 and answers the `AgentNames` of task 1.3. It holds
      one entry, `claude`. Add the named factory of a fixture catalog with the fake agent to
      `:test-fixtures`. Verify: the catalog's spec by name, with the scenario "The catalog lists
      Claude".
- [ ] 3.2 (FR11, NFR-S1; design D4) Make `AgentCredentials` answer per agent from the catalog
      entry, and remove its reference to `ClaudeEnvironment`. Verify: `AgentCredentialsSpec` by
      name; the scenario "A round does not receive another agent's secret" on the runner with the
      fixture catalog.
- [ ] 3.3 (FR6; design D6) Rename the seven classes of the package `adapter.agent.claude` to
      carry the prefix `Claude`: `AgentEvent`, `AgentCommandLine`, `AgentProgressEmitter`,
      `AgentRoundResultExtractor`, `AgentInvocationOptions`, `TokenUsageMapper`,
      `ToolTraceBuilder`, with their specs. Reword the javadoc that links to them from outside
      the package: `AgentProgressEvent`, `ToolUsageAggregator`, `CompositeAgentProgressListener`,
      `LoggingAgentProgressListener`, `JudgeVerdictExtractor`, `MidRoundPushListener`. Verify:
      `:adapters:agent:compileTestGroovy` and the package's specs;
      `grep -rn "adapter.agent.claude" --include='*.java' .` outside `build/` hits only the
      package itself and the catalog.
- [ ] 3.4 (design, "Sync surfaces") Check the row `RoundTimeout` and `AgentSettingsValidator` of
      `docs/sync-pair-registry.md` against the code as built after task 2.4, and correct its
      text, class paths included. Verify: both class paths in the row exist.

## 4. Operator configuration

- [ ] 4.1 (FR8; design D5) Remove `agentCliBinary` from `FactoryProperties` (every constructor
      that carries it) and `DEFAULT_AGENT_CLI_BINARY` from `FactoryPropertyDefaults`. Add the map
      `factory.agents`, each value holding `binary` and `extra-args`, at the level the removed
      key had. Grade the names against `AgentNames` at startup, as `ProviderAccounts` grades its
      keys: an unknown name is a violation listing the known agents. Verify: the properties'
      specs by name, with the five scenarios of "Each agent is configured under its own name";
      `grep -rn "agentCliBinary\|agent-cli-binary\|AGENT_CLI_BINARY" --include='*.java' --include='*.groovy' .`
      outside `build/` prints nothing.
- [ ] 4.2 (FR6; design D3) Make `ProviderAccounts.problems` take the names of the agents from
      `AgentNames` beside the built-in names and the law's declarations. Verify:
      `ProviderAccounts`' spec by name: a key under an agent's name is accepted, a key under an
      unknown name lists the agents among the executors the factory knows.

## 5. The run's wiring and the doctor

- [ ] 5.1 (FR4, FR10; design D3) Replace `ClaudeEntry` by a class that holds the catalog and the
      run's equipment as fields and builds one agent entry for each agent the law names.
      `ExecutorRegistry.of` takes the collection in place of the one `RegistryEntry`, and its
      safety net refuses a declaration under an agent's name. `ExecutorAdapterSelector` and
      `ManualRunConfiguration` take everything agent-specific from the catalog. Verify:
      `ExecutorRegistryEntrySpec`, `ExecutorRegistryOwnerSpec` and `ClaudeRoundJarE2eSpec` by
      name, the scenario "An agent the law does not name is not registered" among them.
- [ ] 5.2 (FR17; design D4) Make `AgentCliDoctorCheck` and `AgentCredentialDoctorCheck` run once
      per agent the law names: the program from `factory.agents.<name>.binary` or the agent's
      name, the credential from the agent's entry. Verify: both checks' specs by name, with a law
      of two agents, and the scenario "Two named agents get a line each".
- [ ] 5.3 (FR6, G1; design D3) Write `AgentNamesOwnerSpec` in `:bootstrap`: no identifier
      holding `Claude` and no string literal `claude` in the production sources of `:domain` and
      `:application`, comments stripped; a reference to a dialect's package only in the catalog
      and that package; every scanned tree and every allowlisted file asserted reached. Show it
      red against a planted reference before it is green. Verify: the spec by name (metrics M1,
      M2).
- [ ] 5.4 (FR6; design D3, identity spec) Write the identity spec: the factory assembled through
      its production composition over the fixture catalog accepts the fake agent in the loader,
      the registry, `factory.agents`, `factory.provider-accounts` and the doctor. Verify: the
      spec by name, with the scenario "A second agent of the catalog is honoured by every
      consumer", shown red with one consumer left on its own list.

## 6. Round files and extra arguments

- [ ] 6.1 (FR12, NFR-S4; design D7) Change the dialect contract: `render` takes the request, the
      round's directory value and the agent's operator settings, and returns arguments, standard
      input and round files. The runner creates the round's directory under the environment's
      scratch root, refuses a file name that is not one segment before writing anything, places
      the files, and sets the configuration-directory variable to that directory. Remove
      `SETTINGS_FILE` and `SETTINGS` from `IsolationArgv`. Update `FakeDialect`. Verify: the
      runner's specs by name with the five scenarios of "The runner places a dialect's round
      files"; `AgentRoundLaunchSpec` and `ClaudeRepoPolicyIsolationReplaySpec` green.
- [ ] 6.2 (FR12; design D7) Make the Claude dialect declare `settings.json` with the content
      `{}`. Verify: `ClaudeDialectRenderSpec` by name with the scenario "The round's configuration
      directory holds the dialect's settings file"; `RepoPolicyIsolationOwnerSpec` green.
- [ ] 6.3 (FR9, NFR-S2, NFR-O3, UX5; design D5) Hand the operator's program and extra arguments
      to the dialect, keep the policy-disabling flags last, and log the program and the
      arguments of a round whose agent has either configured. The Claude dialect places the
      extra arguments after its own. Verify: the runner's and the Claude dialect's render specs
      by name, with the four scenarios of "The operator's extra arguments precede the isolation
      flags" and "Extra arguments follow the dialect's own".

## 7. The observed CLI version

- [ ] 7.1 (FR13, NFR-S3; design D8) Add the optional field `toolVersion` to `ExecutorResult`,
      with its round-trip spec and the document of the wire contract in the adapter author
      guide. Carry it through `ProgramResultMapping` and `ProgramCompletedAnswer` into
      `ExecutionResult`, and through `EngineEvent.ExecutionFinished` and `CheckOutcome`. Verify:
      the specs of the result types and of the mapping by name, with the two scenarios of
      "A result may carry the version of the tool it ran".
- [ ] 7.2 (FR13, NFR-O1, NFR-R2, UX4; design D8) Render `toolVersion=<version>` in the round's
      log line (`LoggingEventListener`) and in the ledger lines of a round and of a check
      (`RoundOutcomeLedgerWriter`), through the untrusted text's log exit, and document the field
      in `docs/guides/operator-guide-observability.md`. Verify: both writers' specs by name, with
      the five scenarios of "A round's record carries the observed tool version".
- [ ] 7.3 (FR13, NFR-P1, NFR-R3; design D8) Add the version method to `AgentDialect` and write
      its answer into the result in the runner, for a completed and a failed round. The Claude
      dialect reads `claude_code_version` from the `init` event wherever it stands: the event
      gains the optional field. Update `FakeDialect`. Verify: the runner's specs with the four
      scenarios of "The observed CLI version is reported with the result"; the Claude dialect's
      specs with the three scenarios of "Claude reports its CLI version from the init event".
- [ ] 7.4 (FR14, NFR-O2, NFR-O4; design D9) Add the supported versions to the catalog entry and
      one comparison of dotted versions that the runner and the doctor both call. The runner
      raises the lower-bound warning as a new operator event, added to the event catalog with
      its code, and names the observed and the declared versions in the reason of a
      `failed/infrastructure` round. Claude's two versions are the lowest and the highest
      `claude_code_version` of the committed reference streams. Verify: the comparison's spec; the
      runner's specs with the scenarios of "A CLI below the dialect's lower bound is warned
      about" and "An infrastructure failure names the CLI version"; the spec of "The declared
      versions match the recorded streams"; the operator event catalog's own specs.

## 8. The doctor's version probe and the contract suite

- [ ] 8.1 (FR17, UX3; design D10) Add the version probe to the catalog entry: the arguments and
      a reader of the output. `AgentCliDoctorCheck` runs it through the host launch assessment
      after resolving the program and prints the line of UX3, with a configured program and
      extra arguments shown. Verify: the check's spec by name over a stand-in preset that prints
      a version line, with the scenarios of "Doctor reports an agent's CLI version" and
      "Claude's version probe reads the program's own line"; `DoctorE2eSpec` green.
- [ ] 8.2 (FR15, FR16, G5; design D11) Write the contract suite as an abstract spec in
      `:test-fixtures` with the features and the declared options of D11, and its two runs: the
      Claude dialect over its reference streams and the fake dialect over its own. Add recorded
      lines for the three unreadable shapes: an unknown event, a torn line, plain text. Verify:
      both runs by name, every feature executed for both (metric M3), with the scenarios of
      "A line the dialect cannot read never fails a round" and "Two dialects run every feature
      of the suite".
- [ ] 8.3 (FR16; design D11) Write the gate spec in `:bootstrap` that lists the catalog's agents
      and fails when one has no run of the contract suite. Verify: the spec by name, shown red
      with the Claude run removed, with the scenario "A catalog agent without a suite run fails
      the build".

## 9. The recipe and the documentation

- [ ] 9.1 (FR18; design D12) Replace `AGENT_CLI_PACKAGE` by the list `AGENT_CLI_PACKAGES` in
      `docs/examples/sandbox-image/Dockerfile` and its README, with the note on declaring an
      agent's home directory. Verify: the recipe's own spec or workflow, as the capability's
      exemption file names it, covers the scenario "The recipe installs every listed agent CLI";
      `grep -rn "AGENT_CLI_PACKAGE\b" docs sandbox-image` prints nothing.
- [ ] 9.2 (FR19, UX5) Update the documents: `README.md` and the guides `operator-guide.md`,
      `operator-guide-run.md`, `operator-guide-sandbox.md` and `operator-guide-arbiter.md` for
      the new block form and `factory.agents`; the adapter author guide for the dialect
      contract (round files, the observed version, the supported versions, the contract suite,
      where each dialect places extra arguments and which flags it sets itself); the glossary
      for the terms **agent catalog** and **observed tool version**; the release notes for the
      two operator steps. Verify: `grep -rn "agent-cli-binary" README.md docs/guides` prints
      nothing, and every `agent-cli` manifest example in those files carries `agent`.
- [ ] 9.3 (proposal, "Impact") Sweep the unarchived changes under `openspec/changes/` for
      `factory.agent-cli-binary` and for an `agent-cli` block without `agent` in prose or in an
      example, and correct each. Verify: the same greps over `openspec/changes` outside
      `archive/` and this change's folder print nothing.

## 10. Final gate

- [ ] 10.1 (metric M4) Run the old-way sweep:
      `grep -rn "agent-cli-binary\|agentCliBinary\|ExecutorType.API\|ApiExecutorRule\|ClaudeEntry\|CHECK_NAMES" .`
      outside `build/`, `.git/`, `openspec/changes/archive/` and this change's folder prints
      nothing.
- [ ] 10.2 Run `./gradlew checkSpecContract`, `scripts/check-merged-specs.sh decouple-core-from-claude`
      and `openspec validate decouple-core-from-claude --strict`. All three are green.
- [ ] 10.3 (metric M5) Run the root `./gradlew check` once and fix what fails.

## Operator follow-up

- After the pull request has merged and `GNOMISH_VERSION` of the self-hosting launcher names a
  release that contains this change, apply the edit of design D13 on `main`: every
  `agent-cli` executor block in `.gnomish/stages/*/stage.yaml` gains `agent: claude` under its
  `type` line. Commit subject:
  `chore(gnomish): name the agent in the self-hosting stage manifests`. The command that shows
  the edit landed: `grep -rc "agent: claude" .gnomish/stages` gives, for each manifest, the
  number of its `agent-cli` blocks.
- After the pull request has merged, apply the edit of design D14 on `main`: item 5 of
  "Required sections" in `.claude/rules/stage-description.md` takes the wording quoted in D14.
  Commit subject: `docs(rules): a stage's mechanism names its agent`. The command that shows the
  edit landed: `grep -c "the agent's name for" .claude/rules/stage-description.md` prints 1.
