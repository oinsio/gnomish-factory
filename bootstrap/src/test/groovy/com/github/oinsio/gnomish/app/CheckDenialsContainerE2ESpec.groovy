package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR14, design D14 of fix-egress-denial-channel, against a real daemon and a real guard through the
 * run's production check source: a command check refused a destination in the attempt's verification
 * box carries that denial on its result, and the round box's guard does not; two command checks of one
 * box each carry exactly their own; and a box whose self-check probed the guard gives a check that was
 * refused nothing an empty list — the probe is the guard's typed record, no finding.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class CheckDenialsContainerE2ESpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])

    @TempDir
    Path tempDir

    VerificationBoxWorld world

    def cleanup() {
        world?.cleanup()
    }

    /** A command check asking the guard for {@code host}, which the allowlist does not name; it passes whatever the answer. */
    private static VerifyCheck.Executor refusedOnce(String host) {
        VerifyChecks.command("curl -q -sS -o /dev/null --max-time 15 http://${host}/ || true".toString())
    }

    private static StageDefinition stage(List<VerifyCheck> checks) {
        new StageDefinition('work', 'p', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]),
        'i.md', checks, new AutonomyLimits(1), AdvancementMode.AUTO)
    }

    private List<ExecutionResult> runChain(List<VerifyCheck> checks) {
        def definition = new PipelineDefinition('1', new AutonomyLimits(1), [stage(checks)])
        def dispatch = HandAssembledCheckDispatch.dispatch(definition, Files.createDirectories(tempDir.resolve('law')),
                BuiltInEntriesFixture.over(world.runner, new VirtualClock()))
        def workspace = world.attempt()
        try {
            (0..<checks.size()).collect { int index ->
                def check = checks[index] as VerifyCheck.Executor
                def request = new StageExecutor.Request(CONTEXT, stage(checks), workspace, 0, [], new EntryExplanation.NoReason(), check, CheckRef.of(index, check))
                dispatch.bind(check, request.checkRef(), workspace, request.stage()).execute(request)
            }
        } finally {
            world.checks.chainEnded(new AttemptKey(world.taskId, 'work', 0))
        }
    }

    private static List<String> hosts(ExecutionResult result) {
        result.denials()*.finding()*.message()
    }

    // Scenario: sandbox/sandbox-egress / A refused command check shows its denial
    def "FR14: a command check refused a destination in the verification box carries the denial, and the round box's guard does not"() {
        given: 'the attempt\'s round box, and its verification box\'s chain'
        world = new VerificationBoxWorld(tempDir, 'DENY')
        def round = world.support.roundBox().first(TestLaws.empty())

        when:
        def results = runChain([
            refusedOnce('refused-check.gnomish.invalid')
        ])

        then: 'the check\'s result carries the one denial, naming the refused host'
        results.size() == 1
        results[0].status() instanceof ExecutionResult.Completed
        hosts(results[0]).size() == 1
        hosts(results[0])[0].contains('refused-check.gnomish.invalid')

        and: 'the round box\'s guard recorded nothing: the round\'s own denials list does not carry it'
        round.readDenials() == []
    }

    // Scenario: sandbox/sandbox-egress / Checks sharing a box keep their own denials
    // Scenario: sandbox/sandbox-egress / A check box's probe is no finding
    def "FR14: two command checks of one box each carry their own denial, and a check refused nothing carries none"() {
        given:
        world = new VerificationBoxWorld(tempDir, 'SHARED')

        when: 'the chain\'s first check is refused nothing in the self-checked box, then two are refused once each'
        def results = runChain([
            VerifyChecks.command('true'),
            refusedOnce('first-check.gnomish.invalid'),
            refusedOnce('second-check.gnomish.invalid')
        ])

        then: 'the self-check\'s probe is no finding of the first check'
        results*.status().every { it instanceof ExecutionResult.Completed }
        results[0].denials() == []

        and: 'each refused check carries exactly its own denial'
        hosts(results[1]).size() == 1
        hosts(results[1])[0].contains('first-check.gnomish.invalid')
        hosts(results[2]).size() == 1
        hosts(results[2])[0].contains('second-check.gnomish.invalid')
    }
}
