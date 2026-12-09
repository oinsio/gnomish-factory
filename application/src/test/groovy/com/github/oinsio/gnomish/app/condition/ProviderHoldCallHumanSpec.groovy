package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import com.github.oinsio.gnomish.app.port.run.ProviderHold
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * The order of the third strike's writes (FR11, NFR-R1 of add-subscription-limit-gate; {@link
 * ProviderHoldRecorder}): the human is called on the listed condition task before its record is
 * written, so a kill between the two leaves a called condition, never an untold third strike; a record
 * the tracker wrote into a new condition task (design D16) calls on the new one too; a condition that
 * has already called a human is not called again.
 */
class ProviderHoldCallHumanSpec extends Specification {

    private static final ConditionRef LISTED = new ConditionRef('condition-1')
    private static final TaskRef TASK = new TaskRef('github:o/r#1')

    private final ConditionTracker tracker = Mock(ConditionTracker)
    private final VirtualClock clock = new VirtualClock(NOW.plusSeconds(7200))
    private final ProviderHoldRecorder recorder = new ProviderHoldRecorder(
    new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), clock),
    new InstanceId('factory-a', 'abc123'), new ProviderHoldTexts(new ProviderHoldLine(ZoneOffset.UTC)))

    /** A listing of one condition task of the key whose time came an hour ago. */
    private List<ConditionTask> listedDue(int strikes, boolean calledHuman) {
        [
            new ConditionTask(LISTED, new ConditionReading.Written(record(resetsAt: NOW.plusSeconds(3600), strikes: strikes)),
            calledHuman)
        ]
    }

    private static ProviderHold nextHold() {
        new ProviderHold('claude', InfrastructureReason.QUOTA, NOW.plusSeconds(20000), ModelScope.ALL)
    }

    def "FR11: the third strike calls the human on the listed condition task before its record is written"() {
        when:
        recorder.record(TASK, nextHold())

        then:
        1 * tracker.listConditions() >> listedDue(2, false)

        then: 'the call first'
        1 * tracker.callHumanOnCondition(LISTED)

        then: 'the record, three strikes, on the same condition task'
        1 * tracker.recordCondition(LISTED, { it.strikes() == 3 }, _) >> LISTED

        then: 'the marker'
        1 * tracker.markHeld(TASK, _, _)
        0 * tracker.callHumanOnCondition(_)
    }

    def "D16: a third strike the tracker wrote into a new condition task calls the human on that one too"() {
        given:
        def created = new ConditionRef('condition-2')

        when:
        recorder.record(TASK, nextHold())

        then:
        1 * tracker.listConditions() >> listedDue(2, false)
        1 * tracker.callHumanOnCondition(LISTED)
        1 * tracker.recordCondition(LISTED, _, _) >> created

        then:
        1 * tracker.callHumanOnCondition(created)
    }

    def "FR11: a condition that has already called a human is not called again"() {
        when:
        recorder.record(TASK, nextHold())

        then:
        1 * tracker.listConditions() >> listedDue(3, true)
        1 * tracker.recordCondition(LISTED, { it.strikes() == 4 }, _) >> LISTED
        0 * tracker.callHumanOnCondition(_)
    }

    def "FR11: a condition at three strikes that never called a human is called, with nothing else to write"() {
        given: 'its time has not come, and the hold met says what the record says'
        def listed = [
            new ConditionTask(LISTED, new ConditionReading.Written(record(resetsAt: NOW.plusSeconds(20000), strikes: 3)), false)
        ]

        when:
        recorder.record(TASK, nextHold())

        then:
        1 * tracker.listConditions() >> listed
        1 * tracker.callHumanOnCondition(LISTED)
        0 * tracker.recordCondition(*_)
        1 * tracker.markHeld(TASK, _, _)
    }
}
