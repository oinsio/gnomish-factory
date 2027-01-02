package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The life of {@code refusedTransition} on the branch (FR7, FR9, NFR-R2 of add-signal-transitions;
 * design D11 as amended during task 7.2), on both persistence media: the decision's commit writes it
 * with the decision, the park leaves it as it is, and the commit of a human's reply removes it.
 */
class RefusedTransitionCommitSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    static final Signal REPLAN = new Signal('plan-invalid')
    static final RuleRef RULE = new RuleRef('implement', REPLAN)
    static final StageVisit TAKEN = new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(RULE, SignalSource.ARBITER)), OptionalInt.of(1))

    static final PipelineDefinition LAW = new PipelineDefinition('1', new AutonomyLimits(3), [
        stage('plan', []),
        stage('implement', [
            new TransitionRule(REPLAN, 'plan', [SignalSource.ARBITER] as Set, OptionalInt.of(1), Optional.of('Return the plan'))
        ])
    ])

    @TempDir
    Path tempDir

    private static StageDefinition stage(String name, List<TransitionRule> rules) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO, false, null, rules, Optional.empty())
    }

    /** At {@code implement} with the rule's one transition taken, so its limit is spent. */
    private static TaskState spent() {
        new TaskState(new Position.AtStage('implement'), new StageVisit(3, VisitOpening.ADVANCED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 1, TransitionCounts.recorded([TAKEN], 1))
    }

    private static Decision decision(String author, Signal signal) {
        new Decision('Return the plan', 'implement', author, Instant.parse('2026-12-27T10:00:00Z'), null, DecisionScope.TASK, null, Optional.ofNullable(signal))
    }

    /** The medium's store, its task started at {@link #spent}, and the repository its branch lives in. */
    private Tuple2<TaskLifecycleStore, Path> started(String medium) {
        Path clone = initWorkingRepo(tempDir, 'clone')
        Files.writeString(clone.resolve('a.txt'), 'first')
        commitAll(clone, 'init')
        Path origin = initBareRepo(tempDir, 'origin.git')
        addRemote(clone, 'origin', origin.toString())
        gitOutput(clone, 'push', 'origin', 'HEAD:refs/heads/base')
        def host = medium == 'host'
        def runner = new GitProcessRunner()
        TaskLifecycleStore store = host
                ? new GitTaskRepository(runner, RegisteredCloneFixture.registered(tempDir.resolve('home'), clone), ClaimEpochSource.NONE, new VirtualClock())
                : new GitObjectsTaskRepository(GitObjects.open(origin, Files.createDirectories(tempDir.resolve('index'))), runner, origin,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'), new VirtualClock(), ClaimEpochSource.NONE)
        store.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        host ? TaskStart.commit(clone, 'HEAD') : TaskStart.commit(origin, 'refs/heads/base'),
        new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), spent())
        new Tuple2<>(store, host ? clone : origin)
    }

    private String show(Path repo, String file) {
        gitOutput(repo, 'show', "${HEAD}:.gnomish-task/${file}")
    }

    private TaskState state(Path repo) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(show(repo, 'state.json'))))
    }

    private List<Decision> decisions(Path repo) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(show(repo, 'task.json')))).context().decisions()
    }

    private int commits(Path repo) {
        gitOutput(repo, 'rev-list', '--count', HEAD) as int
    }

    // Scenario: git/git-task-persistence / The refusal rides the decision's commit
    // Scenario: git/git-task-persistence / A human's reply removes the refusal
    def "FR7, FR9: on the #medium medium the decision's commit carries the refusal, the park keeps it and a human's reply removes it"() {
        given:
        def (TaskLifecycleStore store, Path repo) = started(medium)
        def born = commits(repo)

        expect: 'nothing is refused before the decision'
        !show(repo, 'state.json').contains('refusedTransition')

        when: 'the arbiter gives the signal of the rule whose limit is spent'
        def decided = store.apply(TASK, new RunCommand.ArbiterDecided(decision('claude', REPLAN), LAW)) as RunChange.Applied

        then: 'one commit records the decision and the refusal, and the task stands where it asked'
        commits(repo) == born + 1
        decisions(repo)*.signal() == [Optional.of(REPLAN)]
        state(repo).refusedTransition() == Optional.of(new RefusedSignal(new EntryReason(RULE, SignalSource.ARBITER), []))
        state(repo).position() == spent().position()
        state(repo).visit() == spent().visit()
        state(repo).transitions() == spent().transitions()

        when: 'the task parks on the stopped transition'
        def before = show(repo, 'state.json')
        def report = new EscalationReport.TransitionStopped(RULE, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [TAKEN])
        store.apply(TASK, new RunCommand.End(new RecordedOutcome.Escalated(report), TrackerWrite.OWED))

        then:
        show(repo, 'state.json') == before
        decided.run().state() == state(repo)

        when: 'a human answers'
        store.apply(TASK, Replies.returned(decision('alice', null), LAW))

        then: 'the commit that opens the next visit carries no refusal'
        commits(repo) == born + 3
        !show(repo, 'state.json').contains('refusedTransition')
        state(repo).visit().number() == 4
        decisions(repo)*.author() == ['claude', 'alice']

        where:
        medium << ['host', 'container']
    }
}
