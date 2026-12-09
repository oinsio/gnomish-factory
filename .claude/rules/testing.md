# Rule: testing

## Frameworks

- **Spock 2** (Groovy) for all unit and integration tests — BDD style (`given/when/then`), built-in mocks/stubs (no Mockito), data-driven tables for stage-verification matrices
- **`spock-spring`** when a Spring context is required
- **WireMock** (in-JVM) for tracker/AI API contract tests — no Docker needed
- **Local bare git repos** (`git init --bare` in a temp dir) for git-workflow tests (task branch, state file, resume by another instance)
- **Testcontainers + `testcontainers-spock`** only for the E2E layer: Gitea container as a real git remote with HTTP auth, sandbox containers for real agent-CLI runs. Docker is a dev/CI prerequisite

## TDD

Red-Green-Refactor: write a failing Spock spec first, make it pass, refactor. Every FR gets at least one spec referencing it (see `traceability.md`).

## Coverage and mutation testing

- **JaCoCo** for coverage reports (XML + HTML)
- **PIT** for mutation testing with `pitest-junit5-plugin` (Spock 2 runs on the JUnit Platform)
- PIT `targetClasses` MUST cover Java production code only — never Groovy test bytecode; mutating Groovy produces noisy false-positive survivors
- Mutation score target is **100%**; ≥95% is acceptable ONLY where behavior genuinely cannot be exercised by unit tests (integration boundaries, `main()` wiring) — each exception must be explicitly justified
- PIT is scoped **per module**: each module's `targetClasses` is bound to its own production packages and its `pitest` runs under its own `check`, so `:module:check` mutates only that module and root `check` covers the union. A module's own build file carries only its exclusions; the engine configuration lives in the `pitest-conventions` plugin

### Per-method exemptions (`@DoNotMutate`)

A method that cannot be mutated meaningfully carries the project's own `@com.github.oinsio.gnomish.DoNotMutate` marker rather than a `build.gradle` glob. PIT honours it build-wide with no Gradle wiring (`ExcludedAnnotationInterceptorFactory`, feature `FANN`, on by default — it matches any annotation *named* `Generated` / `DoNotMutate` / `CoverageIgnore`, which is why each module may keep its own copy of the marker).

