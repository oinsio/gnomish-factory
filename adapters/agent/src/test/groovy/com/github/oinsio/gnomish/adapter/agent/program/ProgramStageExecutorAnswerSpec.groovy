package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.agent.TerminalClose
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.executorcontract.AnswerReading
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR17, NFR-R3 of add-subscription-limit-gate (design D13): the round's one close puts the decision
 * request a completed result asks at the round's answer path, through its one writer, before the round
 * closes — on a start and on a terminal poll alike, restated without the continuation key. A round that
 * goes pending, a discarded round, a result with no answer or another answer, and a result that did not
 * complete write nothing; a refused write discards the round and is its {@code failed/infrastructure}.
 */
class ProgramStageExecutorAnswerSpec extends Specification {

    static final String ANSWER_PATH = '.gnomish-task/answers/build-0-tok.json'
    static final PendingKey KEY = new PendingKey('job-42')
    static final ObjectMapper JSON = new ObjectMapper()

    @TempDir
    Path workspace

    def executor = Mock(Executor)

    def environment = Mock(TaskExecutionEnvironment) {
        readDenials() >> []
    }

    def round = Mock(RoundEnvironmentSource.Round) {
        environment() >> environment
        answerFilePath() >> Path.of(ANSWER_PATH)
    }

    def rounds = Stub(RoundEnvironmentSource) {
        openRound(_) >> round
        continueRound(_) >> round
    }

    private ProgramStageExecutor stageExecutor() {
        new ProgramStageExecutor(new RoundExecutorFactory() {
                    @Override
                    String name() {
                        'remote'
                    }

                    @Override
                    ExecutorRequest request(StageExecutor.Request stageRound) {
                        ProgramFixtures.request()
                    }

                    @Override
                    Executor executor(TaskExecutionEnvironment boundTo) {
                        executor
                    }
                }, rounds)
    }

    private static ExecutorResult result(Status status, String answer) {
        new ExecutorResult(status, status == Status.FAILED ? FailureClass.QUALITY : null, null, null,
                answer == null ? null : JSON.readTree(answer), Usage.absent(), [])
    }

    static final String ASKED = '{"kind":"decision-request","question":"Which build tool?","options":["gradle","maven"],"continuationKey":"session-9"}'

    /** The document written, read back through the contract's one answer read. */
    private static Answer.DecisionRequest readBack(byte[] written) {
        def reading = Answer.read(JSON.readTree(new String(written, StandardCharsets.UTF_8)), { String text ->
            UntrustedText.agent(text)
        })
        (reading as AnswerReading.Parsed).answer() as Answer.DecisionRequest
    }

    // FR17, D13: a start that asks writes its request at the answer path, then closes verifiable
    def "FR17: a completed start whose answer is a decision request puts it at the answer path before the close"() {
        given:
        byte[] written

        when:
        def outcome = stageExecutor().execute(ProgramFixtures.round(workspace))

        then:
        1 * executor.start(_) >> result(Status.COMPLETED, ASKED)

        then: 'the request is written first, restated without its continuation key'
        1 * environment.putFile(ANSWER_PATH, _) >> { String path, byte[] content ->
            written = content
        }

        then:
        1 * round.closeRound(TerminalClose.VERIFIABLE)
        0 * round.discard()
        outcome.status() instanceof ExecutionResult.Completed
        with(readBack(written)) {
            question() == UntrustedText.agent('Which build tool?')
            options() == [
                UntrustedText.agent('gradle'),
                UntrustedText.agent('maven')
            ]
            continuationKey() == null
        }
    }

    // FR17, D13: the terminal poll of a pending round writes as the start does
    def "FR17: a terminal poll whose answer is a decision request puts it at the answer path before the close"() {
        when:
        stageExecutor().poll(ProgramFixtures.round(workspace), new PendingTurn(KEY, PendingTurn.Origin.ISSUED))

        then:
        1 * executor.poll(_, KEY) >> result(Status.COMPLETED, ASKED)

        then:
        1 * environment.putFile(ANSWER_PATH, {
            readBack(it).question() == UntrustedText.agent('Which build tool?')
        })

        then:
        1 * round.closeRound(TerminalClose.VERIFIABLE)
    }

