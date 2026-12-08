package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import spock.lang.Specification

/**
 * FR11 of add-decision-arbiter (design D13): {@link GuardedExecutor} names the reason of the failure
 * it observes. A guard found dead after a request whose answer was not {@code pending} is an
 * {@code environment} failure — the factory's own box failed around the request — while a guard
 * found dead after a {@code pending} answer discards a run the factory can no longer reach, which a
 * repeat would start a second time: {@code no-result}.
 */
class GuardedExecutorReasonSpec extends Specification {

    def environment = Mock(TaskExecutionEnvironment)

    def delegate = Mock(Executor)

    def request = ProgramFixtures.request()

    private GuardedExecutor guarded() {
        GuardedExecutor.over(ProgramFailures.Subject.PROGRAM, 'judge-bot', environment, delegate)
    }

    // Scenario: executor/wire-contract / A dead guard is reported as an environment failure
    def "a guard dead after a #status answer to the #operation is an environment failure"() {
        given:
        def executor = guarded()
        environment.probeGuard() >>> [
            null,
            {
                throw new IllegalStateException('guard exited')
            }
        ]
        delegate./start|poll/(*_) >> answer

        when:
        def result = call(executor, request)

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.ENVIRONMENT

        where:
        [
            status,
            answer,
            operation,
            call
        ] << [
            [
                ['completed', completed()],
                [
                    'failed/quality',
                    failed(FailureClass.QUALITY)
                ],
                [
                    'failed/infrastructure',
                    failed(FailureClass.INFRASTRUCTURE)
                ],
            ],
            operations(),
        ].combinations().collect { it[0] + it[1] }
    }

    // Scenario: executor/wire-contract / A discarded pending answer is reported as no result
    def "a guard dead after a pending answer to the #operation is no result, the run not repeated"() {
        given:
        def executor = guarded()
        environment.probeGuard() >>> [
            null,
            {
                throw new IllegalStateException('guard exited')
            }
        ]
        delegate./start|poll/(*_) >> new ExecutorResult(
                Status.PENDING, null, new PendingKey('run-1'), null, null, Usage.absent(), [])

        when:
        def result = call(executor, request)

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.NO_RESULT
        result.answer() == null

        where:
        [operation, call] << operations()
    }

    private static List<List<Object>> operations() {
        [
            [
                'start',
                { GuardedExecutor e, ExecutorRequest r -> e.start(r) }
            ],
            [
                'poll',
                { GuardedExecutor e, ExecutorRequest r ->
                    e.poll(r, new PendingKey('k-1'))
                }
            ],
        ]
    }

    private static ExecutorResult completed() {
        new ExecutorResult(Status.COMPLETED, null, null, null,
                JsonNodeFactory.instance.objectNode().put('kind', 'verdict'), Usage.absent(), [])
    }

    private static ExecutorResult failed(FailureClass failureClass) {
        new ExecutorResult(Status.FAILED, failureClass, null, null, null, Usage.absent(), [])
    }
}
