package com.github.oinsio.gnomish.adapter.agent

import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR8, NFR-C1 of add-subscription-limit-gate, design D19: the decorator answers whether its {@code
 * execute} would answer a request from the snapshot by the one match {@code execute} consumes — the
 * interrupted verification's stage and round — and asking consumes nothing and reaches no executor.
 * The resume itself is {@link ResumeVerificationStageExecutorSpec}'s.
 */
class ResumeVerificationRecordQuestionSpec extends Specification {

    def delegate = Mock(StageExecutor)

    private static PendingVerification interrupted() {
        new PendingVerification('abc123', 'work', 2, RoundToken.of('0a1b2c3d'), RoundClose.VERIFIABLE, new AnswerFileReading.Absent(),
                'abc123', ['abc123'])
    }

    /** A pending round: a pending round commit above the round's pending-round snapshot. */
    private static PendingVerification pendingRound() {
        new PendingVerification('psnap', 'work', 2, RoundToken.of('0a1b2c3d'), RoundClose.PENDING, new AnswerFileReading.Absent(), 'pend',
                ['pend', 'psnap'])
    }

    private static StageExecutor.Request request(String stageName, int attempt) {
        new StageExecutor.Request(
                new TaskContext('T-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                new StageDefinition(stageName, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
                'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO),
                new FakeWorkspace(), attempt, [], new EntryExplanation.NoReason())
    }

    def "D19: the request of the interrupted verification's stage and round is answered from the record, and asking reaches no executor"() {
        when:
        def answer = new ResumeVerificationStageExecutor(delegate, interrupted()).answersFromRecord(request('work', 2))

        then:
        answer
        0 * delegate._
    }

    def "D19: #what is not answered from the record"() {
        expect:
        !new ResumeVerificationStageExecutor(delegate, pending).answersFromRecord(request(stageName, attempt))

        where:
        what | pending | stageName | attempt
        'another stage' | interrupted() | 'build' | 2
        'another round' | interrupted() | 'work' | 1
        'no interrupted round' | null | 'work' | 2
        'a pending round' | pendingRound() | 'work' | 2
    }

    def "D19: asking consumes nothing; the execute it predicted answers from the record and consumes the match"() {
        given:
        def executor = new ResumeVerificationStageExecutor(delegate, interrupted())
        def matching = request('work', 2)

        when:
        executor.answersFromRecord(matching)
        executor.answersFromRecord(matching)
        executor.execute(matching)

        then: 'execute answered without the delegate'
        0 * delegate.execute(_)

        and: 'the match is consumed: the same request is no longer answered from the record'
        !executor.answersFromRecord(matching)
    }
}
