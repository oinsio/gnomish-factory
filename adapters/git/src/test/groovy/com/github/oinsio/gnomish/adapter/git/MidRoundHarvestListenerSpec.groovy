package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gittransfer.GitTransfer
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR5 of add-sandbox-core, "Mid-round tip movement in a box is pushed"
 * scenario of the git-task-persistence delta: {@link MidRoundHarvestListener}
 * polls the environment rate-limited on agent progress events — harvest, then
 * a best-effort push when the harvested tip moved. A refused harvest skips the
 * push with a WARN and never throws; the rate limit caps how often a
 * commit-spamming gnome can cause a fetch at all. The environment is faked (a
 * closure that advances the branch, simulating a harvested in-box commit); the
 * factory clone and origin are real local repos.
 *
 * <p>A harvest that keeps failing must not cost one WARN per progress event: failures go through a
 * {@link RepeatSuppressor} and this asserts the edges it produces (FR4, UX3 of
 * harden-logging-observability).
 */
class MidRoundHarvestListenerSpec extends Specification implements PlumbingCommitFixture {

    static final String BRANCH = 'gnomish/PROJ-9'

    /** The poll rate limit every feature drives the listener under. */
    static final Duration MIN_INTERVAL = Duration.ofSeconds(30)

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def toolEvent = new AgentProgressEvent.ToolStarted(UntrustedText.agent('Bash'))

    Path clone
    Path origin
    /** One virtual time source for the listener and its suppressor, so the roll-up elapses instantly. */
    VirtualClock clock = new VirtualClock(Instant.parse('2026-08-08T10:00:00Z'))

    RepeatSuppressor suppressor = new RepeatSuppressor(clock, RepeatSuppressor.DEFAULT_ROLL_UP_INTERVAL)

    def setup() {
        clone = initWorkingRepo(tempDir, 'factory-clone')
        commit(clone, 'a.txt', 'first')
        gitOutput(clone, 'branch', BRANCH)
        // The round opens on a registered closing commit, and the box's branch starts there: a
        // harvest of an unchanged box lands the branch tip in the quarantine.
        gitOutput(clone, 'update-ref', 'refs/gnomish-factory/PROJ-9', 'refs/heads/' + BRANCH)
        gitOutput(clone, 'update-ref', 'refs/gnomish-quarantine/PROJ-9', 'refs/heads/' + BRANCH)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(clone, 'origin', origin.toString())
    }

    private static TaskExecutionEnvironment environment(Closure onHarvest) {
        [harvest: onHarvest] as TaskExecutionEnvironment
    }

