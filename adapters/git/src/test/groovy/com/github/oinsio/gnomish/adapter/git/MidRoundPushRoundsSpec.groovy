package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.app.port.agent.TerminalClose
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, FR2, NFR-P1 of wire-host-mid-round-push (design D1): {@link MidRoundPushRounds}
 * decorates the host round source so each round's listener is a fresh {@link
 * MidRoundPushListener} built from the request's own facts, every other {@code Round} method
 * passes through untouched, and the wiring itself adds no git invocations beyond the
 * listener's documented read of {@code HEAD} per event.
 */
class MidRoundPushRoundsSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path repo
    Path bareRepo

    def toolEvent = new AgentProgressEvent.ToolStarted(UntrustedText.agent('Bash'))

    def setup() {
        repo = initTaskWorkingRepo(tempDir)
        // A round opens on a registered closing commit, and every push carries the register with
        //     the branch (design D25 of harden-verification-integrity).
        registerTip(repo, 'PROJ-1')

        bareRepo = initBareRepo(tempDir, 'origin.git')
        addRemote(repo, 'origin', bareRepo.toString())
    }

    /** A request over the spec's own working repo — the undisturbed case. */
    private StageExecutor.Request request(int attempt = 0) {
        request(repo, attempt)
    }

    /** The one request fixture: the stage is fixed, only the workspace and the round vary. */
    private static StageExecutor.Request request(Path workspace, int attempt) {
        def stage = new StageDefinition(
                'implement', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fake-main-1', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
        new StageExecutor.Request(
                new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
                stage, new DirectoryWorkspace(workspace), attempt, [], new EntryExplanation.NoReason())
    }

    /** Points the worktree's HEAD at an unborn branch, so no commit is checked out. */
    private void unbornHead() {
        runner.run(repo, 'checkout', '-q', '--orphan', 'unborn')
    }

    /** One gnome commit on the task branch, through the fixture's own write/add/commit step. */
    private void gnomeCommit() {
        commit(repo, 'gnome.txt', 'gnome work')
    }

    // FR1: the decorated round's listener notices a gnome commit between two progress events
    // and pushes the task branch best-effort — the tip lands on origin before the round closes.
    def "a commit between two progress events is pushed by the round's listener"() {
        given:
        def source = new MidRoundPushRounds(new PassThroughRounds(), runner, new VirtualClock(), new CurrentRound())
        def round = source.openRound(request())

        when:
        round.roundListener().onProgress(toolEvent)
        gnomeCommit()
        round.roundListener().onProgress(toolEvent)

        then:
        runner.run(bareRepo, 'rev-parse', 'gnomish/PROJ-1').stdout().forParsing().trim() ==
                currentHead(repo)
    }

    // FR1: one fresh listener per round (the listener's documented lifecycle): each openRound
    // builds its own baseline, so a commit landing before the next round's open is that round's
    // starting tip, not a movement to push.
    def "each round gets a fresh listener with its own baseline"() {
        given:
        def source = new MidRoundPushRounds(new PassThroughRounds(), runner, new VirtualClock(), new CurrentRound())
        source.openRound(request(0)).closeRound(TerminalClose.VERIFIABLE)
        gnomeCommit()

        when: 'a second round opens after the commit and observes an event'
        def second = source.openRound(request(1))
        second.roundListener().onProgress(toolEvent)

        then: 'the commit predates the second round\'s baseline — nothing is pushed'
        runner.run(bareRepo, 'rev-parse', 'gnomish/PROJ-1').exitCode() != 0
    }

    // FR2: every other Round method passes through to the delegate untouched.
    def "delegated methods pass through to the host round"() {
        given:
        def delegate = new PassThroughRounds()
        def source = new MidRoundPushRounds(delegate, runner, new VirtualClock(), new CurrentRound())

        when:
        def round = source.openRound(request())
        round.closeRound(TerminalClose.VERIFIABLE)
        round.discard()

        then:
        delegate.round.environment.is(round.environment())
        delegate.round.closed
        delegate.round.discarded
    }

    // FR5, NFR-R1 of add-signal-transitions (design D22); FR9 of extract-agent-round-runner: host git
    //     mode is a branch mode, so the round's answer file is the envelope's, named by the round's
    //     stage, attempt and token — never the wrapped host source's scratch path
    def "FR5: a git-mode host round names its answer file in the envelope, by its own attempt and token"() {
        given:
        def rounds = new CurrentRound()
        def source = new MidRoundPushRounds(new PassThroughRounds(), runner, new VirtualClock(), rounds)

        when:
        def round = source.openRound(request(2))

        then:
        def named = ".gnomish-task/decisions/implement-a2-${currentHead(repo)}.json".toString()
        rounds.opened().commit() == currentHead(repo)
        round.answerFilePath() == Path.of(named)
        round.answerEnvFragment() == [GNOMISH_ANSWER_FILE: named]
    }

    // NFR-P1: cost per tool event is the listener's one read of HEAD, which is two git processes
    // since FR12 of fix-torn-pair-read — the wiring adds none of its own. openRound reads the
    // baseline once; each stationary event adds exactly one read.
    def "the wiring adds no git invocations beyond the listener's per-event read of HEAD"() {
        given: 'a git wrapper that logs every invocation before delegating to the real binary'
        Path invocationLog = tempDir.resolve('git-invocations.log')
        def countingRunner = new GitProcessRunner(recordingGit(invocationLog).toString())
        def source = new MidRoundPushRounds(new PassThroughRounds(), countingRunner, new VirtualClock(), new CurrentRound())

        when: 'a round opens (baseline read) and two stationary events arrive'
        def round = source.openRound(request())
        int afterOpen = invocationCount(invocationLog)
        round.roundListener().onProgress(toolEvent)
        round.roundListener().onProgress(toolEvent)

        then:
        afterOpen == 2
        invocationCount(invocationLog) == 6
        recordedSubcommands(invocationLog) == ['symbolic-ref', 'show-ref'] * 3
    }

    /** How many git invocations the recording stand-in has logged so far. */
    private int invocationCount(Path log) {
        recordedSubcommands(log).size()
    }

    // NFR-O1 (design D4): the suppressor is shared across the decorator's rounds — a tip that
    // cannot be resolved is one fault whether it spans polls of one round or rounds of one task,
    // so the second round's failure is a suppressed repeat, not a fresh WARN edge.
    def "a tip-resolution failure spanning two rounds logs one WARN edge, not one per round"() {
        given: 'two rounds opened over the worktree one after the other, whose HEAD then stops resolving, so every poll fails'
        def source = new MidRoundPushRounds(new PassThroughRounds(), runner, new VirtualClock(), new CurrentRound())
        def first = source.openRound(request(0))
        first.closeRound(TerminalClose.VERIFIABLE)
        def second = source.openRound(request(1))
        unbornHead()
        def logs = LogCaptureSupport.attach(MidRoundPushListener, Level.DEBUG)

        when: 'each round observes one event over the broken worktree'
        first.roundListener().onProgress(toolEvent)
        second.roundListener().onProgress(toolEvent)

        then: 'one WARN edge for the whole streak; the later polls are DEBUG repeats'
        def warnings = logs.list.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
        warnings[0].formattedMessage.contains('taskId=PROJ-1')
        logs.list.findAll { it.level == Level.DEBUG }.size() >= 1

        cleanup:
        logs.detach()
    }

    // NFR-R1: the wiring preserves the listener contract — a failing push inside onProgress
    // never throws into the live loop and never changes the round's outcome; the fault is one
    // WARN and the delegated round methods keep working.
    def "a failing push inside onProgress never throws out of the round"() {
        given: 'origin points nowhere, so the triggered push fails'
        FixtureGitConfig.setRemoteUrl(repo, 'origin', tempDir.resolve('no-such-remote.git').toString())
        def delegate = new PassThroughRounds()
        def source = new MidRoundPushRounds(delegate, runner, new VirtualClock(), new CurrentRound())
        def round = source.openRound(request())
        def logs = LogCaptureSupport.attach(BestEffortPush, Level.DEBUG)

        when: 'a gnome commit moves the tip and the next event triggers the failing push'
        round.roundListener().onProgress(toolEvent)
        gnomeCommit()
        round.roundListener().onProgress(toolEvent)
        round.closeRound(TerminalClose.VERIFIABLE)

        then: 'nothing thrown, the round closed normally, and the fault is the push WARN'
        noExceptionThrown()
        delegate.round.closed
        logs.list.findAll { it.level == Level.WARN }*.formattedMessage
        .any { it.startsWith(OperatorEvent.PUSH_FAILED.head()) }

        cleanup:
        logs.detach()
    }

    // NFR-R1: a failing rev-parse skips the observation and never throws — the round closes
    // exactly as an undisturbed one does.
    def "a failing rev-parse inside onProgress never throws and leaves the round usable"() {
        given: 'a round opened over the worktree, whose HEAD then stops resolving'
        def delegate = new PassThroughRounds()
        def source = new MidRoundPushRounds(delegate, runner, new VirtualClock(), new CurrentRound())
        def logs = LogCaptureSupport.attach(MidRoundPushListener, Level.DEBUG)
        def round = source.openRound(request(0))
        unbornHead()

        when:
        round.roundListener().onProgress(toolEvent)
        round.closeRound(TerminalClose.VERIFIABLE)

        then:
        noExceptionThrown()
        delegate.round.closed
        logs.list.findAll { it.level == Level.WARN }*.formattedMessage
        .any {
            it.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head())
        }

        cleanup:
        logs.detach()
    }

    // FR21 of define-executor-contract: a git-mode host round opens on the worktree tip it starts
    // at, in the run's own cell, and the next round on the tip the first one's commit left
    def "FR21: each round opens on the worktree tip as its round token, in the cell the engine reads"() {
        given:
        def source = new MidRoundPushRounds(new PassThroughRounds(), runner, new VirtualClock(), new CurrentRound())

        when: 'a round opens, the round commits, and the next round opens'
        def firstTip = currentHead(repo)
        source.openRound(request(0)).closeRound(TerminalClose.VERIFIABLE)
        def firstToken = source.identity().takeToken()
        gnomeCommit()
        source.openRound(request(1))
        def secondToken = source.identity().takeToken()

        then: 'each token is the tip its round opened on, and the two differ'
        firstToken.get() == RoundToken.of(firstTip)
        secondToken.get() == RoundToken.of(currentHead(repo))
        firstToken != secondToken
    }

    // FR21 of define-executor-contract: no round is recorded under nothing — an unresolvable tip
    // fails the round's open before the host round is opened
    def "FR21: a worktree whose tip does not resolve fails the round's open"() {
        given:
        def delegate = new PassThroughRounds()
        def source = new MidRoundPushRounds(delegate, runner, new VirtualClock(), new CurrentRound())
        unbornHead()

        when:
        source.openRound(request(0))

        then:
        thrown(BranchTipUnavailableException)
        delegate.round == null
    }
}
