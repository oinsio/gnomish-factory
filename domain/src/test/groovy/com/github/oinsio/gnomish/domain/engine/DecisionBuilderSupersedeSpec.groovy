package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import java.time.Instant
import spock.lang.Specification

/**
 * The supersede's one producer (design D8, second amendment of 2026-12-07, of add-decision-arbiter):
 * {@link DecisionBuilder#answering} reads a reply's first non-blank line with the whitespace around
 * it dropped (D8 as amended 2026-12-07, tasks 5.4a and 5.4b), and {@code Supersedes: #<n>} with {@code n} naming one of the
 * decisions recorded so far makes the decision overrule record {@code n}; any other first line that
 * begins with {@code supersedes}, letter case ignored, overrules none and is handed back for the
 * caller's warning; a first line not beginning with the word is no line at all. The body is always
 * the whole reply.
 *
 * <p>FR8, FR9 of add-decision-arbiter.
 */
class DecisionBuilderSupersedeSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')
    private static final Position AT_BUILD = new Position.AtStage('build')

    private static List<Decision> recorded(int count) {
        (1..<(count + 1)).collect {
            new Decision("decision ${it}", 'build', 'alice', AT, DecisionScope.TASK)
        }
    }

    private static DecisionBuilder.Answer answer(String reply, int recordedCount = 3) {
        DecisionBuilder.answering(RuleFreeLaw.DEFINITION, AT_BUILD, null, recorded(recordedCount), reply, HumanAuthor.TRACKER, AT)
    }

    // FR8, FR9: the line names record n of the decisions recorded so far; the body is the whole reply
    def "a reply whose line names record #n over #count recorded decisions overrules record #n"() {
        given:
        def reply = "Supersedes: #${n}\nPatch it instead."

        when:
        def answer = answer(reply, count)

        then:
        answer.decision().supersedes() == n
        answer.decision().body() == reply
        answer.decision().scope() == DecisionScope.TASK
        answer.unhonoured() == Optional.empty()

        where:
        n | count
        1 | 1
        1 | 3
        3 | 3
    }

    // Scenario: pipeline/decision-arbiter / A line naming no earlier record is reported
    def "a line naming record #n of #count recorded overrules none and hands the line back"() {
        given:
        def reply = "Supersedes: #${n}\nPatch it instead."

        when:
        def answer = answer(reply, count)

        then:
        answer.decision().supersedes() == null
        answer.decision().body() == reply
        answer.unhonoured() == Optional.of(new UnhonouredLine.OfSupersede("Supersedes: #${n}"))

        where:
        n | count
        7 | 3
        4 | 3
        1 | 0
        999999999 | 3
    }

    // Scenario: pipeline/decision-arbiter / A mistyped line is reported
    def "a first line that is #shape overrules none and hands the line back"() {
        when:
        def answer = answer(reply)

        then:
        answer.decision().supersedes() == null
        answer.decision().body() == reply
        answer.unhonoured() == Optional.of(new UnhonouredLine.OfSupersede(line))

        where:
        shape | reply || line
        'another letter case, no space' | 'supersedes:#3\nx' || 'supersedes:#3'
        'record zero' | 'Supersedes: #0\nx' || 'Supersedes: #0'
        'a negative number' | 'Supersedes: #-1\nx' || 'Supersedes: #-1'
        'a leading zero' | 'Supersedes: #01\nx' || 'Supersedes: #01'
        'another letter case' | 'supersedes: #1\nx' || 'supersedes: #1'
        'all capitals' | 'SUPERSEDES: #1' || 'SUPERSEDES: #1'
        'no space after the colon' | 'Supersedes:#1\nx' || 'Supersedes:#1'
        'no hash' | 'Supersedes: 1\nx' || 'Supersedes: 1'
        'text after the number' | 'Supersedes: #1 please\nx' || 'Supersedes: #1 please'
        'a ten-digit number' | 'Supersedes: #1000000000\nx' || 'Supersedes: #1000000000'
        'the word alone' | 'Supersedes' || 'Supersedes'
        'the word in prose' | 'supersedes the plan\r\nx' || 'supersedes the plan'
        'a mistyped line with trailing blanks' | 'Supersedes:#1 \t\r\nx' || 'Supersedes:#1'
        'a mistyped line under a blank line' | '\n  supersedes: #1 \nx' || 'supersedes: #1'
    }

    // Scenario: pipeline/decision-arbiter / A reply without the line supersedes nothing
    def "a reply whose first line is #shape is read without the line and reports nothing"() {
        when:
        def answer = answer(reply)

        then:
        answer.decision().supersedes() == null
        answer.decision().body() == reply
        answer.unhonoured() == Optional.empty()

        where:
        shape | reply
        'plain prose' | 'Patch it instead.'
        'the line on the second line' | 'Patch it.\nSupersedes: #1'
        'a word shorter than supersedes' | 'Supersede: #1\nx'
        'a word that differs in its last letter' | 'Supersedez: #1\nx'
        'prose under a blank line, the line after it' | '\nPatch it.\nSupersedes: #1'
    }

    // FR8: a text with no non-blank line has no line (a decision refuses a blank body before it is read)
    def "a text of #shape reads as no line"() {
        expect:
        SupersedeLine.read(text) == new SupersedeLine.Absent()

        where:
        shape | text
        'nothing' | ''
        'blanks only' | ' \t\r\n  \n'
    }

    // FR8: any line terminator String.lines reads, and a one-line reply, still carry the line
    def "a reply #shape carries the line"() {
        when:
        def answer = answer(reply)

        then:
        answer.decision().supersedes() == 2
        answer.decision().body() == reply

        where:
        shape | reply
        'with CRLF line ends' | 'Supersedes: #2\r\nPatch it.'
        'with a carriage return alone' | 'Supersedes: #2\rPatch it.'
        'that is the line alone' | 'Supersedes: #2'
    }

    // Scenario: pipeline/decision-arbiter / Leading whitespace does not hide the line
    def "a line under #shape still overrules the record it names"() {
        when:
        def answer = answer(reply)

        then:
        answer.decision().supersedes() == 3
        answer.decision().body() == reply
        answer.unhonoured() == Optional.empty()

        where:
        shape | reply
        'a blank line and a space before it' | '\n Supersedes: #3\nPatch it.'
        'a space alone' | ' Supersedes: #3\nPatch it.'
        'blank lines of blanks and a tab' | '   \r\n\t\n\tSupersedes: #3 \r\nPatch it.'
    }

    // Scenario: pipeline/decision-arbiter / Trailing whitespace does not hide the line
    def "a line followed by #shape still overrules the record it names"() {
        when:
        def answer = answer(reply)

        then:
        answer.decision().supersedes() == 3
        answer.decision().body() == reply
        answer.unhonoured() == Optional.empty()

        where:
        shape | reply
        'a space and a carriage return' | 'Supersedes: #3 \r\nPatch it.'
        'a space alone' | 'Supersedes: #3 \nPatch it.'
        'a tab, in a one-line reply' | 'Supersedes: #3\t'
    }
}
