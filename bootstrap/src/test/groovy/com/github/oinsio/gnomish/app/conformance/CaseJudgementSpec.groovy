package com.github.oinsio.gnomish.app.conformance

import static com.github.oinsio.gnomish.app.conformance.KitSubjectDouble.*

import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.Policy
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.WireDocument
import com.github.oinsio.gnomish.executorcontract.WireSchemas
import com.github.oinsio.gnomish.executorcontract.WireViolation
import com.github.oinsio.gnomish.executorcontract.Workspace
import com.github.oinsio.gnomish.testfixtures.executor.RenderedPolicy
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR3, FR12, FR24 of define-executor-contract: how the kit judges one answer — a schema breach
 * first, then the status, then what the role asks of a completed answer, read through the
 * contract's typed reading — and how a verdict and a report are printed (UX2). FR5 of
 * add-signal-transitions: a transform's answer is read too, so a malformed signal fails the case.
 */
class CaseJudgementSpec extends Specification {

    static final String SIGNAL = '{"kind":"signal","name":"needs-revision"}'
    static final String OTHER_CASE_SIGNAL = '{"kind":"signal","name":"conformance-signal-2"}'
    static final String BLANK_SIGNAL = '{"kind":"signal","name":" "}'

    private static CaseVerdict judged(Role role, ExecutorResult result, List<WireBreach> breaches = []) {
        CaseJudgement.judge(CaseRequest.of(KitCase.TRANSFORM, role, new Workspace('/w/case'), ExecutorContractJson.settingsTree([:])), result, breaches)
    }

    // FR4 of harden-verification-integrity (design D3): the kit's verdict request carries a protected
    //     change, so its wire check judges the field against the request schema and every candidate
    //     reads a request carrying it; the other roles carry none
    def "FR4: the kit's #role request carries #expected protected changes, and the request schema accepts it"() {
        given:
        def request = CaseRequest.of(KitCase.TRANSFORM, role, new Workspace('/w/case'), ExecutorContractJson.settingsTree([:]))

        expect:
        request.roleInputs().protectedChanges() == expected
        WireSchemas.judge(WireDocument.REQUEST, ExecutorContractJson.writer().writeValueAsString(request)) == []

        where:
        role | expected
        Role.VERDICT | [
            CaseRequest.PROTECTED_CHANGE
        ]
        Role.TRANSFORM | []
        Role.DECISION | []
    }

