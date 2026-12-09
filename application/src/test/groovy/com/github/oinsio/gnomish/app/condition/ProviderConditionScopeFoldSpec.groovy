package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import spock.lang.Specification

/**
 * {@link ProviderConditions}' fold over the scopes of one key (FR5, FR11, NFR-R2 of
 * add-subscription-limit-gate, design D20 "One limit, one condition"): the condition tasks of one
 * executor and account fold by model scope, each scope its own condition with its own reset instant
 * and strikes, and no scope absorbs another.
 */
class ProviderConditionScopeFoldSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'team-a')
    private static final ConditionIdentity ALL = new ConditionIdentity(KEY, ModelScope.ALL)

    private static ConditionTask task(String id, Map fields = [:]) {
        new ConditionTask(new ConditionRef(id), new ConditionReading.Written(record(fields)), false)
    }

    private ProviderConditionView listed(List<ConditionTask> tasks) {
        def tracker = Stub(ConditionTracker) {
            listConditions() >> tasks
        }
        new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), new VirtualClock(NOW)).read()
    }

    // D20: one limit, one condition — tasks of one key fold by scope, and no scope absorbs another
    def "D20: condition tasks of one key with different scopes are different conditions"() {
        when:
        def view = listed([
            task('1', [scope: new ModelScope(['fable'])]),
            task('2', [resetsAt: NOW.plusSeconds(600)]),
            task('3', [scope: new ModelScope(['fable']), strikes: 2]),
            task('4', [scope: new ModelScope(['opus', 'fable'])]),
        ])
        def fable = new ConditionIdentity(KEY, new ModelScope(['fable']))

        then: 'the all-model task keeps its own time, the fable tasks fold together with their strikes'
        view.open(KEY)*.identity() == [
            fable,
            ALL,
            new ConditionIdentity(KEY, new ModelScope(['opus', 'fable']))
        ]
        view.open(fable).get().refs()*.id() == ['1', '3']
        view.open(fable).get().strikes() == 2
        view.open(ALL).get().refs()*.id() == ['2']
        view.open(ALL).get().resetsAt() == NOW.plusSeconds(600)
        view.open(ALL).get().strikes() == 0
        view.inForce().size() == 3
    }
}
