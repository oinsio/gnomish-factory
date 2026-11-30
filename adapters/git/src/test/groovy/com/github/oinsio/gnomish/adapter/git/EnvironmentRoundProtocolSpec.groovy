package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.sandbox.DenialCursor
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.Optional
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR21, FR22, FR23 of add-sandbox-core (design D15, D16, D17); FR8 of
 * harden-verification-integrity (design D19): the snapshot-first sandboxed round
 * protocol on local repositories — the snapshot harvested from the box, then the
 * state commit built from objects in the factory clone, which nothing done in the
 * box after the snapshot reaches; the second-parent rule of a harvested pending
 * commit; the decision-file carve-out with stale-name exclusion; and the
 * snapshot-without-state resume classification that re-verifies without burning
 * an attempt.
 */
class EnvironmentRoundProtocolSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    static final String TASK = 'PROT-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    LocalBoxEnvironment box
    CurrentRound rounds = new CurrentRound()
    EnvironmentRoundSnapshot snapshotStep
    EnvironmentAttemptPersistence persistence
    /** The tip the setup's round opened on — the token every snapshot subject below names. */
    String openTip

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        new File(cloneDir.toFile(), 'seed.txt').text = 'seed'
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        // The branch starts at a registered closing commit, as STARTED leaves it (design D13).
        gitOutput(cloneDir, 'update-ref', 'refs/gnomish-factory/' + BRANCH.substring('gnomish/'.length()), 'refs/heads/' + BRANCH)
        openTip = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
        box = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        def gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('tmp')))
        snapshotStep = new EnvironmentRoundSnapshot(box, runner, cloneDir, OpenedRound.reopen(rounds, cloneDir, BRANCH))
        persistence = new EnvironmentAttemptPersistence({
            -> Optional.of(box)
        }, runner, cloneDir, gitObjects, rounds, ClaimEpochSource.NONE, new VirtualClock())
    }

    private void gnomeWork(String file = 'work.txt', String content = 'gnome work') {
        new File(box.workingCopy.toFile(), file).text = content
    }

    private void gnomeCommit(String message) {
        runner.run(box.workingCopy, 'add', '-A')
        runner.run(box.workingCopy, 'commit', '-m', message)
    }

    private static TaskState sampleState() {
        TaskState.atStageStart('implement')
    }

    private static ToolTrace sampleTrace(int round) {
        new ToolTrace(new AttemptKey(TASK, 'implement', round), [
            new ToolCall(0, 'bash', Instant.parse('2026-08-08T09:00:00Z'), Duration.ofMillis(100))
        ])
    }

    private String factoryTip() {
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
    }

    // Scenario: git/git-task-persistence / Sandboxed round closes as snapshot plus state
    def "FR21: a sandboxed round closes as a snapshot commit plus a state commit on the factory branch"() {
        given:
        gnomeWork()

        when: 'the executor tail snapshots and the engine persists after verification'
        def attempt = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then: 'the branch gained snapshot then state, state commit parented on the snapshot'
        def tip = factoryTip()
        gitOutput(cloneDir, 'log', '-1', '--format=%s', tip) == 'gnomish: round implement#1'
        gitOutput(cloneDir, 'rev-parse', tip + '^') == attempt
        gitOutput(cloneDir, 'log', '-1', '--format=%s', attempt) == 'gnomish: snapshot implement#1 ' + openTip

        and: 'the attempt commit carries the gnome work, readable as bare objects'
        gitOutput(cloneDir, 'show', attempt + ':work.txt') == 'gnome work'

        and: 'state.json and the trace live in the state commit only'
        gitOutput(cloneDir, 'show', tip + ':.gnomish-task/state.json').contains('implement')
        gitOutput(cloneDir, 'show', tip + ':.gnomish-task/attempts/implement/1/trace.jsonl').contains('bash')
        runner.run(cloneDir, 'rev-parse', attempt + ':.gnomish-task/state.json').exitCode() != 0
    }

    // FR5 of fix-denial-report-attachment: the position delimiting this round's denials is
    //     committed with the round itself, so a resuming instance continues the delta from it
    //     instead of replaying the guard container's whole surviving log onto its first round
    // Scenario: git/git-task-persistence / The cursor is committed with the attempt it delimits
    def "FR5: the state commit carries the environment's denial cursor"() {
        given: 'a box whose denial source is at a known position'
        box.denialCursor = new DenialCursor('sha256:guard-container', '2026-08-19T10:00:00.000000001Z')

        when:
        snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then: 'state.json records both the position and the source it belongs to'
        def committed = StateJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(cloneDir, 'show', factoryTip() + ':.gnomish-task/state.json')))
        committed.egressCursor().source() == 'sha256:guard-container'
        committed.egressCursor().position() == '2026-08-19T10:00:00.000000001Z'
    }

    // Scenario: git/git-task-persistence / A writer with no denial source records no cursor
    def "FR5: a round whose environment has no denial source records no cursor"() {
        when:
        snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then:
        StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', factoryTip() + ':.gnomish-task/state.json')))
                .egressCursor() == null
    }

    def "FR21: a round that changed nothing still closes with a distinct attempt commit"() {
        given: 'the round baseline, and a gnome that wrote nothing at all'
        def baseline = factoryTip()

        when:
        def attempt = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)

        then: 'the empty round still advanced the branch by one commit of its own'
        attempt == factoryTip()
        attempt != baseline
        gitOutput(cloneDir, 'rev-parse', attempt + '^') == baseline
        gitOutput(cloneDir, 'log', '-1', '--format=%s', attempt) == 'gnomish: snapshot implement#1 ' + openTip
    }

    // Scenario: git/git-task-persistence / Fine-grained gnome history is preserved
    def "FR21: the gnome's own commits are preserved under the snapshot"() {
        given:
        gnomeWork('a.txt', 'one')
        gnomeCommit('gnome step 1')
        gnomeWork('b.txt', 'two')

        when:
        def attempt = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)

        then: 'the snapshot builds on the gnome commit and both reach the factory clone'
        gitOutput(cloneDir, 'log', '--format=%s', attempt).readLines().take(2) == [
            'gnomish: snapshot implement#1 ' + openTip,
            'gnome step 1',
        ]
    }

    // FR8 of harden-verification-integrity (design D19): nothing of the box after its snapshot was
    //     harvested reaches the branch — a daemon's commit, a path it staged, a rewritten history.
    def "FR8: what a process left in the box does after the snapshot never reaches the state commit — #shape"() {
        given:
        gnomeWork()
        def snapshot = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        act.call(this)

        when:
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then: 'the state commit sits on the snapshot, its tree the snapshot\'s with the two blobs replaced'
        def tip = factoryTip()
        gitOutput(cloneDir, 'rev-parse', tip + '^') == snapshot
        gitOutput(cloneDir, 'diff-tree', '-r', '--name-only', '--no-commit-id', snapshot, tip).readLines() as Set ==
                [
                    '.gnomish-task/state.json',
                    '.gnomish-task/attempts/implement/1/trace.jsonl'
                ] as Set
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/' + TASK) == tip

        where:
        shape | act
        'a commit on the box branch' | { s ->
            s.gnomeWork('daemon.txt', 'sneaky'); s.gnomeCommit('daemon commit')
        }
        'a staged state-directory path' | { s ->
            Files.createDirectories(s.box.workingCopy.resolve('.gnomish-task'))
            Files.writeString(s.box.workingCopy.resolve('.gnomish-task/task.json'), '{"forged":true}')
            s.runner.run(s.box.workingCopy, 'add', '.gnomish-task/task.json')
        }
        'a rewritten history' | { s ->
            s.runner.run(s.box.workingCopy, 'commit', '--amend', '-m', 'rewritten snapshot')
        }
    }

    // FR22: the second-parent rule of the one harvested factory commit left, a round's own pending commit
    def "FR22: a harvested pending commit with a second parent is refused even when its first parent is registered"() {
        given: 'a commit shaped as an in-box MERGE_HEAD would shape it: registered first, smuggled history second'
        gnomeWork()
        def snapshot = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        def tree = gitOutput(cloneDir, 'rev-parse', snapshot + '^{tree}')
        def smuggled = gitOutput(cloneDir, '-c', 'user.email=d@e.f', '-c', 'user.name=d',
                'commit-tree', tree, '-m', 'smuggled history')
        def merge = gitOutput(cloneDir, '-c', 'user.email=d@e.f', '-c', 'user.name=d',
                'commit-tree', tree, '-p', snapshot, '-p', smuggled, '-m', 'gnomish: pending implement#1 x')
        def gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('tmpMerge')))

        when: 'the harvest boundary judges that tip'
        new HarvestedStateCommitCheck(gitObjects).verifyPending(TASK, merge, snapshot, new byte[0])

        then: 'a matching first parent is not enough — the second parent aborts the round'
        def ex = thrown(RoundBoundaryViolationException)
        ex.message.contains('has a second parent')
    }

    // Scenario: git/git-task-persistence / Decision file keeps the one-writer rule
    // Scenario: git/git-task-persistence / Decision request is the one permitted state-directory write
    def "FR23: the current round's decision file is the one permitted state-directory write"() {
        given: 'the gnome leaves a decision request for exactly this stage, attempt and round token'
        gnomeWork()
        def token = factoryTip()
        def decisions = new File(box.workingCopy.toFile(), '.gnomish-task/decisions')
        decisions.mkdirs()
        new File(decisions, "implement-a1-${token}.json").text = '{"question":"which db?"}'

        when:
        def attempt = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then: 'boundary verification passes and the decision rides the snapshot commit'
        gitOutput(cloneDir, 'show', attempt + ":.gnomish-task/decisions/implement-a1-${token}.json").contains('which db?')
    }

    // Scenario: git/git-task-persistence / A request under another round's name is a violation
    def "FR23: a stale-named decision file is still a violation"() {
        given: 'a decision file for some other attempt'
        def decisions = new File(box.workingCopy.toFile(), '.gnomish-task/decisions')
        decisions.mkdirs()
        new File(decisions, 'implement-a9.json').text = '{"question":"stale"}'
        snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)

        when:
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then:
        def ex = thrown(RoundBoundaryViolationException)
        ex.message.contains('implement-a9.json')
    }

    // Scenario: git/git-task-persistence / Decision file keeps the one-writer rule
    // Scenario: git/git-task-persistence / Decision request is the one permitted state-directory write
    // Scenario: git/git-task-persistence / No in-box check decides the boundary
    // Scenario: git/git-task-persistence / Sandboxed boundary verification runs on harvested refs
    def "FR23: any other gnome write under .gnomish-task/ aborts"() {
        given:
        def stateDir = new File(box.workingCopy.toFile(), '.gnomish-task')
        stateDir.mkdirs()
        new File(stateDir, 'state.json').text = '{"forged":true}'
        snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)

        when:
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(1).key()), sampleTrace(1))

        then: 'the factory-side judgment of the quarantined harvest refused it'
        thrown(RoundBoundaryViolationException)

        and: 'before the branch moved: the branch and the register still name the commit the round opened on'
        factoryTip() == openTip
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/' + TASK) == openTip
    }

    // Scenario: git/git-task-persistence / Interrupted verification resumes without burning an attempt
    def "FR21: a snapshot without a state commit classifies as interrupted verification, no attempt burned"() {
        given:
        gnomeWork()
        def attempt = snapshotStep.snapshot(TASK, 'implement', 2, RoundClose.VERIFIABLE)

        expect: 'resume sees the pending verification with its exact attempt commit'
        def check = new SnapshotTipCheck(runner, cloneDir)
        with(check.inspect(TASK).get()) {
            attemptCommit() == attempt
            stage() == 'implement'
            round() == 2
            answer() == new AnswerFileReading.Absent()
        }

        when: 'the state commit lands, registered by its closing push'
        persistence.persist(TASK, RoundStates.recorded(sampleTrace(2).key()), sampleTrace(2))
        registerTip(cloneDir, TASK)

        then: 'the tip is no longer an interrupted verification'
        check.inspect(TASK).isEmpty()
    }
}
