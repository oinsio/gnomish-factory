package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR8, design D11 of harden-verification-integrity, against a real daemon through the run's
 * production check source: an attempt's command checks run in one verification box created from the
 * attempt commit, never in the round's box — a process the round left behind, rewriting the file the
 * check reads, is not in the verification box and cannot change the check's result, and a second
 * check of the chain sees what the first installed outside the working copy. The chain's end
 * disposes the box; its end over a pass, a blocking failure and a cannot-verify is pinned by {@code
 * VerificationBoxChainEndE2ESpec}.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class VerificationBoxContainerE2ESpec extends Specification {

    /** The leftover's own command line carries this word; a check searches for it as {@code tamp[e]red}. */
    private static final String LEFTOVER = "sh -c 'while :; do echo tampered > result.txt; sleep 0.05; done'"
    /** Passes only if the file it wrote still holds its own word a second later and no leftover runs beside it. */
    private static final String OWN_RESULT = 'echo own > result.txt && sleep 1 && test "$(cat result.txt)" = own && ' +
    "! (for p in /proc/[0-9]*; do tr '\\0' ' ' < \$p/cmdline 2>/dev/null; echo; done | grep -q 'tamp[e]red')"

    @TempDir
    Path tempDir

    VerificationBoxWorld world

    def cleanup() {
        world?.cleanup()
    }

    private static int inBox(TaskExecutionEnvironment e, String script) {
        def handle = e.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        handle.output().stream().readAllBytes()
        handle.waitForExit()
    }

    private static String outputInBox(TaskExecutionEnvironment e, String script) {
        def handle = e.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8).trim()
        handle.waitForExit()
        out
    }

    private static boolean passed(VerdictAnswer answer) {
        answer instanceof VerdictAnswer.Sarif && (answer as VerdictAnswer.Sarif).results().isEmpty()
    }

    // Scenario: sandbox/execution-environment / A process left by the round cannot change a check's result
    def "FR8: a process the round left rewriting the file a check reads cannot change the check's result"() {
        given: 'the round left a process rewriting result.txt in its working copy'
        world = new VerificationBoxWorld(tempDir, 'LEFT')
        def round = world.support.roundBox().first(TestLaws.empty())
        inBox(round, 'nohup ' + LEFTOVER + ' >/dev/null 2>&1 &')

        when: 'the attempt\'s check runs'
        def answer = ShellCheckRounds.answerOf(ShellCheckRounds.run(world.runner, VerifyChecks.command(OWN_RESULT), world.attempt()))

        then: 'the leftover is live in the round box, where the same script fails'
        outputInBox(round, 'sleep 0.3; cat result.txt') == 'tampered'
        inBox(round, OWN_RESULT) != 0

        and: 'in the verification box the check read its own result: it passed'
        passed(answer)

        cleanup:
        world?.checks?.chainEnded(new AttemptKey(world.taskId, 'work', 0))
    }

    // Scenario: sandbox/execution-environment / Checks of one attempt share one verification box
    def "FR8: the second check of a chain sees what the first installed outside the working copy, in one box"() {
        given:
        world = new VerificationBoxWorld(tempDir, 'SHARE')
        def install = VerifyChecks.command('mkdir -p /tmp/deps && echo installed > /tmp/deps/marker')
        def test = VerifyChecks.command('test "$(cat /tmp/deps/marker)" = installed')

        when: 'the chain\'s two checks run, the first closing its hold before the second acquires'
        def installed = ShellCheckRounds.answerOf(ShellCheckRounds.run(world.runner, install, world.attempt()))
        def afterInstall = world.verificationObjects()
        def tested = ShellCheckRounds.answerOf(ShellCheckRounds.run(world.runner, test, world.attempt()))
        def afterTest = world.verificationObjects()

        then: 'both passed, in the one box the first check created, which outlived each check'
        passed(installed)
        passed(tested)
        !afterInstall.isEmpty()
        afterTest == afterInstall

        when: 'the engine reports the chain ended'
        world.checks.chainEnded(new AttemptKey(world.taskId, 'work', 0))

        then: 'the box is gone'
        world.verificationObjects().isEmpty()
    }
}
