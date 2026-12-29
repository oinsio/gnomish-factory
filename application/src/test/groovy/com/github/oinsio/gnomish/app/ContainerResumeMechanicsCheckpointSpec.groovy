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
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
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
import spock.lang.Specification

/**
 * FR3, FR7 of make-checkpoint-gate-durable (design D2, D4, D6): the container medium's two
 * outcome-clearing writes behind {@link ResumeMechanics} land through the bare-object lifecycle
 * repository as exactly one call each, before anything is materialized, and touch no kept box: no
 * step removes one before a lifecycle write, and the continuation settles it after the commit
 * (FR17, design D20 of model-task-run-aggregate). The host twin is {@code
 * HostResumeMechanicsCheckpointSpec}.
 */
class ContainerResumeMechanicsCheckpointSpec extends Specification implements RunChainFakes {

    TaskLifecycleStore repository = Mock(TaskLifecycleStore)
    SandboxRunSupport support = Mock(SandboxRunSupport)

    /** The state the loaded branch records; reassigned per scenario. */
    TaskState recorded = CheckpointMechanicsFixtures.gatedAt('build')

    private ContainerResumeMechanics mechanics() {
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit),
                HostGitRounds.NONE, resumingBaseRefGit(), new ClaimEpochBook())
        def runner = new TakeContainerResumeRunner(slotWiring([timeEquipment: {
                -> VirtualTimeEquipment.create()
            }] as RunAssembly, git, Stub(Tracker)))
        // The mechanics' own bound pipeline is deliberately NOT the gated one: the approval must
        // resolve the gate against the order's pinned definition.
        new ContainerResumeMechanics(runner, pipeline())
    }

    private TakeOrder order(PipelineDefinition definition = CheckpointMechanicsFixtures.gatedPipeline()) {
        takeOrder(heldByUs(), Stub(Tracker), runOrder(definition))
    }

    private ContainerResumeBootstrap branch() {
        LoadedBranchFixtures.container(LoadedBranchFixtures.documents(new RecordedOutcome.Paused('build'), null, recorded), support)
    }

    // FR3: the gate read off the bare tip is opened by one approval write, with no environment
    //      materialized and the kept box left as it was (D20 of model-task-run-aggregate); the
    //      approved state goes back to the caller
    // Scenario: git/git-task-persistence / Decision commit precedes materialization
    def "FR3: approveCheckpoint writes the approval once and touches no kept box"() {
        when:
        def answer = mechanics().approveCheckpoint(order(), branch(), Optional.empty())
        TaskRun approved = (answer as RunChange.Applied).run()

        then: 'the gate is the loaded one: nothing is read again (the repository accessor alone writes nothing)'
        1 * support.taskRepository() >> repository

        then: 'one approval names the gate read off the tip and the pinned definition'
        1 * repository.apply('PROJ-1', new RunCommand.Approve(new Position.AwaitingApproval('build'),
                CheckpointMechanicsFixtures.gatedPipeline())) >> { String id, RunCommand command ->
                    RunRepositoryDouble.answer(gatedRun(), id, command)
                }
        0 * repository._
        0 * support._

        and: 'no kept box was settled or disposed before the write'
        0 * support.disposeExistingEnvironment()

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
        1 * support.taskRepository() >> repository
        1 * repository.apply('PROJ-1', _ as RunCommand.ReturnWithReply) >> { String id, RunCommand command ->
            RunRepositoryDouble.answer(gatedRun(), id, command)
        }
        0 * repository._
        0 * support._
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

    // FR3, NFR-R2: a refusal decided on the tip propagates unchanged
    def "FR3: a refused approval propagates to the caller"() {
        given:
        def refusal = new CheckpointApprovalRefusedException('PROJ-1', new Position.AwaitingApproval('build'),
                new Position.AtStage('test'))
        support.taskRepository() >> repository
        repository.apply(*_) >> { throw refusal }

        when:
        mechanics().approveCheckpoint(order(), branch(), Optional.empty())

        then:
        def thrown = thrown(CheckpointApprovalRefusedException)
        thrown.is(refusal)
    }

    // FR3: a tip that is not at a gate has nothing to approve — refused before the box is touched
    def "FR3: a tip that is not at a gate disposes nothing and writes nothing"() {
        given:
        recorded = StartStates.at('test')

        when:
        mechanics().approveCheckpoint(order(), branch(), Optional.empty())

        then:
        thrown(IllegalStateException)
        0 * support.disposeExistingEnvironment()
        0 * repository._
    }

    // FR7: the resumed write hands the return with no reply to the bare-object repository in one
    //      call, whose task run gives the reset state (D17 of model-task-run-aggregate), and the kept
    //      box is left for the continuation to settle after it (D20)
    // Scenario: git/git-task-persistence / Decision commit precedes materialization
    def "FR7: resumeFrom applies the return once, answers the write's answer and touches no kept box"() {
        given:
        def answer = new RunChange.Applied(new TaskRun(CheckpointMechanicsFixtures.context(),
                StartStates.at('build'), null, null, false))

        when:
        def result = mechanics().resumeFrom(order(), branch())

        then:
        1 * support.taskRepository() >> repository
        1 * repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> answer
        0 * repository._
        0 * support._
        result.is(answer)
    }

    // FR7, NFR-R2: a refused resumed write (nothing to consume) propagates unchanged
    def "FR7: a refused resumed write propagates to the caller"() {
        given:
        def refusal = new ResumedWriteRefusedException('PROJ-1')
        support.taskRepository() >> repository
        repository.apply(*_) >> { throw refusal }

        when:
        mechanics().resumeFrom(order(), branch())

        then:
        def thrown = thrown(ResumedWriteRefusedException)
        thrown.is(refusal)
    }
}
