package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.program.ProgramRoundEquipment
import com.github.oinsio.gnomish.adapter.check.FilesExistExecutor
import com.github.oinsio.gnomish.adapter.check.ShellExecutor
import com.github.oinsio.gnomish.adapter.check.http.HttpExecutor
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.adapter.scm.ScmConnectionReader
import com.github.oinsio.gnomish.adapter.scm.status.ScmStatusExecutor
import com.github.oinsio.gnomish.app.describe.ExecutorRoles
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.git.LastRegisteredCommit
import com.github.oinsio.gnomish.app.port.secrets.SecretsProvider
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.SideStageLaw
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.executorcontract.Capability
import com.github.oinsio.gnomish.executorcontract.ExecutorName
import com.github.oinsio.gnomish.httpegress.OperatorEgress
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, FR13 of migrate-verify-to-executor-contract (design D18 as amended 2026-11-10): the run's
 * {@link ExecutorRegistry} holds an entry per name — its describe and its long-lived collaborators —
 * and binds the executor at resolution. Each verdict built-in a check names gets an entry carrying
 * its own describe; a resolution binds a new executor to the check and the working copy it is given,
 * so nothing bound is kept; a built-in no check names gets no entry, and an SCM built-in's entry
 * exists only over the connection run assembly admitted.
 */
class ExecutorRegistryEntrySpec extends Specification {

    @TempDir
    Path workingCopy

    def clock = new VirtualClock()

