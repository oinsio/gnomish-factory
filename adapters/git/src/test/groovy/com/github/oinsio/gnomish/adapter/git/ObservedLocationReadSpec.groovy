package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR9 of fix-torn-pair-read (design D8), on real git and a bare origin: a task branch that a clone
 * holds only at origin is read at the pair its touchpoint fetch observed, whatever the clone's refs
 * name by the time of the read. The four readers of such a location are the shape, the status
 * report, the delivered record and the usage history. When origin carried no register, the clone's
 * own register stands in its place.
 *
 * <p>The other writer acts through {@link ActsAfterGitCall}, right after the locate's fetch.
 */
class ObservedLocationReadSpec extends Specification implements RegisteredRoundFixture {

    static final String BRANCH = 'gnomish/PROJ-1'
    static final String TRACKING = TaskBranchRefs.tracking('PROJ-1')
    static final String REGISTER = FactoryRegisterRefs.of('PROJ-1').name()

    /** The readers of an observed location, each over the runner it is given. */
    static final Map<String, Closure<?>> READERS = [
        shape: { GitRunner git, Path clone ->
            branchesOver(git).classifyShape(clone, TASK)
        },
        status: { GitRunner git, Path clone ->
            branchesOver(git).readState(clone, TASK)
        },
        delivered: { GitRunner git, Path clone ->
            branchesOver(git).readDelivered(clone, TASK)
        },
        usage: { GitRunner git, Path clone ->
            new UsageHistoryWalker(git, VirtualTimeGitRetries.gitInfrastructure()).walk(clone, TASK)
        },
    ]

    @TempDir
    Path tempDir

    /** The bare origin. */
    Path origin

    /** Another instance's clone, which holds nothing of the task until it fetches. */
    Path peer

    def setup() {
        setupRegisteredRound()
        recordRound(1)
        assert READERS.usage(runner, cloneDir).rows().size() == 1
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        push('HEAD:refs/heads/main')
        pushPair()
        peer = seedClone(tempDir, origin.toString(), tempDir.resolve('peer'), '--branch', 'main', '--single-branch')
    }

    // Scenario: git/git-task-persistence / A third party's fetch after the locate changes no shape
    def "FR9: a plain fetch that moves the tracking branch after the locate leaves a parked task parked"() {
        given: 'origin holds a parked pair'
        park()
        pushPair()

        and: "someone pushes a commit onto the parked branch, and a plain fetch brings it after the locate's own"
        def racing = afterTheLocate {
            plainFetchOfMoreWork()
        }

        when:
        def shape = branchesOver(racing).classifyShape(peer, TASK)

        then: 'the tracking branch did move above the register'
        racing.hasActed()
        gitOutput(peer, 'rev-parse', TRACKING) == currentHead(worktree())
        gitOutput(peer, 'rev-parse', TRACKING) != registeredId(peer, TASK)

        and:
        shape == new BranchShape.Run(new RunState.Parked())
    }

    // The observed branch stands above its parked register here, because that shape names its tip.
    // Scenario: git/git-task-persistence / The adopted head and the shape come from one observation
    def "FR9: an adoption creates the head at the tip the shape was read at"() {
        given: 'origin holds a parked pair with one commit above it'
        park()
        pushPair()
        def registered = currentHead(worktree())
        commit(worktree(), 'operator.txt', 'an edit')
        push(BRANCH)
        def observedTip = currentHead(worktree())

        and: 'a plain fetch brings one more commit after the locate'
        def racing = afterTheLocate {
            plainFetchOfMoreWork()
        }
        def pickup = branchesOver(racing)

        when: 'a pickup locates the branch once, classifies it and adopts it'
        def location = pickup.locate(peer, TASK)
        def shape = pickup.classifyShape(peer, TASK, location)
        def adopted = pickup.adopt(peer, TASK, location)

        then:
        racing.hasActed()
        gitOutput(peer, 'rev-parse', TRACKING) != observedTip

        and:
        shape == new BranchShape.ForeignRange(registered, observedTip)
        adopted == new BranchAdoption.Adopted(TASK)
        gitOutput(peer, 'rev-parse', TIP_REF) == observedTip
    }

