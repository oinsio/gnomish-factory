package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR3, FR7 of make-checkpoint-gate-durable (design D2, D4, D6): the host medium's two
 * outcome-clearing writes behind {@link ResumeMechanics} — the approval of a gate and the resumed
 * write — each land through the worktree-rooted lifecycle repository as exactly one call, with the
 * gate read off the worktree's tip and the order's pinned definition; the task run decides
 * the approved state inside the write (design D17 of model-task-run-aggregate). The container twin is {@code ContainerResumeMechanicsCheckpointSpec}.
 */
class HostResumeMechanicsCheckpointSpec extends Specification implements RunChainFakes {

    static final Path WORKTREE = Path.of('/tmp/gnomish-worktrees/PROJ-1')

    TaskLifecycleStore repository = Mock(TaskLifecycleStore)
    TaskStoreGit store = Stub(TaskStoreGit)

    /** The state the loaded branch records; reassigned per scenario. */
    TaskState recorded = CheckpointMechanicsFixtures.gatedAt('build')

    def setup() {
        store.taskRepository(CLONE) >> repository
    }

    private HostResumeMechanics mechanics() {
        def git = new TaskGit(store, Stub(TaskBranchGit), Stub(TaskWorktreeGit), HostGitRounds.NONE,
                resumingBaseRefGit(), new ClaimEpochBook())
        def runner = new TakeResumeRunner(slotWiring([timeEquipment: {
                -> VirtualTimeEquipment.create()
            }] as RunAssembly, git, Stub(Tracker)))
        new HostResumeMechanics(runner, git, CLONE)
    }

    private TakeOrder order(PipelineDefinition definition = CheckpointMechanicsFixtures.gatedPipeline()) {
        takeOrder(heldByUs(), Stub(Tracker), runOrder(definition))
    }

    private ResumeBootstrap branch() {
        LoadedBranchFixtures.host(LoadedBranchFixtures.documents(new RecordedOutcome.Paused('build'), null, recorded), WORKTREE)
    }

    // FR3: the approval opens the gate the tip records. One Approve names that gate and the pinned
    //      definition, the task run decides the state past it inside the write (D17 of
    //      model-task-run-aggregate), and the continuation gets the state of the applied run
    def "FR3: approveCheckpoint writes the approval once and returns the applied run"() {
        when:
        def answer = mechanics().approveCheckpoint(order(), branch(), Optional.empty())
        TaskRun approved = (answer as RunChange.Applied).run()

        then: 'one approval names the gate read off the tip and the pinned definition'
        1 * repository.apply('PROJ-1', new RunCommand.Approve(new Position.AwaitingApproval('build'),
                CheckpointMechanicsFixtures.gatedPipeline())) >> { String id, RunCommand command ->
                    RunRepositoryDouble.answer(gatedRun(), id, command)
                }
        0 * repository._

        and: 'the continuation runs from the next stage, attempt history untouched'
        approved.state().position() == new Position.AtStage('test')
        approved.state().attempts() == recorded.attempts()
    }

    // FR10, FR11 of add-signal-transitions: the tracker's reply reaches the one approval as a decision of its human
    def "FR10: approveCheckpoint with a reply records the reply in the write that opens the gate"() {
        when:
        def answer = mechanics().approveCheckpoint(order(), branch(), Optional.of('Looks good.'))
        TaskRun approved = (answer as RunChange.Applied).run()

        then:
        1 * repository.apply('PROJ-1', _ as RunCommand.ReturnWithReply) >> { String id, RunCommand command ->
            RunRepositoryDouble.answer(gatedRun(), id, command)
        }
        0 * repository._
        approved.state().position() == new Position.AtStage('test')
        with(approved.context().decisions().last()) {
            body() == 'Looks good.'
            author() == 'tracker'
            stage() == 'build'
        }
    }

    /** The run the tip records at the gate: its park recorded, as a returned checkpoint has it. */
    private TaskRun gatedRun() {
        new TaskRun(CheckpointMechanicsFixtures.context(), recorded, new RecordedOutcome.Paused('build'), null, false)
    }

    // FR3, NFR-R2: a refusal decided on the tip propagates unchanged — the repository already
    //      reported it once (one failure, one log)
    def "FR3: a refused approval propagates to the caller"() {
        given:
        def refusal = new CheckpointApprovalRefusedException('PROJ-1', new Position.AwaitingApproval('build'),
                new Position.AtStage('test'))
        repository.apply(*_) >> { throw refusal }

        when:
        mechanics().approveCheckpoint(order(), branch(), Optional.empty())

        then:
        def thrown = thrown(CheckpointApprovalRefusedException)
        thrown.is(refusal)
    }

    // FR3: a tip that is not at a gate has nothing to approve — refused before any write
    def "FR3: a tip that is not at a gate writes nothing"() {
        given:
        recorded = StartStates.at('test')

        when:
        mechanics().approveCheckpoint(order(), branch(), Optional.empty())

        then:
        thrown(IllegalStateException)
        0 * repository._
    }

    // FR7: the resumed write hands the return with no reply to the repository in one call, whose
    //      task run gives the reset state (D17 of model-task-run-aggregate)
    def "FR7: resumeFrom applies the return once and answers the write's answer"() {
        given:
        def answer = new RunChange.Applied(new TaskRun(CheckpointMechanicsFixtures.context(),
                StartStates.at('build'), null, null, false))

        when:
        def result = mechanics().resumeFrom(order(), branch())

        then:
        1 * repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> answer
        0 * repository._
        result.is(answer)
    }

    // FR7, NFR-R2: a refused resumed write (nothing to consume) propagates unchanged
    def "FR7: a refused resumed write propagates to the caller"() {
        given:
        def refusal = new ResumedWriteRefusedException('PROJ-1')
        repository.apply(*_) >> { throw refusal }

        when:
        mechanics().resumeFrom(order(), branch())

        then:
        def thrown = thrown(ResumedWriteRefusedException)
        thrown.is(refusal)
    }
}