    def "FR12: in role #role an answer #shape is judged '#verdict'"() {
        expect:
        judged(role, result).line(KitCase.TRANSFORM) == verdict

        where:
        role | shape | result || verdict
        Role.TRANSFORM | 'completed' | result(Status.COMPLETED) || 'pass transform'
        Role.TRANSFORM | 'asking' | result(Status.COMPLETED, QUESTION) || 'pass transform'
        Role.TRANSFORM | 'giving a signal' | result(Status.COMPLETED, SIGNAL) || 'pass transform'
        Role.TRANSFORM | 'giving a blank signal' | result(Status.COMPLETED, BLANK_SIGNAL) || 'FAIL transform: answered a malformed answer: ' + malformed(BLANK_SIGNAL)
        Role.TRANSFORM | 'with a verdict' | result(Status.COMPLETED, VERDICT) || 'FAIL transform: answered a verdict where a change was asked'
        Role.TRANSFORM | 'choosing' | result(Status.COMPLETED, SELECT_FIRST) || 'FAIL transform: answered a choice where a change was asked'
        Role.VERDICT | 'with a verdict' | result(Status.COMPLETED, VERDICT) || 'pass transform'
        Role.VERDICT | 'with no answer' | result(Status.COMPLETED) || 'FAIL transform: completed with no answer, although role verdict needs one'
        Role.VERDICT | 'choosing' | result(Status.COMPLETED, SELECT_FIRST) || 'FAIL transform: answered a choice where a verdict was asked'
        Role.VERDICT | 'asking' | result(Status.COMPLETED, QUESTION) || 'FAIL transform: asked a question where a verdict was asked'
        Role.VERDICT | 'giving a signal' | result(Status.COMPLETED, SIGNAL) || 'FAIL transform: gave a signal where a verdict was asked'
        Role.DECISION | 'giving a signal' | result(Status.COMPLETED, SIGNAL) || 'FAIL transform: gave a signal where a decision was asked'
        Role.DECISION | 'with a verdict' | result(Status.COMPLETED, VERDICT) || 'FAIL transform: answered a verdict where a decision was asked'
        Role.DECISION | 'choosing an option' | result(Status.COMPLETED, SELECT_FIRST) || 'pass transform'
        Role.DECISION | 'asking with two options' | result(Status.COMPLETED, QUESTION) || 'pass transform'
        Role.DECISION | 'choosing a prefix' | result(Status.COMPLETED, '{"kind":"select","chosen":"first"}') || "FAIL transform: chose 'first', which is none of the options the request offered"
        Role.DECISION | 'choosing a longer text' | result(Status.COMPLETED, '{"kind":"select","chosen":"first option!"}') || "FAIL transform: chose 'first option!', which is none of the options the request offered"
        Role.DECISION | 'of an unknown kind' | result(Status.COMPLETED, '{"kind":"vote"}') || 'FAIL transform: answered a malformed answer: ' + malformed('{"kind":"vote"}')
        Role.EFFECT | 'asking' | result(Status.COMPLETED, QUESTION) || 'FAIL transform: asked a question where an effect was asked'
        Role.TRANSFORM | 'failed with a reason' | failed('no budget') || 'FAIL transform: answered failed/infrastructure: no budget'
        Role.TRANSFORM | 'failed with none' | failed(null) || 'FAIL transform: answered failed/infrastructure: no reason given'
        Role.TRANSFORM | 'pending' | result(Status.PENDING, null, 'k') || 'FAIL transform: answered pending to a request that asked for no pending run'
    }

    // Scenario: executor/conformance-kit / A transform executor passes the signal case
    // Scenario: executor/conformance-kit / A signal answer with a blank name fails the case
    // Scenario: executor/conformance-kit / An executor that declares signals and gives none fails the case
    // FR17 of add-signal-transitions (design D23): the request offers one name, and only that name passes
    def "FR17: the signal case judges an answer #shape '#verdict'"() {
        given:
        def request = CaseRequest.of(KitCase.SIGNAL, Role.TRANSFORM, new Workspace('/w/signal'), ExecutorContractJson.settingsTree([:]))

        expect:
        CaseJudgement.judge(request, result, []).line(KitCase.SIGNAL) == verdict

        where:
        shape | result || verdict
        'naming the offered signal' | result(Status.COMPLETED, OFFERED_SIGNAL) || 'pass signal'
        'with a blank name' | result(Status.COMPLETED, BLANK_SIGNAL) || 'FAIL signal: answered a malformed answer: ' + malformed(BLANK_SIGNAL)
        'missing' | result(Status.COMPLETED) || "FAIL signal: completed with no answer, although the request offered the signal 'conformance-signal' and asked for a 'signal' answer"
        'naming another signal' | result(Status.COMPLETED, SIGNAL) || "FAIL signal: gave the signal 'needs-revision', and the request offered 'conformance-signal'"
        'naming a longer signal' | result(Status.COMPLETED, OTHER_CASE_SIGNAL) || "FAIL signal: gave the signal 'conformance-signal-2', and the request offered 'conformance-signal'"
        'asking' | result(Status.COMPLETED, QUESTION) || 'FAIL signal: asked a question where a signal was asked'
        'with a verdict' | result(Status.COMPLETED, VERDICT) || 'FAIL signal: answered a verdict where a signal was asked'
        'choosing' | result(Status.COMPLETED, SELECT_FIRST) || 'FAIL signal: answered a choice where a signal was asked'
        'failed' | failed('no budget') || 'FAIL signal: answered failed/infrastructure: no budget'
        'pending' | result(Status.PENDING, null, 'k') || 'FAIL signal: answered pending to a request that asked for no pending run'
    }

