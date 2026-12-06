package com.github.oinsio.gnomish.app.killpoint

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.DenialCursorSource
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.app.OperatorPushFixture
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.TakeQuarantinePark
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR18, FR23 of harden-verification-integrity (design D26, D28 rule 4): a boundary violation raised
 * outside a round — by the first closing commit of a container resume, the salvage of the box a kill
 * left — parks the task for a human on that first refusal, through the claimed run's quarantine arm,
 * with no abort counted and neither ref of the pair moved, at origin or in the clone. A crash arm
 * there would return the task to the pool to meet the same refusal on every pickup.
 *
 * <p>On a real bare origin and the production claimed run ({@code TakeClaimAndWork}) of a second
 * instance over the daemon-free container medium: the round the first instance had open was killed,
 * leaving its box kept, and the second instance takes the task over.
 */
class ResumeBoundaryViolationSpec extends Specification implements TakeKillPointWorlds, OperatorPushFixture {

    private static final String BRANCH = 'gnomish/PROJ-1'
    private static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    private ScriptedSandboxDocker docker = new ScriptedSandboxDocker()
    private TakeKillPointWorld world

    /** A task whose first round a kill left open: its pair at origin, the box it ran in kept. */
    def setup() {
        world = takeContainerWorld(tempDir, ParkPipelines.escalating(), DenialCursorSource.NONE, docker)
        gitOutput(world.repoDir, 'push', '-q', 'origin', "refs/heads/${BRANCH}:refs/heads/${BRANCH}",
                "${REGISTER}:${REGISTER}")
        def key = 'PROJ-1'
        docker.objects.plant(key, "gnomish-box-${key}-old1", "gnomish-guard-${key}-old1", "gnomish-vol-${key}-old1",
                "gnomish-net-${key}-old1")
    }

    private Path origin() {
        world.repoDir.resolveSibling('origin.git')
    }

    /** The pair at origin and in the clone. */
    private Map<String, String> pair() {
        [originTip: gitOutput(origin(), 'rev-parse', BRANCH), originRegister: gitOutput(origin(), 'rev-parse', REGISTER),
            tip: gitOutput(world.repoDir, 'rev-parse', BRANCH), register: gitOutput(world.repoDir, 'rev-parse', REGISTER)]
    }

    /** The second instance's whole claimed run after the dead instance's claim is reaped. */
    private TakeResult takeOver() {
        world.reap()
        world.secondRoutes.claimed.call(world.claimAsSecondInstance())
    }

    /** The one park of the takeover: INFRA, quoting the violation, the abort accounting untouched. */
    private void assertParkedOnce(TakeResult result, List<String> quoted) {
        assert result instanceof TakeResult.AwaitingHuman
        assert (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA
        def parks = world.trackerHarness.threadAsStrings(world.ref).findAll {
            it.startsWith('PARK:')
        }
        assert parks.size() == 1
        assert quoted.every { parks[0].contains(it) }
        assert world.tracker.fetchTask(world.ref).state() instanceof TrackerTaskState.AwaitingHuman
        assert world.tracker.fetchTask(world.ref).abortFacts() == AbortFacts.none()
        assert world.subjects().every { !it.startsWith('gnomish: salvage') }
    }

    // Scenario: git/git-task-persistence / A foreign commit at origin is refused by the resume's first closing commit
    def "FR23: a merge commit origin holds above an open round's register parks the takeover once, moving nothing"() {
        given: 'a merge commit pushed onto the task branch at origin, above the register'
        def registered = gitOutput(world.repoDir, 'rev-parse', REGISTER)
        def merge = mergedByReviewer(tempDir, origin(), BRANCH, currentBranch(world.repoDir))
        def logs = LogCaptureSupport.attach(TakeQuarantinePark, Level.ERROR)

        when: 'another instance takes the task over in container mode'
        def result = takeOver()
        logs.detach()

        then: 'the salvage lands nothing: the clone took origin\'s line and the register stayed'
        pair() == [originTip: merge, originRegister: registered, tip: merge, register: registered]

        and: 'the violation names the commit, says the range was not admitted, and parks the task once'
        assertParkedOnce(result, [
            merge,
            'not admitted by this clone'
        ])
        logs.list*.formattedMessage.every {
            it.startsWith(OperatorEvent.TASK_QUARANTINED.head())
        }
        logs.list.size() == 1
    }

    // FR23 of harden-verification-integrity (design D28 rule 4): the salvage's other refusal, the
    //     kept box's own content changing a factory-owned path, is as deterministic — the next
    //     pickup harvests the same box — and parks the same way.
    def "FR23: a kept box whose content changes a factory-owned path parks the takeover once, moving nothing"() {
        given: 'the box the kill left holds a commit that rewrites the task record'
        def before = pair()
        def edited = boxCommitOnRegister('.gnomish-task/state.json')
        docker.harvestedHead = { String branch -> edited }

        when:
        def result = takeOver()

        then: 'nothing of the box is admitted, neither ref moves'
        pair() == before

        and: 'the violation names the commit and the path, and parks the task once'
        assertParkedOnce(result, [
            'was modified by the gnome',
            edited + ' .gnomish-task/state.json'
        ])
    }

    /** A commit on the registered commit that changes {@code path}, made as a box would, on no ref. */
    private String boxCommitOnRegister(String path) {
        def git = new GitProcessRunner()
        Path work = tempDir.resolve('box-work')
        assert git.run(world.repoDir, 'worktree', 'add', '--detach', work.toString(), REGISTER).exitCode() == 0
        Files.createDirectories(work.resolve(path).parent)
        Files.writeString(work.resolve(path), '{"edited":true}')
        assert git.run(work, 'add', '-A').exitCode() == 0
        assert git.run(work, '-c', 'user.email=g@b.c', '-c', 'user.name=g', 'commit', '-q', '-m', 'gnome edits the record')
        .exitCode() == 0
        def top = gitOutput(work, 'rev-parse', 'HEAD')
        assert git.run(world.repoDir, 'worktree', 'remove', '--force', work.toString()).exitCode() == 0
        top
    }
}
