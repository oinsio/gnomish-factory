package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import spock.lang.Specification

/**
 * The fold's one reading of a recorded condition's reason (design D10 of add-subscription-limit-gate,
 * NFR-S1): the token is read into the contract's vocabulary once, {@code credit} as a credit hold and
 * every other token — a reason of the vocabulary that is no hold, or one this version does not know —
 * as a quota hold, and every reader of the fold, the round gate's refusal among them, names that one
 * reason. A condition only holds, so an unknown token still holds.
 */
class ConditionReasonReadingSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'team-a')

    private final VirtualClock clock = new VirtualClock(NOW)

    private ProviderConditions conditions(List<ConditionTask> tasks) {
        new ProviderConditions(Stub(ConditionTracker) {
            listConditions() >> tasks
        }, accounts(), DeclaredExecutors.of(law()), clock)
    }

    private ProviderConditionView listed(List<ConditionTask> tasks) {
        conditions(tasks).read()
    }

    private static ConditionTask task(String id, Map fields = [:]) {
        new ConditionTask(new ConditionRef(id), new ConditionReading.Written(record(fields)), false)
    }

    // D10, NFR-S1: the fold reads a record's reason token once; only a hold reason keeps its name
    def "D10: a record naming the reason token '#token' folds to the reason #reason"() {
        expect:
        listed([task('1', [reason: token])]).open(KEY).first().reason() == reason

        where:
        token << ['quota', 'credit'] + InfrastructureReason.values().findAll {
            !(it in [
                InfrastructureReason.QUOTA,
                InfrastructureReason.CREDIT
            ])
        }*.wire() + ['overdraft']
        reason = token == 'credit' ? InfrastructureReason.CREDIT : InfrastructureReason.QUOTA
    }

    // Scenario: lifecycle/provider-conditions / A reason this version does not know still holds
    def "NFR-S1: a condition whose record names an unknown reason holds, and the refusal's line names a quota hold"() {
        given:
        def unknown = [
            task('1', [reason: 'overdraft', resetsAt: NOW.plusSeconds(600)])
        ]

        expect: 'it is in force, read as a quota hold'
        listed(unknown).inForce()*.reason() == [InfrastructureReason.QUOTA]

        when: 'a round it covers asks'
        ProviderRoundGate.refusing(conditions(unknown), law().executors())
                .admit(new GatedRound.Stage('claude', new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:])))

        then: 'the round is held, and the line names a quota hold'
        def refused = thrown(ProviderHoldRefusal)
        refused.reason() == InfrastructureReason.QUOTA
        refused.message.contains('provider hold (quota)')
        !refused.message.contains('overdraft')
    }
}
