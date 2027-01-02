package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.app.PendingRoundKills.Kill
import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * FR17, NFR-R3 of add-subscription-limit-gate (design D13, task 4.3a): the round's one close puts the
 * decision request a scripted {@code transform} program stated in its result at the round's answer path
 * before the round closes verifiable. On a real bare origin, through the production owners a run
 * assembles ({@link PendingRoundResumeSpecBase}), each instance dying at the round's record (K5): in a
 * daemon-free box the registered snapshot carries the verifiable subject and the request, and the
 * pickup raises the live round's question from it with no second run of the program; a round with no
 * question leaves no file there. On the host the round's answer path is the same path in the worktree
 * (design D22 of add-signal-transitions), but a round that asked takes no snapshot there: a kill before
 * its round commit leaves the file uncommitted, and the pickup salvages it and runs the asking round
 * again under a token of its own (D13, "no branch is taken on the mode").
 */
class ProgramRoundAnswerFileSpec extends PendingRoundResumeSpecBase {

    /** Every result the engine's stage port returned, live and resumed, in order. */
    List<ExecutionResult> returned = []

    static String asked() {
        StandIn.data('executor-result#decision').trim()
    }

    /** A kill at the round's record (K5), the stage port's results recorded on the way. */
    private Kill atRecord() {
        new Kill(port: { StageExecutor port ->
            watched(port)
        }, persistence: PendingRoundKills.atClose().persistence)
    }

    private StageExecutor watched(StageExecutor port) {
        [execute: { StageExecutor.Request request ->
                def result = port.execute(request)
                returned << result
                result
            },
            poll: { StageExecutor.Request request, PendingTurn turn ->
                port.poll(request, turn)
            }] as StageExecutor
    }

    /** The first instance, which dies at the round's record: the run ends aborted, its record never landed. */
    private void killedAtRecord(String mode) {
        assert instance(mode, new RecordingEventListener(), null, 'box-a', atRecord()) instanceof TaskOutcome.Aborted
    }

    private String answerPath(RoundToken token) {
        EnvelopePaths.answerFile(new AttemptKey(TASK, 'build', 0), token).relative()
    }

    // Scenario: git/git-task-persistence / A request stated in a result reaches the snapshot
    def "FR17: a program round that asks closes on a registered snapshot whose tree holds its request (container)"() {
        given:
        script([asked()])

        when:
        killedAtRecord('container')
        def pending = recognise('container')

        then: 'the register names the verifiable snapshot of round 0'
        pending.close() == RoundClose.VERIFIABLE
        gitOutput(clone, 'rev-parse', REGISTER) == pending.attemptCommit()
        gitOutput(clone, 'log', '-1', '--format=%s', REGISTER) == RoundSubject.snapshot('build', 0, pending.token())

        and: 'its tree holds the request the result stated, at the round\'s answer path'
        def request = (pending.answer() as AnswerFileReading.Answered).answer() as Answer.DecisionRequest
        request.question() == (returned[0].answer() as ExecutionResult.DecisionRequest).question()
        request.options() == (returned[0].answer() as ExecutionResult.DecisionRequest).options()
        gitOutput(clone, 'ls-tree', '--name-only', '-r', REGISTER).readLines().contains(answerPath(pending.token()))
    }

    // Scenario: git/git-task-persistence / A program round's question survives a kill before its record
    def "FR17: the pickup after a kill before the record raises the live question and runs no program (container)"() {
        given:
        script([asked(), asked()])
        killedAtRecord('container')
        def live = returned[0].answer() as ExecutionResult.DecisionRequest

        when: 'another instance picks the round up from the register'
        def pending = recognise('container')
        instance('container', new RecordingEventListener(), pending, 'box-b', new Kill(port: { StageExecutor port ->
            watched(port)
        }))

        then: 'the program ran once, for the live round only'
        requests() == ['start -']

        and: 'the resumed round raises the question and options the live round raised'
        def resumed = returned[1].answer() as ExecutionResult.DecisionRequest
        resumed.question() == live.question()
        resumed.options() == live.options()
        live.question().contains('Which build tool?')
    }

    // Scenario: git/git-task-persistence / A round with no question leaves no answer file
    def "FR17: a program round with no answer leaves no file at the round's answer path (container)"() {
        given:
        script([completedAnswer()])

        when:
        killedAtRecord('container')
        def pending = recognise('container')

        then:
        pending.close() == RoundClose.VERIFIABLE
        pending.answer() instanceof AnswerFileReading.Absent
        !gitOutput(clone, 'ls-tree', '--name-only', '-r', REGISTER).readLines().contains(answerPath(pending.token()))
    }

    // FR17, D13; design D22 of add-signal-transitions: on the host an asking round registers no snapshot,
    //     so its answer file is no answer of a later round, and the asking round is run again
    def "FR17: on the host a program round that asks takes no snapshot, and the pickup runs it again under a new token"() {
        given:
        script([asked(), asked()])

        when:
        killedAtRecord('host')
        def live = returned[0].answer() as ExecutionResult.DecisionRequest

        then: 'the live round raised its question; nothing at the register names an interrupted verification'
        live.question().contains('Which build tool?')
        gitOutput(clone, 'rev-parse', REGISTER) == created
        hostWorkingCopy().resolve(answerPath(RoundToken.of(created))).toFile().exists()
        recognise('host') == null

        and: 'what the pickup salvaged moved the tip, so the old file is named by a token no later round opens on'
        gitOutput(clone, 'rev-parse', REGISTER) != created
        gitOutput(clone, 'ls-tree', '--name-only', '-r', REGISTER).readLines().contains(answerPath(RoundToken.of(created)))

        when: 'the pickup'
        instance('host', new RecordingEventListener(), recognise('host'), 'box-b', new Kill(port: { StageExecutor port ->
            watched(port)
        }))

        then: 'the asking round runs again and raises the same question'
        requests() == ['start -'] * 2
        (returned[1].answer() as ExecutionResult.DecisionRequest).question() == live.question()
    }
}