    // FR5, NFR-R1 of add-signal-transitions: a pickup of the verifiable snapshot must find the signal
    def "FR5: a completed start whose answer is a signal puts it at the answer path before the close"() {
        given:
        byte[] written
        def signal = '{"kind":"signal","name":"needs-revision","findings":{"version":"2.1.0","runs":[{"tool":{"driver":{"name":"lint"}},"results":[{"level":"error","message":{"text":"no test"}}]}]}}'

        when:
        stageExecutor().execute(ProgramFixtures.round(workspace))

        then:
        1 * executor.start(_) >> result(Status.COMPLETED, signal)

        then:
        1 * environment.putFile(ANSWER_PATH, _) >> { String path, byte[] content ->
            written = content
        }

        then:
        1 * round.closeRound(TerminalClose.VERIFIABLE)
        def read = { String text ->
            Answer.read(JSON.readTree(text), { String t ->
                UntrustedText.agent(t)
            })
        }
        read(new String(written, StandardCharsets.UTF_8)) == read(signal)
    }

    // FR17, D13: only a completed result that asks or signals writes the file
    def "FR17: #shape writes no answer file"() {
        when:
        stageExecutor().execute(ProgramFixtures.round(workspace))

        then:
        1 * executor.start(_) >> answered
        0 * environment.putFile(*_)
        1 * round.closeRound(close)

        where:
        shape | answered || close
        'a completed result with no answer' | result(Status.COMPLETED, null) || TerminalClose.VERIFIABLE
        'a completed result with another answer' | result(Status.COMPLETED, '{"kind":"select","chosen":"gradle"}') || TerminalClose.UNVERIFIABLE
        'a blank signal' | result(Status.COMPLETED, '{"kind":"signal","name":""}') || TerminalClose.UNVERIFIABLE
        'a malformed decision request' | result(Status.COMPLETED, '{"kind":"decision-request","question":"Q?","options":["one"]}') || TerminalClose.UNVERIFIABLE
        'a failed result carrying a request' | result(Status.FAILED, ASKED) || TerminalClose.UNVERIFIABLE
    }

    // FR17, D13: a round that goes pending is not closed, and writes nothing
    def "FR17: a start that goes pending writes no answer file"() {
        when:
        stageExecutor().execute(ProgramFixtures.round(workspace))

        then:
        1 * executor.start(_) >> new ExecutorResult(Status.PENDING, null, KEY, null, JSON.readTree(ASKED), Usage.absent(), [])
        0 * environment.putFile(*_)
        1 * round.goPending()
        0 * round.closeRound(_)
    }

    // FR17, D13: a round whose guard died is discarded, never closed, and writes nothing
    def "FR17: a discarded round writes no answer file"() {
        when:
        stageExecutor().execute(ProgramFixtures.round(workspace))

        then:
        _ * environment.probeGuard() >> {
            throw new IllegalStateException('guard down')
        }
        _ * executor.start(_) >> result(Status.COMPLETED, ASKED)
        0 * environment.putFile(*_)
        1 * round.discard()
        0 * round.closeRound(_)
    }

    // FR17, D13: a write the environment refuses throws before the close: the round is discarded
    //     and is its failed/infrastructure, never a verifiable close without its question
    def "FR17: a refused write discards the round as its failed/infrastructure"() {
        when:
        def outcome = stageExecutor().execute(ProgramFixtures.round(workspace))

        then:
        1 * executor.start(_) >> result(Status.COMPLETED, ASKED)
        1 * environment.putFile(ANSWER_PATH, _) >> {
            throw new IllegalStateException('the box refused the write')
        }
        0 * round.closeRound(_)
        1 * round.discard()
        def failed = outcome.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().contains('the box refused the write')
    }
}
