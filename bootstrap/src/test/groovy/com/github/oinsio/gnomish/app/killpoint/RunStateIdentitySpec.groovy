package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.KeptBoxKill
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Identity spec of the single-owner row "`TaskRun.runState`, where a readable run stands" (D12, D19
 * of model-task-run-aggregate; {@code testing.md}, "Invariant specs across a flow"): the classifier
 * and a resume ask one run. The classifier's run is built by {@code BranchTipFactsReader} from the
 * registered commit's envelopes, and the resume's by the medium's own branch load, the state as
 * recorded and {@code ResumedBranch.run}. Component specs show each half; only the flow on a real
 * clone with a bare origin shows the two halves build the same run.
 *
 * <p>Each row lands a branch in one run state through the medium's production writers: the
 * lifecycle store's commands on both media, the host round writer in the task's worktree, and, in
 * the container, a registered state commit on the clone as a closed round leaves it. Then the
 * production classifier reads the branch, and the medium's own resume mechanics load it, as {@code
 * TakeLoadedBranchRoutes.route} does before it routes ({@link
 * com.github.oinsio.gnomish.app.KillPointTakeRoutes}).
 *
 * <p>FR15, FR16 of model-task-run-aggregate.
 */
class RunStateIdentitySpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path tempDir

    private static final Decision REPLY = new Decision('take the second option', null, null, null, DecisionScope.TASK)

    private static final EscalationReport ASKED = new EscalationReport.DecisionNeeded(UntrustedText.agent('which?'), ConsultOptions.ofGnome([
        UntrustedText.agent('a'),
        UntrustedText.agent('b')
    ]))

    // Scenario: lifecycle/task-branch-contract / The classifier and a resume read one run
    def "FR15: on #medium a branch #history is #state to the classifier and to the run a resume loads"() {
        given: 'a claimed task on a real clone with a bare origin, landed in one run state by production writers'
        def root = Files.createDirectories(tempDir.resolve("${medium}-${expected.label()}-${history.hashCode()}"))
        def world = medium == 'host' ? takeHostWorld(root, ParkPipelines.pausing()) : takeContainerWorld(root, ParkPipelines.pausing())
        land.call(world, medium)

        when: 'the classifier reads the branch, and then a resume loads it'
        def shape = TaskGitFixture.realClaimless().branches().classifyShape(world.repoDir, world.taskId)
        def loaded = world.routes.load.call(world.takeOrder())

        then: 'the classifier reports the state of the run the resume loaded'
        shape == new BranchShape.Run(loaded.runState())

        and: 'that state is the one the row landed, so the identity is not a shared mistake'
        loaded.runState() == expected

        where:
        [medium, row] << [['host', 'container'], rows()].combinations()
        history = row[0] as String
        expected = row[1] as RunState
        land = row[2] as Closure
        state = expected.label()
    }

    def "FR15: the rows of the identity feature land every run state the sealed set declares"() {
        expect: 'a run state added later fails here until a row lands it'
        rows().collect {
            (it[1] as RunState).label()
        } as Set == RunState.permittedSubclasses*.simpleName as Set
    }

    /** {@code [history, expected state, (TakeKillPointWorld, medium) -> void]}, one per way a run stands. */
    private static List<List> rows() {
        [
            [
                'just started',
                new RunState.Created(),
                { TakeKillPointWorld w, String m -> }
            ],
            [
                'with a round recorded',
                new RunState.InProgress(),
                { TakeKillPointWorld w, String m ->
                    round(w, m, RoundStates.recorded(w.taskId, 'build', 0))
                }
            ],
            [
                'a reply opened',
                new RunState.Answered(),
                { TakeKillPointWorld w, String m ->
                    end(w, new RecordedOutcome.Escalated(ASKED))
                    w.store.confirmTerminalWrite(w.taskId)
                    w.store.apply(w.taskId, Replies.returned(REPLY, RuleFreeLaw.DEFINITION))
                }
            ],
            [
                'at a gate with its park missing',
                new RunState.AwaitingApproval(),
                { TakeKillPointWorld w, String m ->
                    round(w, m, GateKillPoints.gated())
                }
            ],
            [
                'at a gate with its park recorded',
                new RunState.AwaitingApproval(),
                { TakeKillPointWorld w, String m ->
                    round(w, m, GateKillPoints.gated())
                    end(w, new RecordedOutcome.Paused(GateKillPoints.GATE))
                }
            ],
            [
                // The approval keeps the closed visit's round in the list (D19): a recorded round,
                // and no round of the current visit, still reads InProgress.
                'approved at a gate',
                new RunState.InProgress(),
                { TakeKillPointWorld w, String m ->
                    round(w, m, GateKillPoints.gated())
                    end(w, new RecordedOutcome.Paused(GateKillPoints.GATE))
                    w.store.confirmTerminalWrite(w.taskId)
                    w.store.apply(w.taskId, new RunCommand.Approve(new Position.AwaitingApproval(GateKillPoints.GATE), w.definition))
                }
            ],
            [
                'escalated',
                new RunState.Parked(),
                { TakeKillPointWorld w, String m ->
                    end(w, new RecordedOutcome.Escalated(ASKED))
                }
            ],
            [
                'aborted',
                new RunState.Aborted(),
                { TakeKillPointWorld w, String m ->
                    end(w, new RecordedOutcome.Aborted("${w.taskId}/build/0", UntrustedText.subprocess('disk full')))
                }
            ],
            [
                'completed and not cleaned up',
                new RunState.CompletedUncleaned(),
                { TakeKillPointWorld w, String m ->
                    end(w, new RecordedOutcome.Completed())
                }
            ],
        ]
    }

    /** The run's End, as the terminal boundary applies it, with the tracker write still owed. */
    private static void end(TakeKillPointWorld world, RecordedOutcome outcome) {
        world.store.apply(world.taskId, new RunCommand.End(outcome, TrackerWrite.OWED))
    }

    /** A recorded round: the host's round writer, or the container's registered state commit on the clone. */
    private static void round(TakeKillPointWorld world, String medium, TaskState state) {
        if (medium == 'host') {
            world.roundCommit(state)
        } else {
            KeptBoxKill.commitRound(world.repoDir, world.taskId, state)
        }
    }
}
