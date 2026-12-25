package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR11 of add-git-workflow ("the adapter also notices gnome commits mid-round (tip moved) and
 * pushes best-effort") and the "Gnome commit triggers a push" scenario of the
 * git-task-persistence delta spec: {@link MidRoundPushListener} is the agent-cli live loop's
 * seam for this — an {@link com.github.oinsio.gnomish.app.port.agent.AgentProgressListener} that
 * notices {@code HEAD} moving between two delivered progress events and delegates to {@link
 * BestEffortPush} using the exact same round-boundary preconditions as the post-round push
 * (task 3.8), never reimplementing them.
 */
class MidRoundPushListenerSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path repo
    Path bareRepo

    def toolEvent = new AgentProgressEvent.ToolStarted(UntrustedText.agent('Bash'))

    def suppressor = new RepeatSuppressor(new VirtualClock(Instant.EPOCH), Duration.ofMinutes(5))

    def setup() {
        repo = initTaskWorkingRepo(tempDir)
        // A round opens on a registered closing commit, and every push carries the register with
        //     the branch (design D25 of harden-verification-integrity).
        registerTip(repo, 'PROJ-1')

        bareRepo = initBareRepo(tempDir, 'origin.git')
        addRemote(repo, 'origin', bareRepo.toString())
    }

    /** One gnome commit landing in the worktree mid-round, through the shared fixture's step. */
    private void gnomeCommit(String fileName = 'gnome.txt', String content = 'gnome work') {
        commit(repo, fileName, content)
    }

    /** One round's listener over the task worktree, its baseline the tip the round opened on. */
    private MidRoundPushListener newListener(RepeatSuppressor streakSuppressor = suppressor) {
        new MidRoundPushListener(runner, repo, 'implement', 0, RoundToken.of(currentHead(repo)),
                new MidRoundPollContext('PROJ-1', 'gnomish/PROJ-1', streakSuppressor))
    }

    /** The commit the pushed branch points at on the bare remote. */
    private String remoteTip() {
        runner.run(bareRepo, 'rev-parse', 'gnomish/PROJ-1').stdout().forParsing().trim()
    }

    /** True while nothing has been pushed — the remote has no task branch at all. */
    private boolean remoteBranchAbsent() {
        runner.run(bareRepo, 'rev-parse', 'gnomish/PROJ-1').exitCode() != 0
    }

    def "FR11: no push when HEAD has not moved since construction"() {
        given:
        def listener = newListener()

        when:
        listener.onProgress(toolEvent)

        then:
        remoteBranchAbsent()
    }

    // Scenario: git/git-task-persistence / Gnome commit triggers a push
    def "FR11: a gnome commit mid-round triggers a best-effort push on the next event"() {
        given:
        def listener = newListener()
        gnomeCommit()

        when:
        listener.onProgress(toolEvent)

        then:
        remoteTip() == currentHead(repo)
    }

    def "FR11: a second event with an unchanged tip does not push again"() {
        given:
        def listener = newListener()
        def baselineHead = currentHead(repo)
        gnomeCommit()
        listener.onProgress(toolEvent)

        when: 'the remote branch is rewound out of band, so a repeated push would be observable'
        runner.run(bareRepo, 'update-ref', 'refs/heads/gnomish/PROJ-1', baselineHead)
        runner.run(repo, 'checkout', '-q', '-b', 'scratch')
        runner.run(repo, 'checkout', '-q', 'gnomish/PROJ-1')
        listener.onProgress(toolEvent)

        then: 'no additional push attempt happened - the remote tip is still the rewound one'
        remoteTip() == baselineHead
    }

    // Scenario: git/git-task-persistence / A host mid-round push checks the branch first
    def "NFR-S1: push is skipped when HEAD moved but is off the expected branch"() {
        given:
        def listener = newListener()
        runner.run(repo, 'checkout', '-q', '-b', 'not-the-task-branch')
        gnomeCommit()

        when:
        listener.onProgress(toolEvent)

        then:
        noExceptionThrown()
        remoteBranchAbsent()
    }

    // Scenario: git/git-task-persistence / A host mid-round push checks the branch first
    def "NFR-S1: push is skipped when the observed baseline is no longer an ancestor of HEAD"() {
        given: 'an orphan commit replaces branch history after construction, stranding the baseline tip'
        def listener = newListener()
        runner.run(repo, 'checkout', '-q', '--orphan', 'rewritten-history')
        gnomeCommit('rewritten.txt', 'rewritten history')
        runner.run(repo, 'branch', '-f', 'gnomish/PROJ-1', 'rewritten-history')
        runner.run(repo, 'checkout', '-q', 'gnomish/PROJ-1')

        when:
        listener.onProgress(toolEvent)

        then:
        noExceptionThrown()
        remoteBranchAbsent()
    }

    def "FR11: no remote configured means onProgress never throws even after a tip movement"() {
        given:
        FixtureGitConfig.removeRemote(repo, 'origin')
        def listener = newListener()
        gnomeCommit()

        when:
        listener.onProgress(toolEvent)

        then:
        noExceptionThrown()
    }

    // FR21 of define-executor-contract: the baseline is the round's token, so construction reads nothing
    def "FR21: the baseline is the tip the round opened on, read by no git call of the listener's own"() {
        given: 'a recording git, and a token the worktree HEAD no longer equals'
        Path invocationLog = tempDir.resolve('listener-git.log')
        def recording = new GitProcessRunner(recordingGit(invocationLog).toString())
        def openedOn = currentHead(repo)
        gnomeCommit()

        when: 'the listener is built over the opened tip, then one event observes the moved HEAD'
        def listener = new MidRoundPushListener(recording, repo, 'implement', 0, RoundToken.of(openedOn),
                new MidRoundPollContext('PROJ-1', 'gnomish/PROJ-1', suppressor))
        int afterConstruction = recordedSubcommands(invocationLog).size()
        listener.onProgress(toolEvent)

        then: 'construction ran no git, and the movement away from the opened tip was pushed'
        afterConstruction == 0
        remoteTip() == currentHead(repo)
    }

    // Scenario: git/git-task-persistence / A failed poll observation is not a change
    def "FR13: an unresolvable HEAD mid-round skips the observation instead of throwing"() {
        given:
        def listener = newListener()

        when: 'HEAD stops resolving between two progress events'
        runner.run(repo, 'checkout', '-q', '--orphan', 'unborn')
        listener.onProgress(toolEvent)

        then: 'the listener contract holds and nothing was pushed on the strength of a blank read'
        noExceptionThrown()
        remoteBranchAbsent()
    }

    def "FR4: a tip resolution that works again closes the streak with one INFO"() {
        given:
        def listener = newListener()
        def logs = LogCaptureSupport.attach(MidRoundPushListener, Level.INFO)

        when: 'HEAD stops resolving, then resolves again on a later event'
        runner.run(repo, 'checkout', '-q', '--orphan', 'unborn')
        listener.onProgress(toolEvent)
        runner.run(repo, 'checkout', '-q', '-f', 'gnomish/PROJ-1')
        listener.onProgress(toolEvent)

        then: 'the last word on the subject is the recovery, not the failure'
        def recovery = logs.list.find { it.level == Level.INFO }
        recovery != null
        recovery.formattedMessage.contains('mid-round tip resolution recovered')
        recovery.formattedMessage.contains('taskId=PROJ-1')

        cleanup:
        logs.detach()
    }

    def "FR4, FR13: a failing tip resolution is one WARN, then counted rather than repeated"() {
        given:
        def listener = newListener()
        def logs = LogCaptureSupport.attach(MidRoundPushListener, Level.DEBUG)

        when: 'HEAD stays unresolvable across a burst of progress events'
        runner.run(repo, 'checkout', '-q', '--orphan', 'unborn')
        5.times { listener.onProgress(toolEvent) }

        then: 'the first occurrence warns and the rest are DEBUG repeats'
        logs.list.findAll { it.level == Level.WARN }.size() == 1
        logs.list.findAll { it.level == Level.DEBUG }.size() == 4

        and: 'the WARN names the task, the branch and git\'s own evidence'
        def warning = logs.list.find { it.level == Level.WARN }.formattedMessage
        warning.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
        warning.contains('taskId=PROJ-1')
        warning.contains('branch=gnomish/PROJ-1')
        warning.contains('no commit is checked out')

        cleanup:
        logs.detach()
    }

    // FR15 of harden-logging-observability: the host twin's roll-up edge, the one the audit found
    // dark. A streak that outlives the quiet period must reach the console again with its count —
    // otherwise a tip that has been unresolvable for the whole round says so exactly once and then
    // goes quiet, which reads like a recovery.
    def "FR15: a tip resolution still failing past the roll-up interval is announced again, with its count"() {
        given: 'a suppressor on movable time, so the quiet period can elapse without waiting'
        def suppressorClock = new VirtualClock(Instant.EPOCH)
        def rollingSuppressor = new RepeatSuppressor(suppressorClock, Duration.ofMinutes(5))
        def listener = newListener(rollingSuppressor)
        def logs = LogCaptureSupport.attach(MidRoundPushListener, Level.DEBUG)

        when: 'HEAD stays unresolvable across a burst, then one more event past the quiet period'
        runner.run(repo, 'checkout', '-q', '--orphan', 'unborn')
        3.times { listener.onProgress(toolEvent) }
        suppressorClock.advance(Duration.ofMinutes(6))
        listener.onProgress(toolEvent)

        then:
        def rollUps = logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED_ROLLUP.head())
        }
        rollUps.size() == 1
        rollUps[0].level == Level.WARN
        rollUps[0].formattedMessage.contains('4x')
        rollUps[0].formattedMessage.contains('taskId=PROJ-1')

        cleanup:
        logs.detach()
    }
}
