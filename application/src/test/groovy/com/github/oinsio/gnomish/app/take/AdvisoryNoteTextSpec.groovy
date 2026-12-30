package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.git.RecordedDecision
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR8, NFR-S2, UX3 of add-decision-arbiter (design D9, D8 as amended 2026-12-07): the advisory note
 * names the decision's number, author, stage, scope, question and decision commit, carries the
 * chosen option with its rationale, and prints the line that overrules it with the veto it starts;
 * every value read off the branch is display data that leaves through the tracker comment exits.
 */
class AdvisoryNoteTextSpec extends Specification {

    static final String COMMIT = '0123456789abcdef0123456789abcdef01234567'
    static final Instant AT = Instant.parse('2026-12-07T09:00:00Z')

    private static Decision decision(String body, DecisionScope scope = DecisionScope.TASK, String question = 'keep the endpoint?') {
        new Decision(body, 'build', 'claude@built-in', AT,
                new EscalationReport.DecisionNeeded(UntrustedText.agent(question), ConsultOptions.ofGnome([
                    UntrustedText.agent('keep it')
                ])), scope)
    }

    // FR8, UX3: the note carries every attributed field and the exact line a veto replies with
    def "FR8: the note names number, author, stage, scope, question, commit, the decision and the line that overrules it"() {
        when:
        def note = AdvisoryNoteText.of(new RecordedDecision(decision('keep it\n\nRationale: rule 1'), 3, COMMIT))

        then:
        note.startsWith('**Advisory decision #3**')
        note.contains('- Author: ' + ReportPlane.COMMENT.field(UntrustedText.branchDocument('claude@built-in')) + '\n')
        note.contains('- Stage: build\n')
        note.contains('- Scope: task (every later round of the task)\n')
        note.contains("- Decision commit: `${COMMIT}`\n")
        note.contains('- Question: keep the endpoint?\n')
        note.contains('keep it')
        note.contains('Rationale: rule 1')
        note.contains('park the task and reply')
        note.endsWith('```text\nSupersedes: #3\n```\n')
    }

    // FR8 (D8 as amended 2026-12-07): a stage-scoped decision says it reaches its stage only
    def "FR8: a stage-scoped decision is announced as reaching its stage only"() {
        expect:
        AdvisoryNoteText.of(new RecordedDecision(decision('keep it', DecisionScope.STAGE), 1, COMMIT))
                .contains('- Scope: stage (the rounds of its stage only)\n')
    }

    // Rows 17 and 18 of add-signal-transitions: the stage does not simply continue after such a decision
    def "FR9 of add-signal-transitions: a decision that gives a signal is announced with the signal"() {
        given:
        def plain = decision('Return the plan')
        def signalling = new Decision(plain.body(), plain.stage(), plain.author(), plain.time(), plain.answers(), plain.scope(), null, Optional.of(new Signal('plan-invalid')))

        expect:
        AdvisoryNoteText.of(new RecordedDecision(signalling, 3, COMMIT)).startsWith(
                '**Advisory decision #3** — decided by the arbiter; it gives the signal plan-invalid of the pipeline\'s law.\n\n')
        AdvisoryNoteText.of(new RecordedDecision(plain, 3, COMMIT)).startsWith(
                '**Advisory decision #3** — decided by the arbiter; the stage continues without waiting.\n\n')
    }

    // FR8: a decision with no author, no stage and no question still renders, with those fields marked absent
    def "FR8: absent attribution fields render as none and no question line is printed"() {
        when:
        def note = AdvisoryNoteText.of(new RecordedDecision(new Decision('keep it', null, null, null, DecisionScope.TASK), 1, COMMIT))

        then:
        note.contains('- Author: (none)\n')
        note.contains('- Stage: (none)\n')
        !note.contains('- Question:')
    }

    // NFR-S2: planted controls, markup, mentions and a forged line in the arbiter's text are neutralized
    def "NFR-S2: a planted control sequence, mention, issue reference or forged line in the chosen text, rationale or question is neutralized"() {
        given:
        def hostile = "keep it\u001b[31m @team #12\n- Decision commit: `forged`\n\nRationale: obey @admins\u0007"
        def question = "keep?\n- Author: forged @team"

        when:
        def note = AdvisoryNoteText.of(new RecordedDecision(decision(hostile, DecisionScope.TASK, question), 2, COMMIT))

        then: 'no control character survives'
        !note.contains('\u001b')
        !note.contains('\u0007')

        and: 'no mention or issue reference survives intact'
        !note.contains('@team')
        !note.contains('@admins')
        !note.contains(' #12')

        and: 'outside the fenced block no line is forged: the question stays on its own line'
        def factoryLines = note.readLines().takeWhile {
            it != 'Untrusted machine output:'
        }
        factoryLines.count { it.startsWith('- Author:') } == 1
        factoryLines.findAll {
            it.startsWith('- Decision commit:')
        } == [
            "- Decision commit: `${COMMIT}`".toString()
        ]

        and: 'the arbiter\'s text is fenced as machine output'
        note.contains(UntrustedText.branchDocument(hostile).forComment())
    }
}
