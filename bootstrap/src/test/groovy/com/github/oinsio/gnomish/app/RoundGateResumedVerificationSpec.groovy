package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.condition.ConditionWiring
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import java.time.Instant

/**
 * The resumed-verification half of the identity spec of the round port (FR8, NFR-C1 of
 * add-subscription-limit-gate, design D19; the single-owner row "The round port: gate and closer"; the
 * take-level half is {@link RoundGateFlowSpec}): a stage request the stage chain answers from the record
 * asks the gate nothing. The engine runs on the run's real assembly ({@link ProviderHoldResumeSpecBase}:
 * the engine's port {@code CheckRoundRoute} over the resume decorator, directly over the dispatch in a
 * box and over the host snapshot step on the git-mode host), on a real bare origin, with the production
 * refusing gate ({@link ConditionWiring#refusing}) over an in-memory tracker.
 *
 * <p>The interrupted verification is the one a held judge leaves: the stage's round completed, its judge
 * (the {@code claude} entry) met a quota hold, and the pickup recognises the round's snapshot. Then a
 * condition covering every model of the stage's program {@code acme} comes into force. A run that the
 * gate refuses ends on {@link com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal#byCondition},
 * the one refusal a take's failure dispatch marks the task as held for ({@code ClaimOutageRelease}); a
 * run that completes marks nothing.
 */
class RoundGateResumedVerificationSpec extends ProviderHoldResumeSpecBase {

    final InMemoryTracker tracker = new InMemoryTracker()

    @Override
    protected RoundGate roundGate(PipelineDefinition definition) {
        ConditionWiring.refusing(tracker, ProviderAccounts.graded([:], definition), new VirtualClock()).gateFor(definition)
    }

    /** A first instance whose round completes and whose judge is held: the verification it leaves interrupted. */
    private void interruptedVerification(String mode) {
        judge = JudgeChecks.agent('criteria.md', FakeAgentSupport.JUDGE_MODEL)
        script([completedAnswer()])
        assert !held(mode, 'box-a', null).byCondition()
        assert stateAt(REGISTER).attempts().isEmpty()
    }

    /**
     * An all-model condition on the stage's program and the factory's account: with no reset time by
     * default, so it holds until closed; or with one, an hour before the gate's clock, so its time has come.
     */
    private void conditionOnTheStage(Instant resetsAt = null) {
        tracker.recordCondition(null, new ConditionRecord(new ConditionKey('acme', ProviderAccounts.DEFAULT_ACCOUNT), 'quota',
                ModelScope.ALL, resetsAt, 0, 'factory-b', new VirtualClock().instant()), new ConditionText('provider hold', 'close to end it'))
    }

    // Scenario: pipeline/stage-engine / A resumed verification runs under a condition
    def "FR8, D19: under a condition on the stage's model an interrupted verification is resumed and verified, with no executor started (#mode)"() {
        given: 'the interrupted verification, and a condition covering the stage\'s model'
        interruptedVerification(mode)
        def pending = recognise(mode)
        conditionOnTheStage()
        def conditions = tracker.listConditions()
        scenario = FakeAgentSupport.JUDGE_SCENARIO

        when: 'the pickup under the condition'
        def outcome = instance(mode, new RecordingEventListener(), pending, 'box-b')

        then: 'the run is not refused, so the task is not marked as held, and the program was asked nothing more'
        pending != null
        outcome instanceof TaskOutcome.Completed
        requests() == ['start -']

        and: 'the round was verified on the snapshot as round 0, no attempt burned, and the condition is untouched'
        with(stateAt(REGISTER)) {
            attempts()*.round() == [0]
            attempts()*.result() == [AttemptRecord.Result.PASSED]
            attemptsUsed() == 0
        }
        tracker.listConditions() == conditions

        where:
        mode << ['host', 'container']
    }

    // Scenario: lifecycle/provider-conditions / A resumed verification closes nothing
    def "FR10, D19: a resumed verification of a stage a due condition covers starts no executor and closes nothing (#mode)"() {
        given: 'the interrupted verification, and a condition on the stage\'s model whose time has come'
        interruptedVerification(mode)
        def pending = recognise(mode)
        conditionOnTheStage(new VirtualClock().instant().minusSeconds(3600))
        def conditions = tracker.listConditions()
        scenario = FakeAgentSupport.JUDGE_SCENARIO

        when:
        def outcome = instance(mode, new RecordingEventListener(), pending, 'box-b')

        then: 'the verification completed with the program asked nothing more, and the condition task is still open'
        outcome instanceof TaskOutcome.Completed
        requests() == ['start -']
        tracker.listConditions() == conditions
        conditions.size() == 1

        where:
        mode << ['host', 'container']
    }

    def "FR8, D19: after a failed resumed verification the stage round that follows is refused by the condition (#mode)"() {
        given: 'the interrupted verification, a condition covering the stage\'s model, and a judge that now fails'
        interruptedVerification(mode)
        def pending = recognise(mode)
        conditionOnTheStage()
        scenario = 'judge-verdict-fail-fenced'

        when:
        def refused = held(mode, 'box-b', pending)

        then: 'the resumed round is recorded as failed, and the next round ends the run on the condition, never started'
        refused.byCondition()
        stateAt(REGISTER).attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
        requests() == ['start -']

        where:
        mode << ['host', 'container']
    }
}
