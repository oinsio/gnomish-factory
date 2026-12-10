package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import spock.lang.Specification

/**
 * Design D18 of add-subscription-limit-gate, the single-owner row "The configured model of a round":
 * the configured model is the {@code model} key of the settings the round's request carries, read by
 * one rule — a string, otherwise blank — and named by kind through the factory each kind's request
 * is built with: a {@code program} stage layers its declaration under the block, every other block,
 * a consult and a check send their own half.
 */
class RoundModelSpec extends Specification {

    static final ExecutorDeclaration ACME = new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, ['acme'],
    [model: 'acme-declared-1', depth: 2], [], [])

    def "FR8: the normalising side reads the model key as a string, blank when absent or not a string"() {
        expect:
        RoundModel.of(settings) == model

        where:
        settings || model
        [model: 'claude-opus-5-5'] || 'claude-opus-5-5'
        [:] || ''
        [model: 7] || ''
        [model: [name: 'x']] || ''
        [other: 'claude-opus-5-5'] || ''
    }

    def "D18: a program stage round is judged by its declaration's model under its block, as its request is built"() {
        given:
        def block = new StageDefinition.Executor(ExecutorType.PROGRAM, stageModel, [:], Sandbox.none(), 'acme')

        expect:
        RoundModel.ofStage(block, [ACME]) == model
        RoundModel.ofStage(block, [ACME]) == RoundModel.of(ExecutorSettings.of(ACME, block).values())

        where:
        stageModel || model
        '' || 'acme-declared-1'
        'acme-stage-2' || 'acme-stage-2'
    }

    def "D18: a program block whose declaration the list does not hold, and an agent block, send the block's own half"() {
        expect:
        RoundModel.ofStage(new StageDefinition.Executor(ExecutorType.PROGRAM, '', [model: 'own-1'], Sandbox.none(), 'other'),
        [ACME]) == 'own-1'
        RoundModel.ofStage(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fake-main-1', [:]), [ACME]) ==
        'claude-fake-main-1'
        RoundModel.ofStage(new StageDefinition.Executor(ExecutorType.COMMAND, '', [:]), [ACME]) == ''
    }

    def "D18: a consult and a check are judged by the block's half alone, never by a declaration"() {
        given:
        def program = new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme')
        def judge = new VerifyCheck.Judge('criteria.md', new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'judge-model', [:]),
        Severity.DEFAULT)

        expect:
        RoundModel.ofConsult(program) == ''
        RoundModel.ofConsult(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [:])) == 'arbiter-model'
        RoundModel.ofCheck(judge.asExecutorCheck()) == 'judge-model'
        RoundModel.ofCheck(VerifyChecks.builtin('files', [files: ['a']])) == ''
    }
}
