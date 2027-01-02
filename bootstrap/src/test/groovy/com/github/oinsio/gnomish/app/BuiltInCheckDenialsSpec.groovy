package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.check.ShellCommandCheckRunner
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Design D14 of fix-egress-denial-channel, at the binding of a built-in: a verdict built-in's check
 * try reads the box the run's check source holds across the chain, through the check round, once per
 * try — so two command checks of one box, run one after the other, each carry the denials the box
 * recorded during their own try — and on the host, where the source holds no box, a check carries
 * none. The source here holds a host environment as its box and answers each read with the slice a
 * real guard would (that slice is the guard reader's, pinned by {@code EgressGuardSpec}).
 *
 * <p>FR14 of fix-egress-denial-channel.
 */
class BuiltInCheckDenialsSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])

    @TempDir
    Path root

    static Denial denial(String host, String event) {
        new Denial(new Finding("egress denied: ${host}".toString(), host, null), new DenialIdentity('start-1', event))
    }

    /** A check source holding one box across the chain, each read answering the next slice. */
    final class HeldBoxSource implements CheckEnvironmentSource {
        final List<List<Denial>> slices
        final List<String> steps = []

        HeldBoxSource(List<List<Denial>> slices) {
            this.slices = new ArrayList<>(slices)
        }

        @Override
        Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
            def box = new HostTaskExecutionEnvironment(root, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
            box.materialize('held', null)
            steps << 'acquire ' + check.checkId()
            new Acquired() {
                        TaskExecutionEnvironment environment() {
                            box
                        }

                        void close() {
                            steps << 'close'
                        }
                    }
        }

        @Override
        void chainEnded(AttemptKey key) {}

        @Override
        List<Denial> heldBoxDenials() {
            steps << 'read'
            slices.isEmpty() ? [] : slices.removeFirst()
        }
    }

    private static StageDefinition stage(List<VerifyCheck> checks) {
        new StageDefinition('build', 'p', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]),
        'i.md', checks, new AutonomyLimits(1), AdvancementMode.AUTO)
    }

    private CheckDispatch dispatch(List<VerifyCheck> checks, ShellCommandCheckRunner shell) {
        def definition = new PipelineDefinition('1', new AutonomyLimits(1), [stage(checks)])
        HandAssembledCheckDispatch.dispatch(definition, root.resolve('law'), BuiltInEntriesFixture.over(shell, new VirtualClock()))
    }

    private ExecutionResult run(CheckDispatch dispatch, List<VerifyCheck> checks, int index) {
        def check = checks[index] as VerifyCheck.Executor
        def workspace = new DirectoryWorkspace(root)
        def request = new StageExecutor.Request(CONTEXT, stage(checks), workspace, 0, [], new EntryExplanation.NoReason(), check, CheckRef.of(index, check))
        dispatch.bind(check, request.checkRef(), workspace, request.stage()).execute(request)
    }

    private ShellCommandCheckRunner runner(CheckEnvironmentSource source) {
        new ShellCommandCheckRunner(new VirtualClock()).forRun(TestChildEnvironment.hostAllowlist(), TestLaws.empty()).withEnvironments(source)
    }

    // Scenario: sandbox/sandbox-egress / Checks sharing a box keep their own denials
    def "FR14: two command checks in one held box each carry exactly the denials of their own try"() {
        given:
        def first = denial('one.example', '1')
        def second = denial('two.example', '2')
        def source = new HeldBoxSource([[first], [second]])
        List<VerifyCheck> checks = [
            VerifyChecks.command('true'),
            VerifyChecks.command('true ')
        ]
        def dispatch = dispatch(checks, runner(source))

        when:
        def ran = [
            run(dispatch, checks, 0),
            run(dispatch, checks, 1)
        ]

        then: 'each check read the held box once, after its command and before the next acquired'
        ran*.denials() == [[first], [second]]
        source.steps == [
            'acquire true',
            'close',
            'read',
            'acquire true ',
            'close',
            'read'
        ]
    }

    def "FR14: a built-in that runs in-process reads the held box as well, a box with nothing new answering none"() {
        given:
        def late = denial('late.example', '3')
        def source = new HeldBoxSource([[late], []])
        List<VerifyCheck> checks = [
            VerifyChecks.builtin('missing.txt'),
            VerifyChecks.builtin('other.txt')
        ]
        def dispatch = dispatch(checks, runner(source))

        when:
        def ran = [
            run(dispatch, checks, 0),
            run(dispatch, checks, 1)
        ]

        then:
        ran*.denials() == [[late], []]
        source.steps == ['read', 'read']
    }

    // Scenario: sandbox/sandbox-egress / A check on the host records no denial
    def "FR14: a command check on the host, whose source holds no box, carries an empty denials list"() {
        given: 'the run\'s host source, as a run without boxes binds it'
        List<VerifyCheck> checks = [VerifyChecks.command('true')]
        def dispatch = dispatch(checks, new ShellCommandCheckRunner(new VirtualClock()).forRun(TestChildEnvironment.hostAllowlist(), TestLaws.empty()))

        when:
        def result = run(dispatch, checks, 0)

        then:
        result.status() instanceof ExecutionResult.Completed
        result.denials() == []
    }
}
