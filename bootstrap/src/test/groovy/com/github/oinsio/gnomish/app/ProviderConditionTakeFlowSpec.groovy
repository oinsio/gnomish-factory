package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.time.Instant

/**
 * What {@code take} does with condition tasks beyond the round gate's identity spec ({@link
 * RoundGateFlowSpec}), over the same fixture ({@link RoundGateFlowSpecBase}): an explicit {@code take
 * <ref>} whose round meets a quota hold records it into the open condition as any other run would
 * (FR13 of add-subscription-limit-gate); a {@code take <ref>} naming a condition task finds no task
 * (FR15); and a condition's text never reaches the prompt of a round that starts after it was
 * closed (NFR-S1).
 */
class ProviderConditionTakeFlowSpec extends RoundGateFlowSpecBase implements StdoutCaptureFixture {

    /**
     * The reset instant the fake agent's {@code quota-all-models} scenario reports: the {@code
     * resetsAt} of its rejected {@code rate_limit_event} ({@code scenarios/quota-all-models/stdout.jsonl}).
     */
    private static final Instant QUOTA_RESETS_AT = Instant.ofEpochSecond(1796990400)

    private static final String SENTINEL = 'CONDITION-SENTINEL-7f3a'

    // Scenario: tracker/tracker-take / Explicit take that meets the hold records it
    def "FR13: an explicit take whose round meets a quota hold records it into the open condition (#when) and exits 17"() {
        given: 'a condition on every model, and the agent answering with the five-hour hold'
        def open = conditionOn(ModelScope.ALL, resetsAt)
        playing('quota-all-models')

        when:
        def exit = take(REF.id())

        then: 'the round ran and met the hold'
        exit == 17
        launched().size() == 1

        and: 'the one open condition is the same task, carrying the new reset instant'
        tracker.listConditions()*.ref() == [open]
        def record = tracker.listConditions().first().reading().record()
        record.identity() == new ConditionIdentity(KEY, ModelScope.ALL)
        record.resetsAt() == QUOTA_RESETS_AT
        record.strikes() == strikes

        where:
        when | resetsAt || strikes
        'in force' | TakeCommands.START.plusSeconds(3600) || 0
        'due' | TakeCommands.START.minusSeconds(120) || 1
    }

    // Scenario: tracker/tracker-take / Explicit take naming a condition task refuses
    def "FR15: an explicit take naming a condition task exits 15, reporting that the reference is no task"() {
        given:
        def condition = conditionOn(ModelScope.ALL)

        when: 'the operator console and the factory\'s log are both watched'
        int exit = -1
        def logs = LogCaptureSupport.attach('com.github.oinsio.gnomish', Level.INFO)
        String console
        try {
            console = captureStdout {
                exit = take(condition.id())
            }
        } finally {
            logs.detach()
        }
        def reported = ([console] + logs.list*.formattedMessage).join('\n')

        then: 'nothing was claimed or launched'
        exit == 15
        launched().isEmpty()
        tracker.listConditions()*.ref() == [condition]
        tracker.listReady(10)*.ref() == [REF]

        and: 'the run reports that the reference names no task'
        reported.contains("Task ${condition.id()} is closed or does not exist.")
    }

    // Scenario: lifecycle/provider-conditions / A condition's text never reaches a prompt
    def "NFR-S1: a round that starts after a condition was closed carries none of the condition task's text in its prompt"() {
        given: 'a condition on the stage\'s model whose title, body and writer carry a sentinel, held the task, then a human closed it'
        def condition = tracker.recordCondition(null,
                new ConditionRecord(KEY, 'quota', new ModelScope(['main']), TakeCommands.START.plusSeconds(3600), 0,
                "factory-${SENTINEL}", TakeCommands.START.minusSeconds(7200)),
                new ConditionText("hold ${SENTINEL} title", "close ${SENTINEL} body"))
        assert take() == 17
        returnedByTheReaper()
        tracker.closeCondition(condition)

        and: 'the agent records every round\'s prompt'
        def prompts = Files.createDirectories(tempDir.resolve('prompts')).resolve('plain-round.log')
        factoryProperties = new FactoryProperties('factory-01', FakeAgentSupport.binaryCapturingStdin('plain-round', prompts), null, null)

        when:
        def exit = take()

        then: 'the round ran with the stage\'s instructions in its prompt, and no part of the condition\'s text'
        exit != 17
        def recorded = Files.readString(prompts)
        recorded.contains('build it')
        !recorded.contains(SENTINEL)
    }
}