    private MidRoundHarvestListener listener(
            TaskExecutionEnvironment env,
            Duration interval = MIN_INTERVAL,
            MidRoundPollContext context = new MidRoundPollContext('PROJ-9', BRANCH, suppressor),
            GitRunner admissionRunner = runner) {
        new MidRoundHarvestListener(env, new HarvestAdmission(admissionRunner, clone), gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH),
                AdmissionRule.midRound(new com.github.oinsio.gnomish.domain.engine.AttemptKey('PROJ-9', 'implement', 0), com.github.oinsio.gnomish.domain.engine.RoundToken.of('a' * 40)), clock, interval, context)
    }

    // Scenario: git/git-task-persistence / Mid-round tip movement in a box is pushed
    def "FR5: a moved harvested tip is pushed best-effort to origin"() {
        given: 'an environment whose harvest lands one new commit on the branch'
        String pushed = null
        def l = listener(environment({
            pushed = harvestLands(clone, 'PROJ-9', 'in-box commit')
        }))

        when:
        l.onProgress(toolEvent)

        then: 'the admission moved the branch to the harvested tip, and origin has it'
        gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH) == pushed
        gitOutput(origin, 'rev-parse', 'refs/heads/' + BRANCH) == pushed

        and: 'FR21 of harden-verification-integrity: the same atomic push carried the register, unmoved'
        gitOutput(origin, 'rev-parse', 'refs/gnomish-factory/PROJ-9') == gitOutput(clone, 'rev-parse', 'refs/gnomish-factory/PROJ-9')
        gitOutput(clone, 'rev-parse', 'refs/gnomish-factory/PROJ-9') != pushed
    }

    def "FR5: an unchanged harvested tip pushes nothing"() {
        given:
        def l = listener(environment({ }))

        when:
        l.onProgress(toolEvent)

        then: 'origin never saw the branch'
        runner.run(origin, 'rev-parse', '--verify', 'refs/heads/' + BRANCH).exitCode() != 0
    }

    // Scenario: git/git-task-persistence / Tip observation is a rate-limited factory-side poll
    def "FR5: polls inside the rate-limit window are skipped — the box cannot cause a fetch storm"() {
        given:
        def harvests = 0
        def l = listener(environment({ harvests++ }), MIN_INTERVAL)

        when: 'three events land within the interval'
        l.onProgress(toolEvent)
        clock.advance(Duration.ofSeconds(5))
        l.onProgress(toolEvent)
        clock.advance(Duration.ofSeconds(5))
        l.onProgress(toolEvent)

        then: 'only the first polled'
        harvests == 1

        when: 'the interval elapses'
        clock.advance(Duration.ofSeconds(30))
        l.onProgress(toolEvent)

        then:
        harvests == 2
    }

    def "FR5: a poll landing exactly at the rate-limit boundary is allowed, not skipped"() {
        given:
        def harvests = 0
        def l = listener(environment({ harvests++ }), MIN_INTERVAL)

        when: 'the second event lands exactly minInterval after the first poll'
        l.onProgress(toolEvent)
        clock.advance(Duration.ofSeconds(30))
        l.onProgress(toolEvent)

        then: 'elapsed == minInterval already satisfies the rate limit'
        harvests == 2
    }

    // Scenario: git/git-task-persistence / A failed harvest skips the push
    // Scenario: git/git-task-persistence / A refused mid-round harvest leaves the verdict to the round boundary
    def "FR5: a failed harvest skips the push and never throws — the round boundary keeps the verdict"() {
        given:
        def l = listener(environment({
            harvestLands(clone, 'PROJ-9', 'in-box commit')
            throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
        }))

        when:
        def events = LogCaptureSupport.capture(MidRoundHarvestListener, Level.WARN) {
            l.onProgress(toolEvent)
        }

        then: 'no exception escapes the listener and nothing was pushed'
        noExceptionThrown()
        runner.run(origin, 'rev-parse', '--verify', 'refs/heads/' + BRANCH).exitCode() != 0

        and: 'the skipped push is announced once, so the refusal is not silent'
        events.size() == 1
        events[0].formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
    }

    def "FR4, UX3: an environment that cannot be harvested all round is announced once, then counted"() {
        given: 'a harvest that fails on every poll of the round'
        def l = listener(environment({
            throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
        }))
        def logs = LogCaptureSupport.attach(MidRoundHarvestListener, Level.DEBUG)

        when: 'five polls, each a minute apart — inside the roll-up interval'
        5.times {
            l.onProgress(toolEvent)
            clock.advance(Duration.ofMinutes(1))
        }

        then: 'the console carries the fault once, with the throwable on it'
        def warnings = logs.list.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
        warnings[0].formattedMessage.contains('taskId=PROJ-9')
        warnings[0].throwableProxy.className == HarvestFailedException.name

        and: 'the other four polls are diagnosis-only and carry the running count'
        def repeats = logs.list.findAll { it.level == Level.DEBUG }
        repeats.size() == 4
        repeats.last().formattedMessage.contains('5x')

        cleanup:
        logs.detach()
    }

    // FR4: the streak identity of a fault is its type plus its own words (FailureReason), never the
    // message alone — two different faults that both carry no message are two pieces of news, and
    // reading them as one streak silences the second fault's arrival entirely.
    def "FR4: two different faults with no message each restart the streak"() {
        given: 'a harvest whose fault type changes between polls, neither carrying a message'
        def faults = [
            new IllegalStateException(),
            new UnsupportedOperationException()
        ].iterator()
        def l = listener(environment({
            throw faults.next()
        }))
        def logs = LogCaptureSupport.attach(MidRoundHarvestListener, Level.DEBUG)

        when: 'two polls, a minute apart — well inside the roll-up interval'
        2.times {
            l.onProgress(toolEvent)
            clock.advance(Duration.ofMinutes(1))
        }

        then: 'each fault is announced on its own — the second is news, not more of the first'
        def warnings = logs.list.findAll { it.level == Level.WARN }
        warnings.size() == 2
        warnings*.throwableProxy*.className == [
            IllegalStateException.name,
            UnsupportedOperationException.name
        ]

        and: 'neither is demoted to a counted repeat'
        logs.list.findAll { it.level == Level.DEBUG }.isEmpty()

        cleanup:
        logs.detach()
    }

    // FR15 of harden-logging-observability: the roll-up is the other edge of the same suppression,
    // and it is the one an operator acts on — "still failing, 6 times over 5 minutes" is what says
    // the outage is not a blip. The audit found this branch dark while the first-occurrence branch
    // was pinned, which is why it gets its own scenario rather than an extra assertion above.
    def "FR15: a harvest still failing past the roll-up interval is announced again, with its count"() {
        given: 'a harvest that fails on every poll of the round'
        def l = listener(environment({
            throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
        }))
        def logs = LogCaptureSupport.attach(MidRoundHarvestListener, Level.DEBUG)

        when: 'five polls inside the roll-up interval, then one past it'
        5.times {
            l.onProgress(toolEvent)
            clock.advance(Duration.ofMinutes(1))
        }
        l.onProgress(toolEvent)

        then: 'the sixth poll re-announces the streak rather than counting quietly'
        def rollUps = logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED_ROLLUP.head())
        }
        rollUps.size() == 1
        rollUps[0].level == Level.WARN
        rollUps[0].formattedMessage.contains('6x')
        // The streak opened on the first poll and the sixth lands five minutes later, which is
        // exactly the roll-up interval.
        rollUps[0].formattedMessage.contains('over PT5M')
        rollUps[0].formattedMessage.contains('taskId=PROJ-9')
        rollUps[0].throwableProxy.className == HarvestFailedException.name

        cleanup:
        logs.detach()
    }

    // FR4: one suppressor serves every round of the process, so the streak key must namespace by
    // branch — otherwise a second task's very first failed harvest reads as a repeat of a streak
    // belonging to a round it has nothing to do with, and never reaches the console at all.
    def "FR4: two rounds on different branches keep separate streaks"() {
        given: 'a second task branch, and a harvest that fails for both'
        def otherBranch = 'gnomish/PROJ-10'
        gitOutput(clone, 'branch', otherBranch)
        def failing = environment({
            throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
        })

        and: 'the first round has already spent a failure — captured, so no WARN escapes unwatched'
        LogCaptureSupport.capture(MidRoundHarvestListener, Level.WARN) {
            listener(failing).onProgress(toolEvent)
        }
        clock.advance(Duration.ofMinutes(1))

        when: 'an unrelated round on the other branch fails for the first time'
        def events = LogCaptureSupport.capture(MidRoundHarvestListener, Level.DEBUG) {
            listener(failing, MIN_INTERVAL, new MidRoundPollContext('PROJ-10', otherBranch, suppressor))
            .onProgress(toolEvent)
        }

        then: 'it is that round\'s own first occurrence — a WARN, not someone else\'s repeat'
        def warnings = events.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.contains('taskId=PROJ-10')
    }

    def "FR4: a harvest that works again announces the recovery and its outage"() {
        given: 'a harvest that refuses once, then succeeds'
        def refuse = true
        def l = listener(environment({
            if (refuse) {
                throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
            }
        }))
        def logs = LogCaptureSupport.attach(MidRoundHarvestListener)

        when:
        l.onProgress(toolEvent)
        refuse = false
        clock.advance(Duration.ofMinutes(2))
        l.onProgress(toolEvent)

        then: 'one INFO ends the streak the WARN opened'
        def recovery = logs.list.find { it.level == Level.INFO }
        recovery.formattedMessage.contains('mid-round harvest recovered after 1 failure(s)')
        recovery.formattedMessage.contains('PT2M')

        cleanup:
        logs.detach()
    }

    // Scenario: git/git-task-persistence / A refused mid-round harvest leaves the verdict to the round boundary
    def "FR13: a harvested range the admission refuses moves nothing, pushes nothing, and is announced once"() {
        given: 'a harvest whose in-box commit carries a service subject'
        def branchBefore = gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH)
        def l = listener(environment({
            harvestLands(clone, 'PROJ-9', 'gnomish: cleanup')
        }))

        when:
        def events = LogCaptureSupport.capture(MidRoundHarvestListener, Level.WARN) {
            l.onProgress(toolEvent)
        }

        then: 'the branch is where it was, and origin never saw it'
        noExceptionThrown()
        gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH) == branchBefore
        runner.run(origin, 'rev-parse', '--verify', 'refs/heads/' + BRANCH).exitCode() != 0

        and:
        events.size() == 1
        events[0].formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
        events[0].formattedMessage.contains('mid-round admission')
    }

    def "FR13: a range the admission could not judge is announced once, and its recovery after it"() {
        given: 'an admission whose register disappears, then comes back'
        def l = listener(environment({
            harvestLands(clone, 'PROJ-9', 'in-box commit')
        }))
        def registered = gitOutput(clone, 'rev-parse', 'refs/gnomish-factory/PROJ-9')
        gitOutput(clone, 'update-ref', '-d', 'refs/gnomish-factory/PROJ-9')
        def logs = LogCaptureSupport.attach(MidRoundHarvestListener)

        when:
        l.onProgress(toolEvent)
        gitOutput(clone, 'update-ref', 'refs/gnomish-factory/PROJ-9', registered)
        clock.advance(Duration.ofMinutes(1))
        l.onProgress(toolEvent)

        then:
        logs.list.findAll { it.level == Level.WARN }.size() == 1
        logs.list.find {
            it.level == Level.INFO
        }.formattedMessage.contains('mid-round admission recovered')

        cleanup:
        logs.detach()
    }

    def "FR13: an admission read cut off before git answered is one suppressed line, never a throw"() {
        given: 'a harvest that lands a commit, and an admission whose read of the pair is interrupted'
        def branchBefore = gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH)
        def l = listener(environment({
            harvestLands(clone, 'PROJ-9', 'in-box commit')
        }), MIN_INTERVAL, new MidRoundPollContext('PROJ-9', BRANCH, suppressor), new RegisterReadCutOff(runner))

        when:
        def events = LogCaptureSupport.capture(MidRoundHarvestListener, Level.WARN) {
            l.onProgress(toolEvent)
        }

        then: 'nothing moved, and the poll reported the read through its own suppressed line'
        noExceptionThrown()
        gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH) == branchBefore
        events.size() == 1
        events[0].formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
        events[0].formattedMessage.contains('mid-round admission')
    }

    def "FR13: a range the admission could not judge is judged again on the next poll, without a new gnome commit"() {
        given: 'one in-box commit, harvested once; the register is missing at the first poll'
        String landed = null
        def l = listener(environment({
            if (landed == null) {
                landed = harvestLands(clone, 'PROJ-9', 'in-box commit')
            }
        }))
        def registered = gitOutput(clone, 'rev-parse', 'refs/gnomish-factory/PROJ-9')
        gitOutput(clone, 'update-ref', '-d', 'refs/gnomish-factory/PROJ-9')

        when: 'the register comes back and the next poll sees the same harvested tip'
        l.onProgress(toolEvent)
        gitOutput(clone, 'update-ref', 'refs/gnomish-factory/PROJ-9', registered)
        clock.advance(Duration.ofMinutes(1))
        l.onProgress(toolEvent)

        then: 'the same range is admitted and pushed'
        gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH) == landed
        gitOutput(origin, 'rev-parse', 'refs/heads/' + BRANCH) == landed
    }

    /** A runner whose read of the task's branch and register is cut off before git answered. */
    private static final class RegisterReadCutOff implements GitRunner {
        private final GitRunner real

        RegisterReadCutOff(GitRunner real) {
            this.real = real
        }

        @Override
        GitCommandResult run(Path cwd, String... args) {
            args[0] == 'show-ref' && args[-1] == 'refs/gnomish-factory/PROJ-9'
                    ? GitCommandResult.of(130, '', '', Termination.INTERRUPTED)
                    : real.run(cwd, args)
        }

        @Override
        GitCommandResult run(Path cwd, GitTransfer transfer) {
            real.run(cwd, transfer)
        }

        @Override
        GitCommandResult run(Path cwd, RefTransaction transaction) {
            real.run(cwd, transaction)
        }
    }
}
