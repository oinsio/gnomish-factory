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
 * <p>Required, by file, each asserted reached: the declarations ({@code TaskState}) and the call
 * sites that hand the reset state to a writer — {@code EscalationResume.decide}, whose result the
 * two {@code run} continuations land through {@code EscalationResume.land} ({@code appendDecision}
 * or {@code resumeFrom}), {@code TakeDecisionResume}, whose four resets go to {@code
 * mechanics.resumeFrom} or {@code mechanics.appendDecision}, and {@code DecisionTransition}, whose
 * arbiter decision goes to {@code DecisionRound.record}.
 *
 * <p>Permitted but not required: the two {@code ResumeMechanics} implementations. Task 5.2 of
 * make-checkpoint-gate-durable names them as owners of the hand-off, and a reset placed there would
 * sit beside the writer it feeds, but today they receive the reset state from {@code
 * TakeDecisionResume} and compute none — so they cannot be asserted reached. Also permitted: the
 * two readers of the {@code decided()} accessor of {@code DecisionCapReached} and its wire form, a
 * different method of the same name that the token cannot tell apart.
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
        ('application/src/main/java/com/github/oinsio/gnomish/app/EscalationResume.java'): 'run: decide resets, land writes through appendDecision or resumeFrom',
        ('application/src/main/java/com/github/oinsio/gnomish/app/TakeDecisionResume.java'): 'take: every reset goes to mechanics.resumeFrom or mechanics.appendDecision',
        // D7, D12 of add-decision-arbiter: the arbiter's decision lands with its reset in one write
        ('domain/src/main/java/com/github/oinsio/gnomish/domain/engine/DecisionTransition.java'): 'engine: a decided consult\'s reset goes to DecisionRound.record, the consult\'s appendDecision',
    ]

    /** Files that may name it without being required to. */
    private static final Map<String, String> PERMITTED = [
        ('application/src/main/java/com/github/oinsio/gnomish/app/HostResumeMechanics.java'): 'host ResumeMechanics: wraps resumeFrom/appendDecision; receives the reset state today',
        ('application/src/main/java/com/github/oinsio/gnomish/app/ContainerResumeMechanics.java'): 'container ResumeMechanics: wraps resumeFrom/appendDecision; receives the reset state today',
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
