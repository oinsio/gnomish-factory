package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * FR4, NFR-O1 of harden-verification-integrity (design D3; D8 rows {@code ProtectedPathMatcher} and
 * {@code AttemptChangesSource}): the identity the design claims — the protected changes a judge receives
 * are the list {@code diff-scope} reports — asserted end to end, on a real bare origin, through the run's
 * assembly ({@link ExecutorAdapterSelector#stageRounds}), on both branch media ({@link
 * ProtectedChangesFlowSpecBase}).
 */
class ProtectedChangesIdentitySpec extends ProtectedChangesFlowSpecBase {

    /** What {@code diff-scope} reported, as "path glob kind": its one run's results, each a note. */
    List<String> reported() {
        assert diffScope.size() == 1
        def reply = diffScope[0].answer() as ExecutionResult.VerdictReply
        (reply.answer() as VerdictAnswer.Sarif).results().collect { result ->
            def finding = result.finding()
            "${finding.location()} ${(finding.message() =~ /\(by (.+)\)$/)[0][1]} ${finding.details() - 'change: '}".toString()
        }
    }

    /** The protected changes a judge prompt carries inside its data delimiters, as "path glob kind". */
    static List<String> rendered(String prompt) {
        def delimiter = (prompt =~ /Everything between the two (.+) lines below/)[0][1] as String
        def open = prompt.indexOf(delimiter + '\n', prompt.indexOf('lines below')) + delimiter.length()
        def block = prompt.substring(open, prompt.indexOf(delimiter, open))
        block.readLines().findResults { line ->
            def entry = line =~ /^- (.+) \(protected by (.+)\): (added|modified|deleted)$/
            entry.matches() ? "${entry[0][1]} ${entry[0][2]} ${entry[0][3]}".toString() : null
        }
    }

    // Scenario: verification/sealed-assets / Judge sees the protected change
    def "FR4, D8: on the host the judge's prompt carries, inside its data delimiters, exactly the list diff-scope reports"() {
        given:
        judge = JudgeChecks.agent('criteria.md', FakeAgentSupport.JUDGE_MODEL)

        when:
        def outcome = runHost()

        then:
        outcome instanceof TaskOutcome.Completed
        reported() == EXPECTED
        def prompts = capture.toFile().text.split(/(?m)^---$/).findAll {
            it.contains('=== Acceptance criteria')
        }
        prompts.size() == 1
        rendered(prompts[0]) == reported()
    }

    // Scenario: executor/wire-contract / The request carries the protected changes
    def "FR4, D8: in a box the judge's request carries as roleInputs.protectedChanges exactly the list diff-scope reports"() {
        given:
        judge = new VerifyCheck.Judge('criteria.md', new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:],
        Sandbox.none(), JUDGE_PROGRAM), Severity.DEFAULT)

        when:
        def outcome = runBox()

        then:
        outcome instanceof TaskOutcome.Completed
        reported() == EXPECTED
        def request = ExecutorContractJson.reader().readTree(StandIn.beside(judgeLink, 'request').toFile().text)
        request.path('roleInputs').path('protectedChanges').collect {
            "${it.path('path').asText()} ${it.path('glob').asText()} ${it.path('kind').asText()}".toString()
        } == reported()
        rendered(request.path('roleInputs').path('criteria').asText()) == reported()
    }
}
