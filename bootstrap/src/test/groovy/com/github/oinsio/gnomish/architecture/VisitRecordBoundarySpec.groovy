package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D12 of model-task-run-aggregate, the current-visit row: {@code TaskState} owns the visit
 * (its number and its opening, recorded in {@code state.json}), and the two old ways of guessing
 * it are gone. Before the visit was recorded, a reader inferred it from the round history: "the
 * last round passed" meant a closed visit ({@code startOfStage}'s {@code PASSED} test), and "no
 * round and a decision" meant a visit a decision opened (the tests in {@code BranchTipFactsReader},
 * feeding {@code BranchShapeClassifier}, and in {@code TrackerAdvisoryNote}). Either test reappearing in production code is a second
 * owner of the visit, one that disagrees with the record on every state the record was written to
 * correct. This is a whole-tree question, so it lives in {@code :bootstrap}, the one module that
 * sees every layer.
 *
 * <p>The two exemptions read a legacy record, which names no visit, so the old rule is the only
 * reading it has (git-task-persistence "A state file without a visit record reads as before";
 * task-branch-contract "A legacy tip with a decision and no round is Answered"). Each is removed
 * by the change that raises the state file version; the gate then expects no offender at all.
 *
 * <p>The gate asserts the offenders are exactly the exemptions, not merely a subset: an exemption
 * the detector no longer finds is either dead (delete it here) or a detector that went blind, and
 * a clean tree cannot tell the two apart. The seeded scenarios below test the detector itself.
 *
 * <p>Not covered here: D12's exhaustion row also names this spec for "no comparison of {@code
 * attemptsUsed()} outside {@code TaskState}". Task 6.6 put that ban in {@code
 * PositionOwnerBoundarySpec}, beside the other D12 position rows.
 */
class VisitRecordBoundarySpec extends Specification {

    /** The legacy read of {@code state.json}: rounds of a record with no visit after a pass are the closed visit's. */
    private static final String STATE_MAPPER =
    'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/StateJsonMapper.java'

    /** The legacy arm of the tip facts: a record with no visit, no round and a decision was opened by the decision. */
    private static final String FACTS_READER =
    'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/BranchTipFactsReader.java'

    /**
     * Readers of the round history that infer nothing about the visit: they print the history as
     * recorded. Each spells a round-history read the sweep for this gate finds, so each is listed
     * with its reason, and the gate checks it still reads the history and still is not an offender.
     */
    private static final Map<String, String> DISPLAY_ONLY = [
        'application/src/main/java/com/github/oinsio/gnomish/status/OutcomeLines.java':
        'prints the last round\'s result word in the attempt-finished log line; compares it to nothing',
        'application/src/main/java/com/github/oinsio/gnomish/status/StatusTextRenderer.java':
        'skips the empty "Attempts:" section of the status text; reads no decision',
    ]

    /** How far apart, in lines, a round-emptiness test and a decision read still count as one test. */
    private static final int BESIDE_LINES = 15

    // D12: the visit has one owner; a reader that infers a closed visit from a passing last round,
    //     or a decided visit from no round and a decision, is a second owner of it.
    def "D12: the PASSED test and the no-round-and-a-decision test survive only in the two legacy exemptions"() {
        given: 'every production Java source, comments stripped'
        def sources = RepoSourceTree.productionSources { it.endsWith('.java') }
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        def code = sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
        def passedTests = offenders(code) {
            testsLastRoundPassed(it)
        }
        def noRoundTests = offenders(code) {
            testsNoRoundBesideDecision(it)
        }

        expect: 'the scan reached both exemptions'
        code.containsKey(STATE_MAPPER)
        code.containsKey(FACTS_READER)

        and: 'the PASSED test of the last round is spelled only in the state mapper\'s legacy read'
        passedTests == [STATE_MAPPER]

        and: 'the no-round-and-a-decision test is spelled only in the facts reader\'s legacy arm'
        noRoundTests == [FACTS_READER]
    }

