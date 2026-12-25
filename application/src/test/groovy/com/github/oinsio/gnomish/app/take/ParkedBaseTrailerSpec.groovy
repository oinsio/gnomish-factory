package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.git.BaseRefusal
import com.github.oinsio.gnomish.app.port.git.BaseRemedy
import com.github.oinsio.gnomish.baseref.UnderdeterminedCause
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR2, FR6, FR9, FR12, FR13 of add-base-ref-resolution: every deterministic base park closes with
 * the same paragraph — no attempt spent, no claim released, re-claiming pointless — followed by the
 * one remedy that report's own failure has. The reports are driven here rather than each in
 * its own spec: the point of {@link ParkedBaseTrailer} is that the sentence an operator learns to
 * recognize is identical across them, which only a spec seeing them all can assert.
 */
class ParkedBaseTrailerSpec extends Specification {

    private static final String SHARED = 'No stage attempt was spent and the claim was not released:' +
    ' the failure is deterministic, so re-claiming would only repeat it. '

    private static final BaseRemedy REPAIR = new BaseRemedy.RepairThenReturn(UntrustedText.factory('Repair it.'))
    private static final BaseRemedy REPAIR_OR_REPLACE =
    new BaseRemedy.RepairOrReplace(UntrustedText.factory('Repair it.'))
    private static final String ANOTHER_BASE = 'name another base for this task: a branch, a tag or a commit'
    private static final String NEW_TASK = 'close this task and create a new task for the work: the factory does not' +
    ' start a task a second time'

    def "every base park report closes with the shared trailer and its own remedy (#report)"() {
        expect:
        rendered.endsWith(SHARED + remedy)

        where:
        report | rendered | remedy
        'underdetermined' | FreshClaimBaseReport.underdetermined(
                'PROJ-1', UnderdeterminedCause.DESIGNATOR_CONFLICT, [UntrustedText.tracker('main')],
                'two values on one task') |
                "Fix the task's base designator or the project's allowed bases, then return the task to work."
        'law failed to load' | BaseLawReport.of('PROJ-1', 'release/1.18',
                ObjectId.of('0123456789abcdef0123456789abcdef01234567'),
                [
                    new ConfigError('pipeline.yaml', 'stages', "missing required field 'stages'")
                ]) |
                'Fix .gnomish/ on the base and return the task to work.'
    }

    // FR12 of fix-torn-pair-read (design D11): one refusal reaches a new task, which can take another
    //     base, and a resumed one, whose pin is final. Each comment advises what its operator can do.
    def "FR12: the report of #task closes with what its operator can do about #remedy"() {
        given:
        def refusal = new BaseRefusal(UntrustedText.factory('The base cannot be used.'), remedy)

        when:
        def report = render.call('PROJ-1', 'release/1.18', refusal)

        then:
        report.contains('The base cannot be used.')
        report.endsWith(SHARED + ending)

        where:
        task | render | remedy | ending
        'a new task' | FreshClaimBaseReport.&refused | REPAIR | 'Repair it. Then return the task to work.'
        'a resumed task' | ResumeBaseReport.&unresolved | REPAIR | 'Repair it. Then return the task to work.'
        'a new task' | FreshClaimBaseReport.&refused | REPAIR_OR_REPLACE |
                "Repair it. If that is not possible, ${ANOTHER_BASE}. Then return the task to work."
        'a resumed task' | ResumeBaseReport.&unresolved | REPAIR_OR_REPLACE |
                "Repair it. Then return the task to work. If that is not possible, ${NEW_TASK}."
        'a new task' | FreshClaimBaseReport.&refused | new BaseRemedy.Replace() |
                "Nothing can repair this base, so ${ANOTHER_BASE}. Then return the task to work."
        'a resumed task' | ResumeBaseReport.&unresolved | new BaseRemedy.Replace() |
                "Nothing can repair this base, so ${NEW_TASK}."
        'a new task' | FreshClaimBaseReport.&refused |
                new BaseRemedy.ContinueByHand(UntrustedText.factory('Run it by hand.')) | 'Run it by hand.'
        'a resumed task' | ResumeBaseReport.&unresolved |
                new BaseRemedy.ContinueByHand(UntrustedText.factory('Run it by hand.')) | 'Run it by hand.'
    }

    // The pin HEAD was never a ref of origin, so "no longer resolves" was false for it.
    def "FR12: the first line of the resume report is true for the pin HEAD too"() {
        expect:
        ResumeBaseReport.unresolved('PROJ-1', 'HEAD', new BaseRefusal(UntrustedText.factory('No.'), REPAIR)).readLines()[0] ==
                'Task PROJ-1 is parked: the factory could not get the current commit of its pinned base.'
    }

    def "FR12: a remedy leaves its carrier through the comment plane"() {
        given:
        def refusal = new BaseRefusal(UntrustedText.factory('No.'),
                new BaseRemedy.ContinueByHand(UntrustedText.subprocess('ask @team about #123')))

        when:
        def report = ResumeBaseReport.unresolved('PROJ-1', 'release/1.18', refusal)

        then:
        !report.contains('@team')
        !report.contains('#123')
    }
}
