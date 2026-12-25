package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.HostVerificationKill.*
import static com.github.oinsio.gnomish.app.killpoint.PendingVerificationKill.*

import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * FR8, G5 and design D9, D19 of harden-verification-integrity (task 4.2a): the kill windows of the
 * state commit's row of D9 — "checks run → state commit built in the factory clone, landed with its
 * register in one ref transaction" — on the container medium without a daemon ({@link
 * ContainerPendingKill}), with a {@code program} verdict check whose requests each run in a box of
 * their own at the attempt commit ({@link ContainerProgramChecks}). Before the transaction the
 * frozen shape is "round not closed" — the state commit's objects may exist, no ref names them — and
 * the pickup re-verifies the attempt commit with no agent and no round box; after it, the round is
 * closed on the branch and the pickup verifies nothing. Each row ends with a no-op second pass. The
 * disposal step of the row is task 4.3's ({@code BoxLifecycleKillPointSpec}).
 */
class ContainerStateCommitKillPointSpec extends ContainerPendingPollSpecBase {

    ContainerProgramChecks programs

    TakeKillPointWorld programWorld() {
        programs = new ContainerProgramChecks(Files.createDirectories(tempDir.resolve('program')))
        def world = world(programs.law())
        kill.programs = programs
        world
    }

    @Override
    Map footprint(TakeKillPointWorld world) {
        super.footprint(world) + [requests: programs.requests().size(), roundBoxes: kill.roundBoxes]
    }

    /** The objects of a state commit on {@code snapshot}, written to {@code repo} with no ref moved. */
    private static String unreferencedStateCommit(Path repo, String snapshot) {
        def git = new GitProcessRunner()
        def tree = git.run(repo, 'rev-parse', snapshot + '^{tree}').stdout().forParsing().trim()
        def commit = git.run(repo, 'commit-tree', tree, '-p', snapshot, '-m', 'gnomish: round build#0')
        assert commit.exitCode() == 0
        commit.stdout().forParsing().trim()
    }

    // Scenario: sandbox/execution-environment / An interrupted verification creates no round box
    def "killed before the state commit's ref transaction: the pickup re-verifies in a verification box, creates no round box, and lands the record in the clone"() {
        given: 'the round snapshotted, its check never answered, the state commit\'s objects written and no ref moved'
        def world = programWorld()
        def cell = kill.killAfterSnapshot('build', 0)
        def snapshot = commitOf(world.repoDir, registerRef(TASK))
        def orphan = unreferencedStateCommit(world.repoDir, snapshot)
        programs.script(['verdict'])

        when:
        kill.pickUp()

        then: 'no agent, no round box: the check ran in a box of its own at the attempt commit'
        kill.agentRounds == 0
        kill.roundBoxes == 0
        programs.requests()*.get(2) == [cell.closed().attemptCommit()]
        programs.released == 1

        and: 'the round\'s record is the commit the pickup built on the snapshot, landed with its register'
        def close = closeAbove(world.repoDir, TASK, snapshot)
        close != orphan
        commitOf(world.repoDir, registerRef(TASK)) == close
        commitOf(world.repoDir, "refs/heads/gnomish/${TASK}") == close
        closedPassing(world.repoDir, close)

        and:
        secondPassIsNoOp(world)
    }

    def "killed after the state commit's ref transaction: the pickup verifies nothing, runs no agent and writes no round"() {
        given: 'the dying instance built the state commit in the clone and landed it with its register, then died'
        def world = programWorld()
        def cell = kill.killAfterSnapshot('build', 0)
        def snapshot = commitOf(world.repoDir, registerRef(TASK))
        def record = AttemptRecords.identified(TASK, 'build', cell.opened(), 0, AttemptRecord.Result.PASSED,
                Instant.parse('2026-11-30T09:00:00Z'), [], ExecutorUsage.none(), [], Stop.none())
        def pipeline = PassPipelines.auto('build')
        kill.close(cell, at(world.repoDir, snapshot)
                .recordPassAndAdvance(record, pipeline.findStage('build'), pipeline, ExecutorVersions.none()), 0, 'build')
        def close = commitOf(world.repoDir, registerRef(TASK))
        assert closeAbove(world.repoDir, TASK, snapshot) == close

        when:
        kill.pickUp()

        then:
        programs.requests().isEmpty()
        kill.agentRounds == 0
        kill.roundBoxes == 0
        subjectsAbove(world.repoDir, TASK, close).every {
            !it.startsWith('gnomish: pending') && !it.startsWith('gnomish: round')
        }
        closedPassing(world.repoDir, close)

        and:
        secondPassIsNoOp(world)
    }
}