    // The display-only readers are listed with their reason; the listing goes stale the moment one
    //     stops reading the history (delete its entry) or starts inferring a visit (the gate above
    //     fails on it).
    def "a display-only reader still reads the round history and infers no visit: #path"() {
        given:
        def file = RepoSourceTree.repoRoot().resolve(path).toFile()

        expect: 'the reader exists and still reads the round history'
        file.isFile()
        def text = flat(RepoSourceTree.code(file))
        text.contains('attempts().isEmpty()') || text.contains('attempts().getLast().result()')

        and: 'it is not an offender'
        !testsLastRoundPassed(RepoSourceTree.code(file))
        !testsNoRoundBesideDecision(RepoSourceTree.code(file))

        where:
        path << DISPLAY_ONLY.keySet()
    }

    // The detector is the gate: over the real tree it fires only on the exemptions, so nothing
    //     above proves it would fire on a new offender. A seeded test must be found in either spelling
    //     and across a line break; a display read and a comment must not be.
    def "the detector finds a seeded old test and leaves a display read alone: #shape"() {
        expect:
        (testsLastRoundPassed(RepoSourceTree.stripComments(source))
                || testsNoRoundBesideDecision(RepoSourceTree.stripComments(source))) == detected

        where:
        shape | source || detected
        'a != PASSED test' | 'if (state.attempts().getLast().result() != AttemptRecord.Result.PASSED) {' || true
        'a == PASSED test' | 'boolean closed = rounds.getLast().result() == AttemptRecord.Result.PASSED;' || true
        'a statically imported PASSED' | 'return rounds.getLast().result() == PASSED;' || true
        'a reversed comparison' | 'if (Result.PASSED == rounds.getLast().result()) {' || true
        'a test across a line break' | 'if (rounds.getLast()\n        .result() !=\n        AttemptRecord.Result.PASSED) {' || true
        'no round beside a decision' | 'var decisions = context.decisions();\nif (!state.attempts().isEmpty() || decisions.isEmpty()) {' || true
        'the wire spelling of it' | 'boolean rounds = isNotEmpty(dto.attempts());\nboolean asked = isNotEmpty(dto.decisions());' || true
        'a printed result word' | 'line += state.attempts().getLast().result().wire();' || false
        'an emptiness test with no decision' | 'if (report.attempts().isEmpty()) {\n    return;\n}' || false
        'a decision read far from it' | 'if (state.attempts().isEmpty()) {\n' + '\n' * BESIDE_LINES + 'var d = context.decisions();' || false
        'a commented-out test' | '// if (rounds.getLast().result() == AttemptRecord.Result.PASSED)' || false
    }

    /** The paths whose comment-stripped code the detector fires on, sorted — the gate's report. */
    private static List<String> offenders(Map<String, String> code, Closure<Boolean> detector) {
        code.findAll { path, text -> detector(text) }.keySet().sort()
    }

    /** Whether the code compares the last round's result with {@code PASSED}, in either order, whitespace ignored. */
    private static boolean testsLastRoundPassed(String code) {
        def text = flat(code)
        text =~ /getLast\(\)\.result\(\)(==|!=)(AttemptRecord\.)?(Result\.)?PASSED\b/ ||
                text =~ /\bPASSED(==|!=)[\w.()]*getLast\(\)\.result\(\)/
    }

    /**
     * Whether the code tests the round history for emptiness within {@link #BESIDE_LINES} lines of a
     * decision read: the domain spelling {@code attempts().isEmpty()} or the wire spelling {@code
     * isNotEmpty(dto.attempts())}.
     */
    private static boolean testsNoRoundBesideDecision(String code) {
        def lines = code.readLines().collect { flat(it) }
        lines.indexed().any { int i, String line ->
            if (!(line.contains('attempts().isEmpty()') || line =~ /isNotEmpty\([\w.]*attempts\(\)\)/)) {
                return false
            }
            def from = Math.max(0, i - BESIDE_LINES)
            def to = Math.min(lines.size() - 1, i + BESIDE_LINES)
            lines[from..to].any { it.contains('decisions()') }
        }
    }

    /** The code with every whitespace character removed, so a test the formatter wrapped still matches. */
    private static String flat(String code) {
        code.replaceAll(/\s+/, '')
    }
}