Why not `excludedMethods`: it is a plain glob over bare method names — no class-qualified syntax exists (hcoles/pitest#301, unresolved) — so excluding one `requireNonBlank` would silently exempt every same-named validator in the build from the 100% gate.

Three accepted reasons to apply it, and no others:

- **JVMTI redefinition limit.** PIT's Gregor engine hot-swaps bytecode into an already-loaded class; the JVM rejects redefinition that changes a class's `NestHost` / `NestMembers` / `Record` / `PermittedSubclasses` attributes, which some (not all) mutations of `record` accessors trigger (hcoles/pitest#1285, open on JDK 17+). PIT reports RUN_ERROR — its minion crashed before observing any test — not SURVIVED, and sibling mutations of the same method are killed normally. No PIT config or JVM flag works around it
- **Provably equivalent mutant.** The mutation has no externally observable effect (e.g. `<` vs `<=` on a running minimum that is reassigned to the value it already holds), so no covering test can kill it. The method's own comment must carry the trace
- **Out-of-process delegation.** The method's whole body is one hand-off into a real Docker daemon, git subprocess, or remote, whose observable effect in a fast, daemon-free unit test is *identical to the call never happening* — an unreachable listing and an empty one yield the same value, so no in-process assertion can kill a "call removed" mutant without either mocking a deliberately unmockable adapter type or depending on a live daemon's actual state. This is the per-method twin of the `excludedTestClasses` category below, which excludes the out-of-process *suite*; use this one when the offending line sits in an otherwise ordinary class. The bar:
  - The body holds **no decision** — no conditional, no loop, no computed value. A single `if` disqualifies it; extract the decision and unit-test it instead
  - The collaborator really is out-of-process and really is unmockable in-module (a package-private `DockerCli`, a `ProcessBuilder` seam) — "it would be awkward to fake" is not the same claim
  - The suite that genuinely exercises the line end to end is **named** in the method's own comment, so the exemption removes the mutation gate, not the coverage
  - `excludedClasses` is preferred when the *whole class* qualifies (see below); reach for `@DoNotMutate` only when the class also holds assertable methods that must stay in the mutation scope

Every annotated method still needs full unit-spec coverage — the marker stops PIT from *mutating* it, so it emits no mutation entry at all. A RUN_ERROR from anywhere else is a broken run, not an accepted exception, and `pitestVerifyAllKilled` fails the build on it.

### Per-class exemptions (`excludedClasses`, arid wiring)

A class whose *every* mutation is delegation-shaped — a removed void hand-off, or a nulled return of an object it only constructed from its own parameters — is listed in its module's `pitest { excludedClasses }` with a written rationale. The category is the one Google's mutation infrastructure suppresses wholesale as "arid nodes": a unit test killing such a mutant asserts "method calls method", which duplicates the implementation, resists refactoring and adds no confidence.

`excludedClasses` (not `@DoNotMutate`) is the mechanism, because the exemption is a *testing-strategy* decision about a whole class and belongs where a reviewer reads the module's mutation scope; `@DoNotMutate` is reserved for the two engine-level reasons above.

The bar, checked per class and never as a blanket:

- The class carries **no decision** — no conditional, no loop, no computed value. A single `if` disqualifies it: that is decision-bearing orchestration and gets a port-fake unit spec instead
- Its production role is composition (a factory, an assembly, a parameter-object wither), so the collaborator graph it builds is the thing under test, not the calls that build it
- An end-to-end suite that really drives it is **named in the rationale**, so the exemption removes the mutation gate, not the coverage

Because the exclusion is class-level, a class holding both arid construction and one genuinely assertable method is *not* exempted — write the spec instead.

An **assembly object** is the standing member of this category: a class that was once a
static helper "extracted for file size", taking its origin's fields as parameters, and was
turned back into an instance holding them (the fields-into-parameters clause of
`process-invariants.md`; ADR 0010, "An assembly object gets no spec of its own"). It carries
no decision, so a spec written for it can only restate the constructor calls it makes. It
gets no spec; it is exercised through the effect on the real flow (`ServeRuntimeWiringSpec`
is the model) and listed here with that suite named. Precedent: `ServeRuntimeAssembly`
(`collapse-composition-roots`, design D7). An instance that came out of the same refactoring
but gained a decision of its own (`ContainerRunSupportFactory` merges three credential sources
in `create`; `ServeAssembly` keeps its effect-asserting specs) is not an assembly object: it
stays in the mutation scope with its spec.

### Per-class exemptions (`excludedClasses`, integration-covered)

The second accepted reason to list a class: its behavior is already covered, scenario by scenario, by a suite that legitimately lives in a **different module** — so per-module mutation scoping reports it as uncovered while the coverage genuinely exists. Duplicating that suite one module down, over hand-built stand-ins for collaborators it drives for real, produces a weaker test of the same behavior and two places to keep in step.

The bar, again per class:

- The covering suite is **named** in the rationale, with its scenario count, and it really drives this class's own decisions — not merely a flow that passes through it
- It cannot move down (a spec that assembles the real run through the composition root's own wiring belongs where that wiring lives). If it *can* move, move it: relocation beats exemption, since it restores the gate instead of documenting its absence
- The class's collaborators are concrete `final` types with no observable state for their hand-offs, so a same-module spec could assert only "method calls method"

Prefer, in order: move the spec down → write a port-fake spec → exempt with this record.

### Excluded *test* classes (`excludedTestClasses`, out-of-process suites)

`excludedClasses` removes production classes from the mutation scope; `excludedTestClasses` removes *specs* from PIT's test scan while every production line they touch stays mutated. One category qualifies: a suite that drives the system **out of process** — a packaged jar spawned via `java -jar`, a real Docker daemon, a real remote — where PIT's own minions defeat it for reasons unrelated to any mutation.

Two concrete failure modes, both observed in this build:

- **The property the suite needs never reaches the minion.** PIT's coverage and mutation minions are separate JVM launches inheriting nothing from the `test` task, so a suite resolving its subject through a `test`-wired system property (`e2e.jarPath`) fails its precondition for every mutant. Where the property points at a *deterministic on-disk directory* (`fakeAgentDir`, `referenceDumpDir`, `repoRoot`) the fix is `pitest { jvmArgs }`, not an exclusion — exclude only when the value is a build artifact PIT cannot be handed
- **A mutant hangs on real I/O instead of failing fast.** In Docker/subprocess territory a broken wait/retry/kill loop blocks on OS I/O that PIT's per-mutation timeout cannot always interrupt (observed: a killed-container resume mutant hung a minion 30+ minutes past its budget, leaving an orphaned box)

The bar: excluding the suite must remove **no production line** from mutation coverage — every class it exercises is also covered by fast, in-process unit specs that already feed the gate. The exclusion is per module (each module's PIT sees only its own test tree), so it lives in the build file of the module owning the spec, with the rationale next to it. PIT's exclusion glob has no per-feature granularity, so a single offending feature costs the whole spec class.

## Time is injected in tests, and the build checks it

The factory has one type for the current instant, `java.time.InstantSource`, and one carrier for
real time's two halves, `TimeEquipment(InstantSource clock, Sleeper sleeper)` in `:domain`
(ADR 0014). A component that only reads "now" takes the `InstantSource`; one that also waits — a
retry, a poll, a loop's wait — takes the `TimeEquipment`. Real time is built in one place: the
`timeEquipment` bean in `:bootstrap`'s `ManualRunConfiguration`, where `ThreadSleeper` lives, so
no other module can even construct the real sleeper. No `system()` factory wiring time exists.

Specs build the virtual equipment: `VirtualTimeEquipment` in `:test-fixtures` (the one fake
instant source, `VirtualClock`, with a budgeted sleeper advancing it), or `VirtualTimeRetries`,
built on it. A spec on real time does not go red: its collaborator never reports the failure the
retry waits on — until a later change makes it, and then the spec *blocks* for the production
bound (under PIT, the "mutant hangs on real I/O" mode above). Nothing red, so review cannot see it.

So `check` asks instead: **`checkTestTimeInjection`** (`TestTimeInjectionCheck`, registered by
`test-conventions` over every module's test tree and by `:test-fixtures` over its own `src/main`)
fails on any real-time literal in a test source — `Clock.systemUTC(`, `Clock.systemDefaultZone(`,
`InstantSource.system(`, `Instant.now(`, `new SystemClock(`, `new ThreadSleeper(`, and any
`.system(...)` call with or without arguments. The set is the one `TimeSourceOwnerBoundarySpec`
bans in production outside the root; the two are a declared sync pair, and that spec fails when
the sets differ. Where real time really is the subject (a fixture assembling the shipped
composition, a real Docker daemon or remote that stamps on the wall clock), justify it in place:

```groovy
// real-time-wiring: a real Docker daemon stamps the boxes' creation on the wall clock, and the
//     pass ages them against its clock; the end-to-end layer needs the same time.
def summary = SandboxLifecyclePassFactory.create(tinyAges, factoryProperties, InstantSource.system())
```

The marker goes on the call's own line or in the comment block directly above it, so the
justification lives beside the call rather than in a central allowlist — the same shape
`@DoNotMutate` uses for the mutation gate.

## Fixtures assemble through production owners

A decorator, a wrapper, or a wiring step applied only at the composition root is **not**
covered by end-to-end specs that assemble the commands by hand. Each such spec builds its own
graph, skips the root, and stays green over an assembly production never runs — so the flow the
spec claims to exercise is not the flow that ships.

The failure this exists for: the claim epoch was recorded by a tracker decorator and stamped by
a git layer, each wired in its own Spring bean, while every lifecycle fixture built a raw
registry and a claimless git layer. No commit was stamped in any test, so the read-side fence
that quarantined every legitimate reclaim in production was invisible (`fix-claim-epoch-fence`).

- **The owner is a value the command receives**, not a step an assembler is expected to perform.
  A bundle the command already takes (`TaskGit` carries the `ClaimEpochBook`) makes the wrong
  assembly unconstructible — the "escape hatch is gone" item of `implementation.md`.
- **An architecture spec pins the fixture path**, per `implementation.md` item 4 ("Enforcement
  named"): an allowlisted whole-tree scan over the test sources, asserting it reached every
  allowlisted file, so the next fixture that bypasses the owner fails the build rather than
  passing quietly. `ClaimlessGitBoundarySpec` in `:bootstrap` is the precedent.
- **A fixture that legitimately needs the claimless variant says so in its name**
  (`TaskGitFixture.realClaimless()`). A source that spells the empty tenure itself
  (`ClaimEpochSource.NONE`) is listed in the scan with its reason; `realClaimless()` needs no row,
  since the writers can only be built over the bundle's own book (`GitTaskBackend.taskGit`, F74 of
  `tighten-spec-contract`) and its claimless form is a book nothing fills.

## Test processes never inherit the operator's environment

A test gets a fixed environment and depends on no variable it did not set itself. The
operator's shell is not part of that environment, and neither is the gnome round that may
be running the build.

The failure this exists for: a gnome's agent process holds `GNOMISH_DECISION_FILE` for its
round. The Gradle build the gnome ran inherited it, Gradle's `Test` task hands the forked JVM
the build's environment by default, and the fixture box (`LocalBoxEnvironment`) started the
fake agent on that inherited environment. The fake agent copied a scenario's decision into
the round's real decision file (introduced by `make-checkpoint-gate-durable`, design D14).
The fixture box was laxer than the production host adapter it stands in for, which clears
the environment and composes it through `ChildEnvAllowlist`. This is the shape the previous
section forbids.

Two layers, each at its owner:

- **The build strips, subtractively.** `test-conventions` applies
  `TestEnvironmentHygiene` (`build-logic`), next to `AdversarialGitConfig`, to every `Test`
  task and to `pitest`. PIT's minions inherit the `pitest` JVM's environment. It removes
  every inherited `GNOMISH_*` variable from the forked JVM. It is subtractive and not an
  allowlist because the test JVM legitimately needs the machine's Docker, Gradle and
  Testcontainers variables, and listing them would be a list of the operator's tooling to
  maintain. A `GNOMISH_*` variable that a build script sets on purpose survives.
  `TestEnvironmentHygieneFunctionalSpec` pins both directions.
- **Every test spawner clears, then composes from an explicit list.** A test that starts a
  child process clears the `ProcessBuilder`'s environment first. It then puts back only
  what the child needs:
  - Where a production allowlist exists, the composition goes through it. The fixture box
    composes through `ChildEnvAllowlist` with the host base set, not a copy of it.
  - Otherwise it goes through `TestChildEnvironment.cleared(builder)` in `:test-fixtures`.
    That is the one spelling of the kept set: the host base set, the git test configuration,
    `JAVA_HOME`, and the Docker and Testcontainers client variables.
  - The spawner then adds the test-owned variables it sets itself (`GNOMISH_FAKE_*`,
    `GNOMISH_HOME`, `GNOMISH_DECISION_FILE`).

Gates, both in `:bootstrap`:

- `TestEnvironmentHygieneSpec` asserts that the test JVM sees no `GNOMISH_*` key. It also
  asserts that a fake-agent round run through the fixture box, with `GNOMISH_DECISION_FILE`
  planted in the parent environment, leaves that file untouched.
- `ProcessEnvironmentOwnerSpec` permits `environment().put(` and `environment().putAll(` in
  test sources and `test-fixtures/src/main` only in files that clear first, or in its
  exemption list, each with a reason. It asserts that the scan reached every listed file.

A new spawner that needs a variable the kept set lacks adds it to `TestChildEnvironment`, not
at the call site.

### The Docker client configuration is replaced, like git's

The operator's git configuration is a medium the build replaces (`AdversarialGitConfig`, below);
the operator's Docker client configuration is another. Testcontainers reads registry credentials
from `$DOCKER_CONFIG` or `~/.docker` and runs the helper it names, on every container it creates
and once more in every JVM, PIT's minions included; the `docker` CLI a fixture or `DockerCli`
runs does the same on `docker build` and on implicit pulls, and also applies the operator's
plugin hooks and injects their `proxies` into every container. None of that is the factory's
behaviour under test, and on macOS the helper is a system prompt.

The failure this exists for: the final gate of `fix-terminal-receipt-convergence` (task 6.9,
2026-10-15) ran on a macOS machine whose configuration names `"credsStore": "desktop"`. A PIT
minion's `docker-credential-desktop get` blocked for over 20 s on a "would like to access data
from other apps" prompt, and an unattended gate stalls until a human answers.

So `test-conventions` applies `TestDockerEnvironment` (`build-logic`; design D14 of that change)
to every `Test` task and to `pitest`, beside the strip above:

- `DOCKER_CONFIG` names a per-task copy of the committed
  `test-fixtures/src/main/resources/docker-config/config.json`, which names no credential helper,
  hook or proxy; its `cliPluginsExtraDirs` names the operator's `cli-plugins` directory when one
  exists, so `docker build` still finds `buildx`.
- `DOCKER_HOST` is the operator's own when set, otherwise the current context's endpoint from one
  `docker context inspect` per build; `DOCKER_CONTEXT` is removed. On a macOS host with a
  `unix://` endpoint, `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` is `/var/run/docker.sock` unless the
  operator set it. A context endpoint one variable cannot carry (`ssh://`, TLS material) fails the
  build with the variables to set; `DOCKER_HOST`, `DOCKER_CERT_PATH`, `DOCKER_TLS_VERIFY` and
  `TESTCONTAINERS_*` set by the operator reach the tests unchanged.
- Only the committed file is a task input. The endpoint, the override and the plugin directory
  differ per machine and are not inputs, so a cache entry is shared between macOS and Linux.

No spec or fixture sets a Docker configuration of its own or reads `~/.docker`; a child process
reaches the copy by inheritance or through `TestChildEnvironment`. The gates:
`TestDockerEnvironmentSpec` in `:bootstrap` asserts the effect in the real test JVM, and
`TestDockerEnvironmentFunctionalSpec` with `TestDockerConventionsFunctionalSpec` in `build-logic`
pin each branch of the composition on inner builds. A project script that calls `docker`
outside Gradle (`scripts/linux-specs.sh`, the Linux spec runner) applies the same configuration
— a copy of the committed file and the endpoint from the operator's context — and is a declared
pair with `TestDockerEnvironment` (`manual-sync-pairs.md`).

## Stand-ins are prepared, not generated

A stand-in binary a spec runs in place of `git`, `docker`, the agent CLI, a hook or a supervised
process is **committed** under `test-fixtures/src/main/resources/stand-in/` (ADR 0015): a
**preset** — the section `[<preset>]` of a table under `tables/`, run by the table interpreter
`stand-in.sh` (grammar in the script's header; several presets to a table, each table at most 120
lines; the link that carries the preset's name to the script is made by `StandIn` once per JVM,
never committed) — or, for the supervisor specs whose subject is a signal or a fork, one of the
scripts under `process/`. The answers rows print are sections of the files under `data/`
(`data/stderr#unable-to-access`), shell steps live under `steps/`. A spec selects a preset by name
through `StandIn` in `:test-fixtures` (`StandIn.git('refuse-fetch')`, `StandIn.process('polite')`);
it never writes an executable file and never carries shell text. The one per-run artefact is a
symbolic link to a preset (`StandIn.recording`, `StandIn.link` for a name the spec chooses — a hook,
or the value a preset takes from its link's name), for a scenario that records or reads a file the
spec writes beside the link; the stand-in writes only there — its `<link>.log`, or a
`<link>.<name>` a `write` row names. A stand-in that must change behaviour mid-spec is re-pointed at
another preset (`StandIn.repoint`), not given a marker file to test.

The failure this exists for: 61 inline shell scripts in about fifty specs, each written into the
spec's temporary directory per test. macOS assesses every new executable file on its first direct
run (1–4 s, queued across PIT's minions; the second run 10 ms), so every mutant paid it again and
PIT spent 90 % of its minion time waiting on scripts, invisible on Linux CI and to the count-based
cost report. The same mechanism slowed the ordinary `test` task and PIT's coverage phase.

- **New behaviour is a new preset** — a section in the table of its group — covered by the
  library's data-driven spec (`StandInLibrarySpec`), never shell in a spec; a new table action is
  a new feature there, and every row must be reached (`StandInRowReachSpec` fails on a row an
  earlier one shadows). Two presets that would differ in one word are one preset taking that word
  from its link's name. A preset holds no absolute path and writes nothing into the library — a
  `record`, `write`, `export-name` or `@name` row reached through the preset's own link is
  refused — so parallel JVMs share it and the OS assesses the script once per checkout.
- **Above the process boundary, fake the port, not the binary.** A class that holds the git
  runner is specified against `ScriptedGit`, the in-process fake of `GitRunner`; a stand-in serves
  the specs of the `ProcessBuilder` owners themselves, presets that delegate to the real binary,
  and the end-to-end layer (ADR 0015, decision 6).
- **A text a spec asserts is read from the library**, never retyped: `StandIn.data('stderr#name')`.
- **The library is immutable in a build.** Rewriting a committed script in place would change it
  under parallel JVMs and may trigger a fresh assessment.
- **Exemptions are named in the gate**, each with its reason: scripts run inside a container
  (`ContainerGitMechanicsSpec`, `FakeAgentSandboxImage` — Linux inside, a host link would not
  resolve; mount the library directory instead), specs of shipped scripts (`LauncherScriptSpec`,
  `ReleasePreflightScriptSpec`, `NightlyMutationIssueScriptSpec`), which run once per build, and
  `StallingGitOwnerSpec`, whose detector is fed shebang text as data, and `StandInLibrarySpec`,
  which compares the interpreter lines of the process fakes whose line is their subject as data.
- **The gate**: `StandInOwnerSpec` in `:bootstrap` scans every module's test tree and
  `test-fixtures/src/main` (comments stripped) for three shapes — an executable bit set from code
  (`executable = true`, `setExecutable(`), shebang text (`#!/`, which a directly run script needs),
  and a `chmod` granting execute spelled as command text; the files that match must be exactly the
  exemptions, each still matching, and the owner must be reached and clean. Permission-mode calls
  are not a shape: specs lock directories with them, and a file made executable that way still
  needs the shebang the gate catches.

Before designing anything "per test" — a script, a configuration file, a repository — list what
truly varies per run. Everything constant becomes a committed preset; only the remainder is
created, by one owner. The project record of that question is `design-decisions.md`,
"Alternative zero".

## A scheduling order is never a premise

A spec never relies on which of two threads or processes runs first — "the drain entered `read()`
before the child exited", "the script's last write lands after the wait", "the pump is parked by
now". An order that holds on a workstation is a race on a loaded runner. A spec that needs an
order **makes** it: the code under test is handed `FakeProcess` (`:test-fixtures`, the one
`Process` fake) through its `ProcessLaunch`, and the spec gates the exit (`exit`), the pipes
(`holdOpen`, `release`) and the steps between (`awaitStdoutRead`, `onWaitReturn`) itself. A real
process stays only where the OS is the subject (a group the sweep must end, a pipe a grandchild
holds), and then asserts no order: "returned within the bound while the holder is provably alive",
with a bound of at least ten post-exit bounds. A sleep in a stand-in that buys an order is the
same premise hidden, and so is a retry (`@Retry`, Gradle's retry plugin): both keep the race and
make it invisible.

The failure this exists for: the Linux gate of task 7.4 of `fix-terminal-receipt-convergence`
(2026-10-16, CI run 38879822474) failed on `ProcessSupervisorInterruptSpec`, which that change had
not touched. Four specs — `ProcessSupervisorInterruptSpec`, `CaptureRunnerDrainSpec`,
`GitExecPumpThreadsSpec`, `ShellCommandCheckRunnerTimeoutSpec` — stated or hid the order "the
drain's first `read()`, then the child's exit": the JDK's reaper drains a pipe at the exit on its
own thread, so a drain that arrives a few milliseconds late sees end-of-file instead (the window
measured at 2–12 ms). `trailing.sh`'s 0.5 s linger, added for a CI failure of 2026-09-13, was the
precedent of hiding it. The analysis found a production class behind the flake — no bound on the
post-exit join (design D15–D17 of that change) — and the four specs were rewritten on `FakeProcess`
(D16; NFR-R4).

How this is checked: no gate can see a premise, so review owns it, against this section. The
measurement is NFR-R4 of the same change: the four specs, by name, 20 runs each under two busy
threads, 80 of 80 green on macOS, and the Linux CI job green.

## A test server binds the loopback address

Every WireMock server a spec starts is configured through `LoopbackWireMock` (`:githubapi` test
fixtures): bound to `127.0.0.1`, on a port the kernel chooses for that address. No spec builds a
`WireMockConfiguration` of its own. The JDK servers the specs start bind there too
(`HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)`).

The failure this exists for: WireMock binds the wildcard address by default, with `SO_REUSEADDR`.
On macOS that bind succeeds on a port another process already listens on at `127.0.0.1` (the Gradle
daemon's and the test workers' own connectors are such listeners), and a client dialling
`localhost` reaches that more specific listener instead of WireMock. The request is reset
("Connection reset", "HTTP/1.1 header parser received no bytes"), or answered by the wrong server
(a stray 404), and an unrelated spec goes red under load. Under PIT's minions the coverage phase
then reports "did not pass without mutation". The final gate of `add-subscription-limit-gate`
(2026-12-09) failed `:adapters:github:pitest` this way on random WireMock specs, 2 of 10 runs
under load; bound to the loopback address, 8 of 8 were green.

The gate: `WireMockLoopbackOwnerSpec` in `:bootstrap` scans every module's test tree and test
fixtures, asserts it reached the owner, and fails on a `new WireMockServer(` given a configuration
not built by the owner, and on `WireMockConfiguration.options` / `wireMockConfig` outside it.

## Diagnosing a slow gate

A slow `test` or `pitest` is attributed before it is changed. The count-based mutation cost report
(`expensive-mutants.txt`) answers "which mutant needed many tests", not "where the seconds went":
on 2026-10-10 every module reported zero above threshold while PIT ran for 90 minutes.

1. **Split the phases.** PIT's log gives `Calculated coverage in N seconds` (one minion, the whole
   covering suite, single-threaded) and `Completed in N seconds`; the difference is the mutation
   phase. Multiply its wall time by `threads` for minion-seconds.
2. **Attribute the mutation phase.** Rerun with `--verbosity=VERBOSE` (the Gradle plugin has no
   switch: take the `MutationCoverageReport` command line from `./gradlew :<module>:pitest --rerun
   --info`, add the flag, run it under the build's `GIT_CONFIG_GLOBAL`). Each mutant's `Running
   mutation …` and result line give its duration; sum them. On 2026-10-10 the sum was 500–900 s
   of 8800 minion-seconds — the time was not in the tests.
3. **Look at the threads.** `jcmd <minion pid> Thread.print` during the mutation phase, three
   minions, two or three samples. A main thread in `ProcessImpl.waitFor` names the child it waits
   on; `ps -o ppid` lists the children. That one look found the stand-in scripts.
4. **Group by PIT's units, not by source class.** PIT runs all mutants of one *runtime* class
   (`Outer$Inner` is its own unit) serially in one fresh minion JVM; a gap between two result
   lines of what looks like one class may be two units. The parser mistake that produced the
   refuted "deadline-waiting mutants" reading was exactly this.
5. **Only then change something**, and re-measure the same five numbers (coverage seconds,
   mutation wall, minion-seconds, summed mutant time, sampled thread state) so the task report
   carries a before/after pair.

## Every scenario has a test

Every `#### Scenario:` in `openspec/specs/` is linked to the test that exercises it by a marker
comment, `// Scenario: <spec-id> / <title>` — the capability path, then the scenario heading
copied verbatim (`traceability.md`). The marker sits on the line above the Spock feature, or
inside it when one feature covers several scenarios (one marker per scenario). The test trees
read are every module's `src/test`, `build-checks/*/src/test` and `build-logic/src/functionalTest`.

The gate `checkSpecContract` (`SpecContractCheck` in `build-logic`, also
`scripts/check-spec-contract.sh`) checks both directions: a scenario with no marker and no
exemption is a finding, and so is a dangling marker and a malformed marker line — any line
opening with the marker's lead that does not continue as `<spec-id> / <title>`, so no second,
informal spelling survives. A marker may name a scenario of a main spec or one under an ADDED or
MODIFIED requirement in the delta of an unarchived change; anything else is dangling (a rename
left it behind, or the title exists only under REMOVED or only in `archive/`). So write the
marker with the test, while the change is still unarchived: it resolves through the delta, and
after the archive through the main spec, with no edit. A delta's scenarios never need a marker;
the gate requires one once they merge into `openspec/specs/`.

A requirement an unarchived delta REMOVES (same title, same capability path; a delta under
`archive/` retires nothing) retires its main-spec scenarios: they need no link from the change
that removes them. Retirement only relaxes the gate — a marker or an exemption line still naming
a retired scenario is neither dangling nor stale before the archive. The removing change deletes
its leftover markers and exemption lines itself; the archive's own gate run, once the scenario
has left the main spec, reports any it forgot.

Gotcha: the reader matches the lead at the start of a line, comment prefix allowed, in every file
of the scanned trees. A fixture string in a test that builds marker text must not start a line
with the literal; assemble it (`'// ' + 'Scenario: …'`) or indent it inside a larger string.

**The exemption form.** A scenario verified by something other than a test is listed in its
capability's exemption file, `config/spec-contract-exemptions/<spec-id>.txt` with every `/` of
the spec id replaced by `-` (`build-system/ci` → `build-system-ci.txt`). The header line declares the
capability, and it alone decides the spec id; the file name must match it, or the gate reports
the file. Blank lines and `#` comments are allowed; nothing else lives in the directory (a stray
file is a finding), so the form is documented here, not in a README there:

```text
spec: <spec-id>
<scenario title> => <mechanism>
```

The bar: the named mechanism really verifies the scenario, and is named precisely — a CI
workflow file, a release script. "Hard to test" is not a mechanism. The list is asserted reached:
a file whose spec id no main spec has, and a line that names no scenario of its capability, are
stale and fail the gate; so do a malformed line and a duplicate title.
`<title> => pending-test: <change-name>` is allowed only for a scenario sorted at a decision
point to a named follow-up change that will write its test (design D9 of `tighten-spec-contract`).
A defect a new test reveals is not exempted: the test stays in place, marker included, under
Spock's `@PendingFeature(reason = "F<n>: …")` with the finding id in the reason, until the change
that fixes it removes the annotation.

## Rules

- Maximize automated verification in task plans — avoid manual testing steps
- One capability per spec file; descriptive method names in natural language (Spock convention)
- Contract tests for every port: each adapter must pass the same port-level spec suite
- Integration tests are the slowest — scope runs to what the change affects
- **Specs observe effects, not private fields.** Groovy's direct field access (`obj.@field`) and
  plain property access to a private field bind a spec to names the production code is free to
  change: a rename fails the spec with no behavior regressed, and a chain of them
  (`a.@b.@c.assembly()`) fails on every refactoring of the graph between. Assert the wiring by
  the effect only it produces — a line in the ledger, a field of the snapshot, a payload the
  tracker received — on the real flow (`ServeRuntimeWiringSpec` is the in-repo model: one
  feature per wiring, each shown red with that wiring removed). Where no effect exists, the gap
  is a missing seam to design, not a field to reach. New `.@` reads are not added; the survivors
  in `ServeShutdownWiringSpec` and `ManualRunContainerDispatchSpec` are known debt
- **Every wire vocabulary has a round-trip spec.** When an enum is serialized to wire tokens
  by one component and parsed back by another (ledger, snapshot, state files), a data-driven
  spec must assert `fromWire(wire(e)) == e` for **every** constant — iterate `values()`, no
  hand-listed subset — and pin the unknown-token behavior (the documented forward-compat
  `default` arm). This is what keeps a writer/reader pair (see `manual-sync-pairs.md`) from
  drifting silently: adding a constant mapped on only one side fails the spec, not production
- **Invariant specs across a flow.** When a design decision claims that two values are one by
  construction (the law commit and the branch's start point; the pin and the commit it was
  read from), one spec asserts the identity end to end on the real medium — a bare origin, a
  clone, the real adapters — rather than trusting that each component's spec passed. Component
  specs prove each link is correct; only the flow spec proves the links are joined. The spec
  is named in the design's single-owner table (`design-decisions.md`)
- **Git fixtures are adversarial by default.** A clone fixture whose local refs equal origin's
  cannot see a resolution that took the wrong ref. The shared clone fixture
  (`BareGitRepoFixture` and its callers) therefore diverges the clone from origin as its
  default posture: a local branch under the base's name behind origin's tip, and a local tag
  under the same name pointing elsewhere. A spec that needs the converged posture asks for it
  explicitly. Any bare-name resolution then fails an existing spec instead of waiting for a
  regression spec someone thought to write

  The operator's git configuration is adversarial the same way: the whole test build — every
  `Test` task, the `pitest` task and the minions it forks, and the packaged jar the E2E harness
  spawns — runs with `GIT_CONFIG_GLOBAL` pointed at the committed
  `test-fixtures/src/main/resources/adversarial-gitconfig` (design D11 of
  `own-git-transfer-argv`), a global configuration that tries to widen every transfer
  (submodule recursion, prune, a URL rewrite onto `ext::`, a marking credential helper), and
  with an inherited per-process configuration (`GIT_CONFIG_COUNT` naming one inert key), so a
  spec asserting that a transfer strips what the factory process inherited sees a real
  difference rather than an unset that was never set. No
  spec plants a global git configuration of its own (a temporary global file, a `HOME`
  override): `AdversarialGitConfig` in `:test-fixtures` owns the file's meaning, and a spec that
  proves isolation from the operator's configuration calls `assertInEffect(runner)` first, so a
  run outside Gradle — where the file is not in force — fails instead of passing vacuously. A
  side effect is hermeticity: the developer's `~/.gitconfig` reaches no test, so the file itself
  supplies the committer identity the production adapters commit with (without it every such
  commit fails on a CI runner, where git cannot guess one, while passing on a workstation), and a fixture fetch
  spells its source in full (`refs/heads/<branch>:refs/remotes/origin/<branch>`): under
  `fetch.prune=true` git deletes the destination of a short-name source instead of writing it

  The clone's own local configuration is adversarial too (design D6 of
  `own-git-invocation-policy`): every working repository `BareGitRepoFixture.initWorkingRepo`
  builds carries, through `AdversarialLocalConfig` in `:test-fixtures`, a `core.hooksPath`
  directory whose `pre-commit`, `post-checkout` and `reference-transaction` hooks record their run
  and exit 1, `commit.gpgSign=true` with a `gpg.program` that records its run and exits 1, a
  `core.fsmonitor` command that records its run, and `branch.autoSetupMerge=always`. Every planted
  program is the committed stand-in preset `hook-record-refuse`, reached through a per-repository
  link under `.git/gnomish-planted/`, so its marker is that link's `<link>.log`. A git path that
  runs without the factory's invocation policy (`GitInvocation`) therefore leaves a marker, and
  every planted program but the filesystem monitor also fails the operation, so an existing spec
  goes red instead of waiting for a regression spec; a spec asserting the policy held calls
  `assertNothingPlantedRan(repo)`, which names each program that ran and its arguments. The
  fixture's own configuration writes go through `FixtureGitConfig`, since the factory runner
  refuses every configuration write. A spec whose git runs outside the policy on purpose asks for
  `initPlainWorkingRepo` by name, with a comment giving the reason; no spec inherits the plain
  posture silently
