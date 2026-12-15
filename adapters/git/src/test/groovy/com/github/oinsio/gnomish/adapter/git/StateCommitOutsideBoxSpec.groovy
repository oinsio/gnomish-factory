package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ExecHandle
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8 of harden-verification-integrity (design D19): a sandboxed round's state commit is built from
 * objects in the factory clone — the round's last registered commit's tree with {@code state.json}
 * and the trace replaced, that commit its only parent, the branch and the register moved together —
 * with no write into the round box and no fetch from it; and the registered commit's document gives
 * the state commit no denial read position (FR10 of fix-egress-denial-channel): the seed's
 * {@code state.json} carries one ({@code SEED_STATE}).
 */
class StateCommitOutsideBoxSpec extends Specification implements InBoxPendingRound {

    static final String TRACE = '.gnomish-task/attempts/implement/1/trace.jsonl'
    /** The read position an earlier contract wrote into {@code state.json}: its source and position. */
    static final String OLD_SOURCE = 'sha256:guard'
    static final String OLD_POSITION = '2026-11-30T10:00:00.000000001Z'

    @TempDir
    Path tempDir

    def setup() {
        setupPendingRound()
    }

    private static ToolTrace trace(int round) {
        new ToolTrace(new AttemptKey(TASK, 'implement', round), [
            new ToolCall(0, 'bash', Instant.parse('2026-08-08T09:00:00Z'), Duration.ofMillis(100))
        ])
    }

    private EnvironmentAttemptPersistence persistenceOver(RoundBoxView view) {
        def objects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('objects-tmp')))
        new EnvironmentAttemptPersistence(view, runner, cloneDir, objects, rounds, ClaimEpochSource.NONE, new VirtualClock())
    }

    private boolean carriesReadPosition(String commit) {
        gitOutput(cloneDir, 'show', commit + ':' + STATE).contains('egressCursor')
    }

    /**
     * Rewrites the registered commit's {@code state.json} with the read position an earlier contract
     * wrote, landed with its register, so the next round sits on a tip whose document carries it.
     */
    private void plantReadPosition() {
        def mapper = TaskStateJson.mapper()
        def tree = mapper.readTree(gitOutput(cloneDir, 'show', registered() + ':' + STATE))
        tree.putObject('egressCursor').put('source', OLD_SOURCE).put('position', OLD_POSITION)
        def objects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('plant-tmp')))
        new RegisteredCommitWrite(objects, ClaimEpochSource.NONE, new VirtualClock()).land(
                TASK, 'gnomish: round implement#1', registered(),
                [
                    new TreeEdit.PutFile(STATE, mapper.writeValueAsString(tree).getBytes(StandardCharsets.UTF_8))
                ])
    }

    // Scenario: git/git-task-persistence / The round's record is built outside the box
    // Scenario: git/git-task-persistence / No written document carries a read position
    def "FR8: the state commit is the registered commit's tree with state.json and the trace replaced, and the box is not written"() {
        given: 'a round box which fails any write, exec or harvest'
        def boxHead = gitOutput(box.workingCopy, 'rev-parse', 'HEAD')
        def stopped = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('stopped'))) {
                    @Override
                    void putFile(String path, byte[] content) {
                        throw new AssertionError('putFile into the stopped box: ' + path)
                    }

                    @Override
                    Optional<byte[]> readFile(String path, long sizeCap) {
                        throw new AssertionError('read from the stopped box: ' + path)
                    }

                    @Override
                    ExecHandle exec(ExecCommand command) {
                        throw new AssertionError('exec in the stopped box: ' + command)
                    }

                    @Override
                    void harvest() {
                        throw new AssertionError('harvest from the stopped box')
                    }
                }

        when:
        persistenceOver({
            -> Optional.of(stopped as com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment)
        })
        .persist(TASK, RoundStates.recorded(trace(1).key()), trace(1))

        then: 'one commit on the registered snapshot, changing exactly the two factory paths, landed with its register'
        def stateCommit = tip()
        registered() == stateCommit
        parentsOf(stateCommit) == snapshot
        changedIn(stateCommit) as Set == [STATE, TRACE] as Set
        gitOutput(cloneDir, 'log', '-1', '--format=%s', stateCommit) == 'gnomish: round implement#1'
        gitOutput(cloneDir, 'show', stateCommit + ':' + TRACE).contains('bash')

        and: 'the registered commit carried a read position; the state carries none'
        carriesReadPosition(snapshot)
        !carriesReadPosition(stateCommit)

        and: 'the round box\'s working copy is where the snapshot left it'
        gitOutput(box.workingCopy, 'rev-parse', 'HEAD') == boxHead
    }

    // FR10 of fix-egress-denial-channel: an interrupted verification resumes with no round box
    //     (design D11 of harden-verification-integrity); its state commit takes nothing from the
    //     registered commit's document, whose read position an earlier contract wrote
    // Scenario: git/git-task-persistence / No written document carries a read position
    def "FR10: with no round box recorded the state commit carries no read position over a tip whose state.json has one"() {
        given: 'round 1 closed over the seed, its state.json given the old read position again, and round 2 snapshotted'
        persistenceOver({
            -> Optional.of(box as com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment)
        })
        .persist(TASK, RoundStates.recorded(trace(1).key()), trace(1))
        plantReadPosition()
        def next = boxOver(new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('next'))))
        new File(next.workingCopy.toFile(), 'more.txt').text = 'more work'
        def second = new EnvironmentRoundSnapshot(next, runner, cloneDir, OpenedRound.reopen(rounds, cloneDir, BRANCH))
                .snapshot(TASK, 'implement', 2, RoundClose.VERIFIABLE)

        when: 'the round is persisted by a run that recorded no round box'
        persistenceOver({
            -> Optional.empty()
        }).persist(TASK, RoundStates.recorded(trace(2).key()), trace(2))

        then:
        parentsOf(tip()) == second
        carriesReadPosition(second)
        !carriesReadPosition(tip())
    }

    // FR23 of add-sandbox-core, D19: with no harvested state commit left to disagree with the record,
    //     the persist itself refuses a round whose attempt commit is not its snapshot
    def "FR8: a round whose harvest brought back a stale snapshot is refused before anything is written"() {
        given: 'round 1 closed; round 2 snapshotted in a box whose harvest brings nothing back'
        persistenceOver({
            -> Optional.of(box as com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment)
        })
        .persist(TASK, RoundStates.recorded(trace(1).key()), trace(1))
        def closed = tip()
        def stale = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('stale'))) {
                    @Override
                    void harvest() {
                    }
                }
        boxOver(stale)
        new File(stale.workingCopy.toFile(), 'more.txt').text = 'more work'
        new EnvironmentRoundSnapshot(stale, runner, cloneDir, OpenedRound.reopen(rounds, cloneDir, BRANCH))
                .snapshot(TASK, 'implement', 2, RoundClose.VERIFIABLE)

        when:
        persistenceOver({
            -> Optional.empty()
        }).persist(TASK, RoundStates.recorded(trace(2).key()), trace(2))

        then:
        def refused = thrown(RoundBoundaryViolationException)
        refused.message.contains('is not its snapshot')
        tip() == closed
        registered() == closed
    }
}
