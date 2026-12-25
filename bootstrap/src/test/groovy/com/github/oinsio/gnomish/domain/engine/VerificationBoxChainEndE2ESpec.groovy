package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.app.ShellCheckRounds
import com.github.oinsio.gnomish.app.VerificationBoxWorld
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR8, design D11 of harden-verification-integrity, against a real daemon: the engine's own verify
 * chain, its {@code VerifyChainEnd} the run's production check source — as {@code RunAssembler}
 * wires it — runs the attempt's command checks in one verification box, which outlives each check
 * and is gone once the chain ended: after every check passed, after a blocking check failed, and
 * after a check could not be verified. A chain run again gets a box of its own.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class VerificationBoxChainEndE2ESpec extends Specification {

    private static final VerifyCheck.Executor INSTALL = VerifyChecks.command('echo installed > /tmp/marker')
    private static final VerifyCheck.Executor SEES_INSTALL = VerifyChecks.command('test -f /tmp/marker')
    private static final VerifyCheck.Executor BLOCKS = VerifyChecks.command('exit 1')
    /** A check whose executor cannot be reached: the round throws, the chain reads it as cannot-verify. */
    private static final VerifyCheck.Executor UNREACHABLE = VerifyChecks.builtin('files_exist', [files: ['x']])

    @TempDir
    Path tempDir

    VerificationBoxWorld world
    /** The verification box's objects as each check after the first began. */
    List<List<String>> heldAtCheck = []

    def cleanup() {
        world?.cleanup()
    }

    // Scenario: sandbox/execution-environment / The verification box ends with the chain
    def "FR8: the verification box outlives each check and is gone when the chain #endedOn"() {
        given:
        world = new VerificationBoxWorld(tempDir, 'END')

        when:
        def result = chain([INSTALL, last])

        then: 'the second check found the first check\'s box, and the chain ended as named'
        heldAtCheck.size() == 1
        !heldAtCheck[0].isEmpty()
        result.results*.verdict*.class == [Verdict.Pass, verdict]

        and: 'no object of the verification box is left'
        world.verificationObjects().isEmpty()

        where:
        endedOn | last || verdict
        'passed every check' | SEES_INSTALL || Verdict.Pass
        'failed on a blocking check' | BLOCKS || Verdict.Fail
        'could not verify a check' | UNREACHABLE || Verdict.CannotVerify
    }

    def "FR8: a chain run again gets a new verification box"() {
        given:
        world = new VerificationBoxWorld(tempDir, 'AGAIN')

        when:
        chain([INSTALL, SEES_INSTALL])
        chain([INSTALL, SEES_INSTALL])

        then: 'each chain held a box of its own'
        heldAtCheck.size() == 2
        heldAtCheck.every { !it.isEmpty() }
        heldAtCheck[0].intersect(heldAtCheck[1]).isEmpty()
        world.verificationObjects().isEmpty()
    }

    /** The engine's verify chain over the world's check source; its command checks run for real. */
    private VerificationResult chain(List<VerifyCheck> checks) {
        def time = VirtualTimeEquipment.create()
        def listener = new RecordingEventListener()
        def persistence = new InMemoryAttemptPersistence()
        def ran = [0]
        def executor = new StageExecutor() {
                    @Override
                    ExecutionResult execute(StageExecutor.Request request) {
                        if (ran[0]++ > 0) {
                            heldAtCheck << world.verificationObjects()
                        }
                        if (request.check().executorName() == UNREACHABLE.executorName()) {
                            throw new IllegalStateException('the executor is unreachable')
                        }
                        ShellCheckRounds.run(world.runner, request.check(), request.workspace())
                    }

                    @Override
                    ExecutionResult poll(StageExecutor.Request request, PendingTurn turn) {
                        throw new UnsupportedOperationException('no check of this chain polls')
                    }
                }
        def ports = new EnginePorts(executor, listener, persistence, time, RoundIdentity.inPlace())
        def orchestrator = new VerifyOrchestrator(new CheckRounds(ports, new PendingPoll(executor, persistence, time, listener)),
                DescribedExecutors.none(), time.clock(), listener, world.checks)
        orchestrator.verify(VerifyingStages.of(checks), new TaskContext(world.taskId, UntrustedText.tracker('t'),
                UntrustedText.tracker('b'), []), world.attempt(), new AttemptKey(world.taskId, 'work', 0),
                StartStates.at('work'), null)
    }
}