    // FR17 of add-signal-transitions: a report of a blank name says which field is blank
    def "FR17: the reading of a blank signal name names the field name"() {
        expect:
        malformed(BLANK_SIGNAL).contains('signal.name')
    }

    // FR17 of add-signal-transitions (design D23): the other cases ask as they did
    def "FR17: the #kase.word request offers #signals, and the request schema accepts it"() {
        given:
        def request = CaseRequest.of(kase, kase.role(), new Workspace('/w/case'), ExecutorContractJson.settingsTree([:]))

        expect:
        request.roleInputs().signals() == signals
        WireSchemas.judge(WireDocument.REQUEST, ExecutorContractJson.writer().writeValueAsString(request)) == []

        where:
        kase | signals
        KitCase.TRANSFORM | []
        KitCase.VERDICT | []
        KitCase.DECISION | []
        KitCase.MALFORMED_ANSWER | []
        KitCase.SIGNAL | ['conformance-signal']
    }

    def "FR24: a schema breach fails the case first, whatever the result says"() {
        expect:
        judged(Role.TRANSFORM, result(Status.COMPLETED), [
            breach(WireDocument.RESULT),
            breach()
        ]) == new CaseVerdict.Failed(breach(WireDocument.RESULT).detail())
        breach(WireDocument.RESULT).detail() == 'the result document breaks its schema at enforcementLevel (enum): not in the enum'
        new WireBreach(WireDocument.ANSWER, new WireViolation('', 'json', UntrustedText.subprocess('cut'))).detail() ==
                'the answer document breaks its schema (json): cut'
    }

    // Scenario: executor/wire-contract / Policy is not a vendor tool name
    def "FR12: each role's request carries its own inputs and policy"() {
        expect:
        def request = CaseRequest.of(KitCase.TRANSFORM, role, new Workspace('/w/x'), ExecutorContractJson.settingsTree([:]))
        request.policy().getClass() == policy
        role.accepts(request.roleInputs())
        request.feedback() == [] && request.continuation() == null

        and: 'FR11: the request as written holds the abstract policy token alone and no vendor tool identifier'
        def written = ExecutorContractJson.writer().writeValueAsString(request)
        RenderedPolicy.abstractOnly(written)
        RenderedPolicy.vendorWords(written) == []

        where:
        role | policy
        Role.TRANSFORM | Policy.WorkspaceWrite
        Role.VERDICT | Policy.ReadOnly
        Role.DECISION | Policy.ReadOnly
        Role.EFFECT | Policy.ReadOnly
    }

    def "UX2: a line caps its detail at #CaseVerdict.DETAIL_CAP_CHARS characters, and a report counts its failures"() {
        given:
        String exact = 'x' * CaseVerdict.DETAIL_CAP_CHARS

        expect:
        new CaseVerdict.Failed(exact).line(KitCase.VERDICT) == 'FAIL verdict: ' + exact
        new CaseVerdict.NotApplicable(exact + 'y').line(KitCase.VERDICT) == 'n/a  verdict: ' + exact + '…'
        new KitReport([(KitCase.VERDICT): new CaseVerdict.Failed('a'), (KitCase.DESCRIBE): new CaseVerdict.Passed(),
            (KitCase.TRANSFORM): new CaseVerdict.Failed('b'), (KitCase.DECISION): new CaseVerdict.NotApplicable('c')]).failures() == 2
        new KitReport([(KitCase.VERDICT): new CaseVerdict.Passed(), (KitCase.DESCRIBE): new CaseVerdict.Passed()]).lines() ==
        [
            'pass describe',
            'pass verdict'
        ]
    }

    private static String malformed(String answer) {
        def reading = Answer.read(tree(answer), { String t ->
            UntrustedText.subprocess(t)
        })
        reading.reason().excerpt(300)
    }
}
