package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8 of fix-torn-pair-read (design D7): a host lifecycle write stands on the one reading of the pair
 * it began with. Another writer moves the pair at a chosen git call of the write, on a real
 * repository. The write must then land nothing, and it must not mix documents of two commits.
 */
class GitTaskRepositoryPairRaceSpec extends Specification
implements PairMoveFixture, RegisteredBranchFixture, BareGitRepoFixture {

    private static final String TASK = 'PROJ-1'
    private static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')

    private static final Closure<Boolean> PAIR_READ = PairReading.of(TASK)
    private static final Closure<Boolean> TASK_JSON_READ = { List<String> argv ->
        argv.first() == 'show' && argv.last().endsWith(':.gnomish-task/task.json')
    }
    private static final Closure<Boolean> WORKTREE_MADE = { List<String> argv ->
        argv.take(2) == ['worktree', 'add']
    }

    private static final Closure APPLY = { GitTaskRepository r ->
        r.apply(TASK, new RunCommand.Approve(GATE, definition()))
    }
    private static final Closure PARK = { GitTaskRepository r ->
        r.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'),
        FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))), TrackerWrite.NONE))
    }
    private static final Closure CONFIRM = { GitTaskRepository r ->
        r.confirmTerminalWrite(TASK)
    }

    @TempDir
    Path tempDir

    Path clone
    RegisteredClone registered

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        new File(clone.toFile(), 'a.txt').text = 'first'
        commitAll(clone)
        registered = RegisteredCloneFixture.registered(tempDir.resolve('home'), clone)
        def state = StartStates.at('implement')
        def gated = new TaskState(GATE, state.visit(), 0, [], state.totals(), ExecutorVersions.none(), [], 0)
        def repository = over(new GitProcessRunner())
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), gated)
        repository.apply(TASK, new RunCommand.End(
                        RecordedOutcome.of(new TaskOutcome.Paused(gated, FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
    }

    // Scenario: git/git-task-persistence / A commit landing during a host lifecycle write fails that write
    def "FR8: a commit that lands after #write read the pair fails that write and stays the tip"() {
        given: 'another writer that lands a commit right after the first reading of the pair'
        String other = null
        def git = new ActsAfterGitCall(new GitProcessRunner(), PAIR_READ, {
            other = otherWriterLands(clone, TASK)
        })

        when:
        call(over(git))

        then: 'the write fails at the step that holds both refs to the reading'
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('closing ref transaction')
        git.hasActed()

        and: 'nothing of it landed: both refs name the commit of the other writer'
        gitOutput(clone, 'rev-parse', HEAD) == other
        registeredId(clone, TASK) == other

        where:
        write | call
        'an approval' | APPLY
        'an outcome record' | PARK
        'a write confirmation' | CONFIRM
    }

    // The reading comes before the worktree: a worktree checked out at the older tip and committed
    //     under a newer reading would take the other writer's files back out.
    def "FR8: a commit that lands while #write makes the task worktree fails that write"() {
        given: 'a clone with no worktree of the task'
        gitOutput(clone, 'worktree', 'remove', '--force', worktree().toString())
        String other = null
        def git = new ActsAfterGitCall(new GitProcessRunner(), WORKTREE_MADE, {
            other = otherWriterLands(clone, TASK)
        })

        when:
        call(over(git))

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('closing ref transaction')
        git.hasActed()
        gitOutput(clone, 'rev-parse', HEAD) == other
        registeredId(clone, TASK) == other

        where:
        write | call
        'an approval' | APPLY
        'a write confirmation' | CONFIRM
    }

    // Scenario: git/git-task-persistence / A host lifecycle write reads both documents at one registered commit
    def "FR8: a register that moves between the two document reads changes neither document"() {
        given: 'a commit with the gate approved, and the pair put back to the parked commit before it'
        def parked = registeredId(clone, TASK)
        over(new GitProcessRunner()).apply(TASK, new RunCommand.Approve(GATE, definition()))
        def approved = registeredId(clone, TASK)
        movePair(clone, TASK, parked, parked)

        and: 'another writer that lands that commit after task.json was read and before state.json is'
        def git = new ActsAfterGitCall(new GitProcessRunner(), TASK_JSON_READ, {
            movePair(clone, TASK, approved, approved)
        })

        when:
        over(git).apply(TASK, new RunCommand.Approve(GATE, definition()))

        then: 'the gate is still open in the state the write read, so it refuses nothing and loses the race'
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('closing ref transaction')
        git.hasActed()
        gitOutput(clone, 'rev-parse', HEAD) == approved
        registeredId(clone, TASK) == approved
    }

    // What the lost write left in the worktree and its index is put back from the register by the next one.
    def "FR8: the attempt after a lost race lands on the other writer's commit and takes neither document from the lost one"() {
        given: 'a confirmation that cleared the marker in the worktree and lost the race'
        String other = null
        def git = new ActsAfterGitCall(new GitProcessRunner(), PAIR_READ, {
            other = otherWriterLands(clone, TASK)
        })
        try {
            over(git).confirmTerminalWrite(TASK)
            assert false: 'the confirmation did not lose the race'
        } catch (GitTaskRepositoryException lost) {
            assert lost.message.contains('closing ref transaction')
        }
        assert !gitOutput(worktree(), 'status', '--porcelain').blank

        when:
        over(new GitProcessRunner()).apply(TASK, new RunCommand.Approve(GATE, definition()))

        then:
        gitOutput(clone, 'rev-parse', HEAD + '~1') == other
        registeredId(clone, TASK) == gitOutput(clone, 'rev-parse', HEAD)
        gitOutput(worktree(), 'status', '--porcelain').blank

        and: 'both documents are the approval of the commit it stands on'
        StateJsonMapper.fromDto(StateJsonMapper.readDto(document('state.json'))).position() == new Position.AtStage('verify')
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(document('task.json'))).outcome() == null
    }

    def "FR8: #write on a branch with no register fails and moves nothing"() {
        given:
        gitOutput(clone, 'update-ref', '-d', FactoryRegisterRefs.of(TASK).name())
        def tip = gitOutput(clone, 'rev-parse', HEAD)

        when:
        call(over(new GitProcessRunner()))

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('the clone holds no factory register of the task')
        gitOutput(clone, 'rev-parse', HEAD) == tip

        where:
        write | call
        'an approval' | APPLY
        'a write confirmation' | CONFIRM
    }

    // UX2: every reader of the failure prints its message and few print its cause, so the message says
    //     which git command failed and in what words.
    def "UX2: #write whose pair cannot be read says which git command failed and in git's words"() {
        given: 'a configuration git refuses, naming the file'
        clone.resolve('.git/config').toFile() << '\n[broken\n'

        when:
        call(over(new GitProcessRunner()))

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('(locating task branch): could not read ' + HEAD + ': git show-ref exited 128')
        failure.message.contains('.git/config')
        failure.cause instanceof BranchTipUnavailableException

        where:
        write | call
        'an approval' | APPLY
        'a write confirmation' | CONFIRM
    }

    private GitTaskRepository over(GitRunner git) {
        new GitTaskRepository(git, registered, ClaimEpochSource.NONE, new VirtualClock())
    }

    private Path worktree() {
        registered.worktrees().resolve(TASK)
    }

    private UntrustedText document(String file) {
        new GitProcessRunner().run(clone, 'show', HEAD + ':.gnomish-task/' + file).stdout()
    }

    private static PipelineDefinition definition() {
        new PipelineDefinition('1', new AutonomyLimits(5), [
            stageOf('implement', AdvancementMode.MANUAL),
            stageOf('verify', AdvancementMode.AUTO)
        ])
    }

    private static StageDefinition stageOf(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(5), mode)
    }
}
