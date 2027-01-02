package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D16 of add-signal-transitions, the row "{@code TaskState}, transition counts": the counts
 * have no public constructor outside {@code TaskState} and the state mapper. {@code
 * TransitionCounts} has a private constructor and package-private raise and reset, so only the
 * engine package moves a count; what is left to come back through is the two public ways to have a
 * value — {@code TransitionCounts.none()} and {@code TransitionCounts.recorded(…)} — and the public
 * constructor of {@code TaskState}, any of which a second builder could use to mint counts or drop
 * them. This gate pins all three to {@code TaskState} and {@code StateJsonMapper}, the reader that
 * rebuilds a recorded state.
 *
 * <p>The mapper rebuilds recorded counts with {@code recorded(…)} and reads a document without
 * counts as {@code none()} (task 4.1 of add-signal-transitions), so every allowlist is asserted
 * exactly: {@code recorded(…)} is the mapper's alone, the other two both builders'.
 *
 * <p>Scope and shape as {@code PositionOwnerBoundarySpec}: production Java under any {@code
 * src/main}, {@code :test-fixtures} left out, comments stripped, whitespace inside a pattern
 * ignored, and seeded scenarios that test the detectors themselves.
 */
class TransitionCountsOwnerBoundarySpec extends Specification {

    private static final String TASK_STATE =
    'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/TaskState.java'

    private static final String STATE_MAPPER =
    'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/StateJsonMapper.java'

    /** The files allowed to build a state or a counts value, each with why. */
    private static final Map<String, String> BUILDERS = [
        (TASK_STATE): 'the owner: every transition builds its state and its counts',
        (STATE_MAPPER): 'the wire reader: a recorded state and its counts back into the domain',
    ]

    def "D16: a TaskState is constructed only by TaskState and the state mapper"() {
        given:
        def code = productionCode()

        expect: 'the scan reached both builders'
        code.keySet().containsAll(BUILDERS.keySet())

        and:
        offenders(code) { constructsState(it) } == BUILDERS.keySet().sort()
    }

    def "D16: TransitionCounts.none() is spelled only by TaskState and the state mapper"() {
        expect:
        offenders(productionCode()) {
            namesNone(it)
        } == BUILDERS.keySet().sort()
    }

    def "D16: TransitionCounts.recorded(…) is spelled by the state mapper and no other file"() {
        expect:
        offenders(productionCode()) {
            namesRecorded(it)
        } == [STATE_MAPPER]
    }

    def "the detectors: #shape"() {
        expect:
        def code = RepoSourceTree.stripComments(source)
        [
            constructsState(code),
            namesNone(code),
            namesRecorded(code)
        ] == detected

        where:
        shape | source || detected
        'a state constructed' | 'return new TaskState(p, v, 0, h, t, e, l, 0, c);' || [true, false, false]
        'a state constructed, wrapped' | 'return new  TaskState\n(\np);' || [true, false, false]
        'a state, fully qualified' | 'var s = new com.github.oinsio.gnomish.domain.engine.TaskState(p);' || [true, false, false]
        'a constructor reference' | 'map(TaskState::new)' || [true, false, false]
        'no counts' | 'var c = TransitionCounts.none();' || [false, true, false]
        'no counts, spaced' | 'var c = TransitionCounts . none ( );' || [false, true, false]
        'recorded counts' | 'TransitionCounts.recorded(map, 1, 2)' || [false, false, true]
        'recorded counts, wrapped' | 'TransitionCounts\n        .recorded(\n map, 1, 2)' || [false, false, true]
        'a read of the counts' | 'int n = state.transitions().task();' || [false, false, false]
        'a state of another type' | 'return new TaskStateDto(p);' || [false, false, false]
        'a state transition' | 'return state.decided();' || [false, false, false]
        'a string literal' | 'log("new TaskState(x) TransitionCounts.none()");' || [false, false, false]
        'a commented-out build' | '// new TaskState(p); TransitionCounts.recorded(m, 0, 0)' || [false, false, false]
    }

    /** Every production Java source outside {@code :test-fixtures}, by relative path, comments stripped. */
    private static Map<String, String> productionCode() {
        def sources = RepoSourceTree.productionSources {
            it.endsWith('.java') && !it.startsWith('test-fixtures/')
        }
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> offenders(Map<String, String> code, Closure<Boolean> detector) {
        code.findAll { path, text -> detector(text) }.keySet().sort()
    }

    private static boolean constructsState(String code) {
        def text = blankLiterals(code)
        text =~ /\bnew\s+(?:[\w$]+\s*\.\s*)*TaskState\s*\(/ || text =~ /\bTaskState\s*::\s*new\b/
    }

    private static boolean namesNone(String code) {
        blankLiterals(code) =~ /\bTransitionCounts\s*\.\s*none\s*\(/
    }

    private static boolean namesRecorded(String code) {
        blankLiterals(code) =~ /\bTransitionCounts\s*\.\s*recorded\s*\(/
    }

    /** The code with every string literal's content emptied, so a quoted pattern is not code. */
    private static String blankLiterals(String code) {
        code.replaceAll(/"(?:\\.|[^"\\\n])*"/, '""')
    }
}