    // The later pair is another touchpoint's, so both of the clone's refs move, the register too.
    // Scenario: git/git-task-persistence / A status read of an observed branch shows the observed pair
    // Scenario: git/git-task-persistence / A usage read of an observed branch walks from the observed register
    def "FR9: the #reader read of an observed branch is read at the observed pair, though the clone's refs moved"() {
        given: 'what the pair at origin reads as'
        def read = READERS[reader]
        def observed = read(runner, cloneDir)

        and: 'another touchpoint of the same clone lands a later pair right after the locate'
        def racing = afterTheLocate {
            recordRound(2)
            park()
            pushPair()
            assert branches.locate(peer, TASK) instanceof BranchLocation.RemoteTracking
        }

        when:
        def answer = read(racing, peer)

        then: "both of the clone's refs hold the later pair, which reads differently"
        racing.hasActed()
        registeredId(peer, TASK) == currentHead(worktree())
        gitOutput(peer, 'rev-parse', TRACKING) == currentHead(worktree())
        read(runner, peer) != observed

        and:
        answer == observed

        where:
        reader << READERS.keySet()
    }

    // Scenario: git/git-task-persistence / An origin that lost its register is read at the clone's register
    def "FR9: the #reader read uses the clone's own register when origin carried none"() {
        given: 'a clone that an earlier touchpoint gave the register, and an origin that lost its own'
        def read = READERS[reader]
        def before = read(runner, peer)
        def registered = registeredId(peer, TASK)
        push(':' + REGISTER)

        and: 'the location carries it, and it moves as soon as the locate has read it'
        assert branches.locate(peer, TASK) == new BranchLocation.RemoteTracking(
        new BranchLocation.OriginRead.Observed(currentHead(worktree()), Optional.of(registered)))
        def racing = new ActsAfterGitCall(runner, { List<String> argv ->
            argv.contains('--verify') && argv.last() == REGISTER
        }, {
            gitOutput(peer, 'update-ref', REGISTER, currentHead(peer))
        })

        expect: "the read stands on the clone's register, whether or not it moved after the locate"
        read(runner, peer) == before
        registeredId(peer, TASK) == registered
        read(racing, peer) == before
        racing.hasActed()
        registeredId(peer, TASK) != registered

        where:
        reader << READERS.keySet()
    }

    def "FR9: with no register at origin and none in the clone, an observed branch reads as one with no register"() {
        given:
        push(':' + REGISTER)
        def unregistered = new BranchShape.Unregistered(REGISTER, currentHead(worktree()))

        expect:
        READERS.shape(runner, peer) == unregistered
        READERS.status(runner, peer) == new BranchStateResult.Shaped(unregistered)
        READERS.usage(runner, peer) == new UsageHistoryResult.Unregistered()

        when:
        READERS.delivered(runner, peer)

        then: 'the failure names the observed tip'
        def missing = thrown(BranchStateFileMissingException)
        missing.message.contains('no factory register')
        missing.message.contains(currentHead(worktree()))
    }

    private static GitTaskBranches branchesOver(GitRunner git) {
        new GitTaskBranches(git, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure())
    }

    /** The runner that lets another writer act once, between the locate's fetch and the read. */
    private ActsAfterGitCall afterTheLocate(Closure<?> action) {
        new ActsAfterGitCall(runner, { List<String> argv ->
            argv.contains('fetch')
        }, action)
    }

    private void push(String refspec) {
        assert runner.run(cloneDir, 'push', 'origin', refspec).exitCode() == 0
    }

    private void pushPair() {
        assert new ClosingPush(runner).push(cloneDir, TASK).succeeded()
    }

    /** One more commit on origin's branch, fetched as an IDE fetches: the branch, never the register. */
    private void plainFetchOfMoreWork() {
        commit(worktree(), 'later.txt', 'more work')
        push(BRANCH)
        assert fetchFromOrigin(peer, "+refs/heads/${BRANCH}:${TRACKING}").exitCode() == 0
    }

    private void park() {
        store.taskRepository(registeredClone).apply(TASK, new RunCommand.End(RecordedOutcome.of(
                        new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
    }

    /** One round recorded under the task's own id, which the usage report counts. */
    private void recordRound(int round) {
        def key = new AttemptKey(TASK, 'implement', round)
        store.attemptPersistence(worktree(), TASK, HostRoundPersistence.openedAtHead(runner, worktree()))
                .persist(TASK, RoundStates.recorded(key), new ToolTrace(key, []))
    }
}
