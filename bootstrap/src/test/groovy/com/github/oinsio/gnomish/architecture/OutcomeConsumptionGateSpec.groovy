package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D7 of make-checkpoint-gate-durable: a consumed outcome is cleared only by one of the
 * three lifecycle writers — {@code TaskRepository.appendDecision}, {@code approveCheckpoint},
 * {@code resumeFrom} — each landing the cleared outcome and the state the continuation runs from
 * in one commit. The attempts reset is that state: since design D6 of model-task-run-aggregate it
 * is computed by the decision and resume transitions, {@code TaskState.decided()} and {@code
 * TaskState.resumed()}, which also open the next visit. Either computed and run in memory with no
 * write is the defect the resumed write closed (a kill after the run started granted the budget
 * again on the next pickup). The transitions compile anywhere and pass any component spec, so this
 * scan keeps them where the hand-off to a writer is visible.
 *
 * <p>Required, by file, each asserted reached: the declarations ({@code TaskState}); {@code
 * TaskRun}, whose {@code handle} is the owner of the visit-opening transitions by design D12 of
 * model-task-run-aggregate (row "{@code TaskState}, visit-opening transitions") and whose answer
 * {@code LifecycleWrite} lands for both task repositories (D20); and, until task 9.3 moves it to
 * the run, the one old call site that hands the reset state to a writer: {@code
 * DecisionTransition}, whose arbiter decision goes to {@code DecisionRound.record}. Task 9.2 moved
 * the returns of {@code EscalationResume} and {@code TakeDecisionResume} to {@code apply}, so
 * neither names a transition any more, and neither may again.
 *
 * <p>Permitted but not required: the two readers of the {@code decided()} accessor of {@code
 * DecisionCapReached} and its wire form, a different method of the same name that the token cannot
 * tell apart.
 *
 * <p>Detection is a zero-argument call or a method reference of {@code decided} or {@code resumed}
 * in code, comments stripped — a call ({@code .decided()}), a method reference ({@code
 * TaskState::resumed}, which hands the reset to a stream or a callback and would otherwise bypass a
 * call-shaped pattern), and the declaration. A call with arguments ({@code
 * DecisionTransition.resumed(context, ...)}, {@code ResumedWriteCheck.resumed(taskId, ...)}) is a
 * different method and is not matched, nor is a longer identifier ({@code decidedBy()}) or a
 * variable named {@code decided}.
 *
 * <p>FR7 of make-checkpoint-gate-durable; FR6 of model-task-run-aggregate.
 */
class OutcomeConsumptionGateSpec extends Specification {

    /** Files that must name a reset transition, each with why. */
    private static final Map<String, String> REQUIRED = [
        ('domain/src/main/java/com/github/oinsio/gnomish/domain/engine/TaskState.java'): 'the declarations',
        // D12, D20 of model-task-run-aggregate: TaskRun.handle owns the visit-opening transitions
        ('domain/src/main/java/com/github/oinsio/gnomish/domain/engine/TaskRun.java'): 'handle: the owner; its answer is landed by LifecycleWrite, one commit',
        // D7, D12 of add-decision-arbiter: the arbiter's decision lands with its reset in one write
        ('domain/src/main/java/com/github/oinsio/gnomish/domain/engine/DecisionTransition.java'): 'engine: a decided consult\'s reset goes to DecisionRound.record, the consult\'s appendDecision',
    ]

    /** Files that may name it without being required to. */
    private static final Map<String, String> PERMITTED = [
        ('application/src/main/java/com/github/oinsio/gnomish/app/DecisionNeededRender.java'): 'reads DecisionCapReached.decided(), the cap\'s decided consults, not the transition',
        ('adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/SpentCapMapper.java'): 'maps DecisionCapReached.decided() and its DTO\'s decided(), not the transition',
    ]

    // FR7: the attempts reset lives only where its hand-off to a lifecycle writer is visible
    // Scenario: lifecycle/task-branch-contract / No in-memory attempt reset precedes its write
    def "FR7: the reset transitions are named in production only in the allowlisted files, the required ones all reached"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan really reached the tree'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        when:
        def naming = sources.findAll { namesReset(RepoSourceTree.code(it)) }
        .collect { RepoSourceTree.relative(it) } as Set

        then: 'no file outside the allowlist names the reset'
        (naming - REQUIRED.keySet() - PERMITTED.keySet()).sort() == []

        and: 'every required file is reached and still names it'
        (REQUIRED.keySet() - naming).sort() == []
    }

    // The detector is the gate — every spelling that reaches the methods is found, a mention is not
    def "the detector: #shape"() {
        expect:
        namesReset(source.readLines().collect {
            RepoSourceTree.codeOnly(it)
        }.join('\n')) == detected

        where:
        shape | source || detected
        'a decision call' | 'var reset = finalState.decided();' || true
        'a resume call' | 'var reset = finalState.resumed();' || true
        'a spaced call' | 'var reset = finalState . resumed ( );' || true
        'a method reference' | 'states.map(TaskState::decided)' || true
        'a spaced method reference' | 'states.map(TaskState :: resumed)' || true
        'an instance method reference' | 'Supplier<TaskState> s = finalState::decided;' || true
        'the declaration' | 'public TaskState resumed() {' || true
        'a call with arguments' | 'return transition.resumed(context, state, stage, asked);' || false
        'a longer identifier' | 'var r = finalState.decidedBy();' || false
        'a variable of the name' | 'TaskContext decided = ack(order);' || false
        'a javadoc mention' | ' * the state {@link TaskState#decided()} returns' || false
        'a trailing comment' | 'var r = finalState; // was finalState.resumed()' || false
        'a line comment' | '// finalState.decided()' || false
    }

    private static boolean namesReset(String code) {
        code =~ /(?<![\w$])(decided|resumed)\s*\(\s*\)|::\s*(decided|resumed)(?![\w$])/
    }
}
