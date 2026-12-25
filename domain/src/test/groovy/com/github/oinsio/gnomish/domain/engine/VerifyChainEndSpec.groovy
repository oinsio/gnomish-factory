package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages

/**
 * FR8, design D11 of harden-verification-integrity: the verify chain's one runner reports the end
 * of every chain exactly once, after its last check, whatever the chain ended on — every check
 * passed, a blocking check failed, a check could not be verified, an empty chain, and a throwable
 * no check adapter catches — so the check source can dispose the attempt's verification box.
 */
class VerifyChainEndSpec extends VerifyOrchestratorSpecBase {

    def "FR8: a chain that #endedOn reports its end once, after its last check ran"() {
        given:
        def builtinRunner = new ScriptedCheckRounds(builtinAnswers)
        if (builtinThrows) {
            builtinRunner.toThrow = new IllegalStateException('adapter kaboom')
        }
        def commandRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        commandRunner.onRun = { check, workspace -> assert chainEnds.isEmpty() }
        def checks = [
            builtin('files_exist'),
            command('./gradlew test')
        ]

        when:
        def result = orchestrator(builtinRunner, commandRunner)
                .verify(VerifyingStages.of(checks), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then:
        chainEnds == [KEY]
        result.results.size() == ran

        where:
        endedOn | builtinAnswers | builtinThrows || ran
        'passed every check' | [new Verdict.Pass(null, [])] | false || 2
        'failed on a blocking check' | [new Verdict.Fail([])] | false || 1
        'could not verify a check' | [] | true || 1
    }

    def "FR8: an empty chain reports its end too"() {
        when:
        orchestrator(new ScriptedCheckRounds(), new ScriptedCheckRounds())
                .verify(VerifyingStages.of([]), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then:
        chainEnds == [KEY]
    }

    def "FR8: a throwable no check adapter catches still reports the chain's end before it propagates"() {
        given:
        def commandRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        commandRunner.onRun = { check, workspace ->
            throw new AssertionError('the check died')
        }

        when:
        orchestrator(new ScriptedCheckRounds(), commandRunner)
                .verify(VerifyingStages.of([command('./gradlew test')]), CONTEXT, WORKSPACE, KEY,
                StartStates.at('build'), null)

        then:
        thrown(AssertionError)
        chainEnds == [KEY]
    }

    def "FR8: the unscoped receiver holds nothing and accepts every end"() {
        when:
        VerifyChainEnd.unscoped().chainEnded(KEY)

        then:
        noExceptionThrown()
    }
}
