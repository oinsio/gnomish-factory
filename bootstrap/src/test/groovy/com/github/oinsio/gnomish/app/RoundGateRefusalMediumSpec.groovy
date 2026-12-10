package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.condition.ConditionWiring
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files

/**
 * A round the round gate refuses leaves the task's media untouched (FR8, NFR-C1 of
 * add-subscription-limit-gate; design D7, D18, and the premise of D19's alternative zero, "nothing is
 * lost on the branch"): the gate is asked before the stage's executor is started, so no round is
 * opened — on the host no commit, in a box not even the unverified snapshot a held round leaves (D14)
 * — and the next pickup finds the branch, its register, origin and the state file where they were.
 * The engine runs through the production owners of {@link ProviderHoldResumeSpecBase}, on a real bare
 * origin, with the production refusing gate ({@link ConditionWiring#refusing}) over an in-memory
 * tracker that holds one all-model condition of the stage's program {@code acme}.
 */
class RoundGateRefusalMediumSpec extends ProviderHoldResumeSpecBase {

    final InMemoryTracker tracker = new InMemoryTracker()

    @Override
    protected RoundGate roundGate(PipelineDefinition definition) {
        ConditionWiring.refusing(tracker, ProviderAccounts.graded([:], definition), new VirtualClock()).gateFor(definition)
    }

    // FR8, D19 (alternative zero's premise): a refused round moves nothing on either medium
    def "FR8: a round the gate refuses starts no executor and leaves the branch, its register, origin and the state file untouched (#mode)"() {
        given: 'an all-model condition on the stage program, with no reset time'
        tracker.recordCondition(null, new ConditionRecord(new ConditionKey('acme', ProviderAccounts.DEFAULT_ACCOUNT), 'quota',
                ModelScope.ALL, null, 0, 'factory-b', new VirtualClock().instant()), new ConditionText('provider hold', 'close to end it'))
        def frozen = branch()
        def state = stateFile()

        when:
        def refused = held(mode, 'box-a', null)

        then: 'the refusal is the condition\'s, and the program was never started'
        refused.byCondition()
        !Files.exists(StandIn.beside(link, 'heads'))

        and: 'no commit on the branch, the register where it was, origin unmoved, the state file unchanged'
        branch() == frozen
        subjectsSince(created).isEmpty()
        stateFile() == state

        where:
        mode << ['host', 'container']
    }
}
