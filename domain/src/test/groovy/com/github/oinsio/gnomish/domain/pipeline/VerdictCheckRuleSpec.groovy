package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import java.time.Duration
import spock.lang.Specification

/**
 * VerdictCheckRule (FR4 of migrate-verify-to-executor-contract; design D3): an {@code scm-status}
 * check declares the contexts it waits for, and a check names an executor of the registry. Where a
 * check runs is no longer the manifest's to declare (FR10, design D11 of
 * harden-verification-integrity), so a credentialed executor is no placement error. Pure.
 */
class VerdictCheckRuleSpec extends Specification {

    private static VerifyCheck.Executor check(VerifyCheck.Token token, String executor, List<String> expected = []) {
        new VerifyCheck.Executor(token, executor, 'sonar/gate', [:], Duration.ofSeconds(5), Duration.ofMinutes(5),
        VerifyCheck.TimeoutClass.QUALITY, [], Threshold.DEFAULT, expected, Severity.DEFAULT)
    }

    private static VerifyCheck.Executor check(String executor, List<String> expected = []) {
        check(VerifyCheck.Token.EXECUTOR, executor, expected)
    }

    private static ExecutorDeclaration declared(String name, List<String> credentials) {
        new ExecutorDeclaration(name, ExecutorDeclaration.Type.PROGRAM, [name], [:], credentials, [])
    }

    private static PipelineDefinition pipeline(List<VerifyCheck> checks, List<ExecutorDeclaration> executors = []) {
        def stage = new StageDefinition('verify', 'Purpose of verify', [new ArtifactInput.Source()], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:]),
        'stages/verify/instructions.md', checks, new AutonomyLimits(2), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(2), [stage], null, executors)
    }

    // FR4, D3: expected contexts are the only cure for "pending forever"
    // Scenario: pipeline/pipeline-config / Missing expected list
    def "FR4: an scm-status check declaring no expected contexts is a located error naming the check"() {
        expect:
        VerdictCheckRule.validate(pipeline([
            check(VerifyCheck.Executor.SCM_STATUS)
        ])) == [
            new ConfigError('stages/verify/stage.yaml', 'verify[0].expected',
            "scm-status check 'sonar/gate' declares no expected contexts; list the context names it waits for under 'expected'")
        ]
    }

    // FR4: the rule binds the scm-status executor whatever form names it, and no other executor
    def "FR4: #executor declared as #token with expected #expected yields #count error(s)"() {
        expect:
        VerdictCheckRule.validate(pipeline([
            check(token, executor, expected)
        ])).size() == count

        where:
        token | executor | expected || count
        VerifyCheck.Token.EXTERNAL | 'scm-status' | [] || 1
        VerifyCheck.Token.EXECUTOR | 'scm-status' | ['ci/build'] || 0
        VerifyCheck.Token.EXECUTOR | 'github-actions' | [] || 0
    }

    // FR10 (harden-verification-integrity, D11): no check declares its box, so a credentialed
    //     executor named by any form is no placement error, and only the expected rule reports
    def "FR10: a check naming an executor granted credentials yields no placement error"() {
        when:
        def errors = VerdictCheckRule.validate(pipeline([
            check(VerifyCheck.Token.EXTERNAL, 'sonarqube'),
            JudgeChecks.agent('criteria.md', 'claude-sonnet-4-5'),
            check(VerifyCheck.Token.EXECUTOR, 'sonarqube', ['ci']),
            check(VerifyCheck.Executor.SCM_STATUS)
        ], [
            declared('sonarqube', ['SONAR_TOKEN'])
        ]))

        then:
        errors*.where() == ['verify[3].expected']
    }

    // FR1, UX2 (design D18): a check names an executor of the registry — a built-in or a declaration
    def "FR1, UX2: a #token check naming an unknown executor is a located error at #field listing the seven and the law's names"() {
        expect:
        VerdictCheckRule.validate(pipeline([
            check(token, 'sonar')
        ], [
            declared('acme', [])
        ])) == [
            new ConfigError('stages/verify/stage.yaml', "verify[0].${field}".toString(),
            "check 'sonar/gate' names unknown executor 'sonar'; the registry's executors are "
            + 'files-exist, shell, github-actions, scm-status, http, diff-scope, command, acme')
        ]

        where:
        token | field
        VerifyCheck.Token.EXTERNAL | 'provider'
        VerifyCheck.Token.EXECUTOR | 'executor'
    }

    // FR1: a built-in, a law declaration, and a blank name (the sanity rule's) are no unknown executor
    def "FR1: a check naming '#executor' yields no name error"() {
        expect:
        VerdictCheckRule.validate(pipeline([
            check(executor, ['ci'])
        ], [
            declared('acme', [])
        ])) == []

        where:
        executor << BuiltInExecutors.CHECK_NAMES + ['acme', '']
    }

    // FR14, D12 of extract-agent-round-runner: reserving 'claude' leaves a check naming it an unknown
    //     executor, as before the reservation — an agent reaches a check only through a judge block
    def "FR14: a check naming the reserved agent entry 'claude' is an unknown executor"() {
        when:
        def errors = VerdictCheckRule.validate(pipeline([
            check('claude', ['ci'])
        ], [
            declared('acme', [])
        ]))

        then:
        errors*.message() == [
            "check 'sonar/gate' names unknown executor 'claude'; the registry's executors are "
            + 'files-exist, shell, github-actions, scm-status, http, diff-scope, command, acme'
        ]
    }
}