    private static final VerifyCheck.Executor FILES = VerifyChecks.builtin('files', [files: ['a']])
    private static final VerifyCheck.Executor SHELL = VerifyChecks.command('true')
    private static final VerifyCheck.Executor HTTP = VerifyChecks.external('probe', 'http',
    [url: 'http://127.0.0.1/'], Duration.ofSeconds(1), Duration.ofMinutes(1), VerifyCheck.TimeoutClass.QUALITY, [])
    private static final VerifyCheck.Executor STATUS = new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR,
    'scm-status', 'ci', [:], Duration.ofSeconds(1), Duration.ofMinutes(1), VerifyCheck.TimeoutClass.QUALITY, [],
    Threshold.ERROR, ['build'], Severity.DEFAULT)

    private static PipelineDefinition law(List<VerifyCheck> checks) {
        new PipelineDefinition('1', new AutonomyLimits(3), [
            new StageDefinition('build', 'p', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
            'i.md', checks, new AutonomyLimits(3), AdvancementMode.AUTO)
        ])
    }

    private ExecutorRegistry registry(List<VerifyCheck> checks, DescribedLaw described = DescribedLaws.none()) {
        registryOf(law(checks), described)
    }

    private ProgramRoundEquipment equipment() {
        new ProgramRoundEquipment(ProgramBounds.DEFAULTS, VirtualTimeEquipment.on(clock),
                TestChildEnvironment.hostAllowlist().programGrant(), Path.of('/tmp'), LastRegisteredCommit.NONE)
    }

    private ExecutorRegistry registryOf(PipelineDefinition definition, DescribedLaw described) {
        def equipment = equipment()
        ExecutorRegistry.of(described, definition, PipelineLaw.ofContent([:]), equipment,
        BuiltInEntriesFixture.of(clock, [GNOMISH_SCM_STATUS_TOKEN: 't']), null, AgentEntryFixture.idle(equipment))
    }

    private static String registered(ExecutorRegistry registry) {
        try {
            registry.resolve(new ExecutorName('none-such'))
            return null
        } catch (IllegalStateException e) {
            return e.message
        }
    }

    // FR14 of extract-agent-round-runner (D12): the claude entry is registered in every run
    def "FR13: a law whose checks name no built-in registers the command built-in and the claude entry only"() {
        expect:
        registered(registry([])).endsWith('registered: [claude, command]')
    }

    def "FR1, FR13: the #name entry carries its built-in's describe and binds a new #type to each resolution"() {
        given:
        def entry = registry([FILES, SHELL, HTTP]).resolve(new ExecutorName(name))
        def workspace = new DirectoryWorkspace(workingCopy)

        when:
        def first = entry.executor(check, CheckRef.of(0, check), workspace, VerifyingStages.of([]))
        def second = entry.executor(check, CheckRef.of(0, check), workspace, VerifyingStages.of([]))

        then:
        entry.name() == new ExecutorName(name)
        entry.describe() == describe
        type.isInstance(first)
        type.isInstance(second)
        !first.is(second)

        where:
        name | check | type || describe
        'files-exist' | FILES | FilesExistExecutor || FilesExistExecutor.describeAnswer()
        'shell' | SHELL | ShellExecutor || ShellExecutor.describeAnswer()
        'http' | HTTP | HttpExecutor || HttpExecutor.describeAnswer()
    }

    // FR1, FR6: a provider: http check — the loader maps it to executor http with the EXTERNAL token
    //     (VerifyCheckMapperSpec) — resolves from the executor registry and binds the http built-in,
    //     the same resolution path every verdict executor takes; no check-provider registry exists
    //     (task 5.2).
    // Scenario: verification/http-check-provider / http provider resolves like any other
    def "FR1, FR6: an external provider: http check resolves from the executor registry like any verdict executor"() {
        given:
        def entry = registry([HTTP]).resolve(new ExecutorName(HTTP.executorName()))

        expect:
        HTTP.token() == VerifyCheck.Token.EXTERNAL
        entry.name() == new ExecutorName('http')
        entry.executor(HTTP, CheckRef.of(0, HTTP), new DirectoryWorkspace(workingCopy), VerifyingStages.of([])) instanceof HttpExecutor
    }

    def "FR13: an scm-status check gets its entry only over the connection run assembly admitted"() {
        given:
        def admitted = new BuiltInConnections(['scm-status': [('api-url'): 'http://127.0.0.1:3000', repo: 'acme/widgets']],
        new ScmConnectionReader(ConnectionProfiles.none(), new OperatorEgress(['loopback'])), { String n ->
            Optional.of('t')
        } as SecretsProvider).admit(law([STATUS]))
        def connected = DescribedLaws.connected((admitted as BuiltInConnections.Admission.Admitted).connections())

        when:
        def entry = registry([STATUS], connected).resolve(new ExecutorName('scm-status'))

        then:
        entry.describe().egress() == ['127.0.0.1']
        entry.executor(STATUS, CheckRef.of(0, STATUS), AttemptCommitWorkspaces.at('abc'), VerifyingStages.of([])) instanceof ScmStatusExecutor

        and: 'a run that admitted no connection — one that runs no stage — registers none'
        registered(registry([STATUS])).endsWith('registered: [claude, command]')
    }

    def "FR13: a check entry binds no stage round, and a stage entry no check round"() {
        given:
        def registry = registry([FILES])

        when:
        registry.resolve(new ExecutorName('files-exist')).rounds()

        then:
        def stage = thrown(IllegalStateException)
        stage.message == "executor 'files-exist' runs check rounds only, not a stage's"

        when:
        registry.resolve(new ExecutorName('command')).executor(FILES, CheckRef.of(0, FILES), new DirectoryWorkspace(workingCopy), VerifyingStages.of([]))

        then:
        def check = thrown(IllegalStateException)
        check.message == "executor 'command' runs no check round in this run"

        and: 'the stage entry binds its round executor to an open round\'s environment'
        registry.resolve(new ExecutorName('command')).rounds().executor(Stub(TaskExecutionEnvironment)) != null
    }

    // FR7 of add-decision-arbiter (D2): a consult binds through an entry's check half in an environment
    //     of its own; an entry with none — a verdict built-in, a stage built-in — binds no consult
    def "FR7: an entry with no check half of its own binds no consult: #name"() {
        when:
        registry([FILES]).resolve(new ExecutorName(name)).consulted(new DirectoryWorkspace(workingCopy))

        then:
        def refused = thrown(IllegalStateException)
        refused.message == "executor '${name}' binds no decision round in this run"

        where:
        name << ['files-exist', 'command']
    }

    // FR13 of extract-agent-round-runner (D12): the identity of the single-owner row — the roles the
    //     real command entry describes are the ones the judge role rule reads
    def "FR13: the command entry's describe lists exactly the command built-in's owned roles"() {
        expect:
        registry([]).resolve(new ExecutorName(BuiltInExecutors.COMMAND)).describe().roles() ==
        BuiltInExecutors.COMMAND_ROLES.collect {
            ExecutorRoles.contract(it)
        }
    }

    // FR5 of add-signal-transitions (D24): the identity of the single-owner row Capability.SIGNALS. The
    //     load rule refuses a command stage by BuiltInExecutors.COMMAND_GIVES_SIGNALS and leaves an
    //     agent-cli stage to claude, so the real entries' describes must say the same.
    def "FR5: the command entry's describe declares signals exactly when its built-in's statement says so, and the claude entry's does"() {
        given: 'the entry the factory composes over the Claude dialect, not the fixture over the fake one'
        def claude = ClaudeEntry.of(new FactoryProperties(null, null, null, null), ChildEnvAllowlist.none(),
                PipelineLaw.ofContent([:]), equipment(), null, TestLaws.empty())

        expect:
        registry([]).resolve(new ExecutorName(BuiltInExecutors.COMMAND)).describe().capabilities().contains(Capability.SIGNALS) ==
        BuiltInExecutors.COMMAND_GIVES_SIGNALS
        claude.name() == new ExecutorName(BuiltInExecutors.CLAUDE)
        claude.describe().capabilities().contains(Capability.SIGNALS)
    }

    // FR2 of add-signal-transitions: a rule may enter the side stage, so its checks' built-ins are registered
    def "FR2: the built-in a side stage's check names is registered"() {
        expect:
        registered(registryOf(SideStageLaw.aside(law([SHELL])), DescribedLaws.none())).endsWith('registered: [claude, command, shell]')
    }
}
