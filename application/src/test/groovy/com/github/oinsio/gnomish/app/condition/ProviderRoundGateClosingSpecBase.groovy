package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.TEXT
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import spock.lang.Specification

/**
 * The fixture of the closing specs of {@link ProviderRoundGate} (design D18 of
 * add-subscription-limit-gate): the in-memory tracker's real listing and close, the virtual clock at
 * {@link ConditionFixtures#NOW}, the two gates over the fixtures' law, and round ends that prove the
 * provider answers.
 */
abstract class ProviderRoundGateClosingSpecBase extends Specification {


    static final StageDefinition.Executor FABLE = new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fable-5', [:])
    static final StageDefinition.Executor OPUS = new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-opus-5-5', [:])
    static final GatedRound UNCONFIGURED = new GatedRound.Consult('claude',
    new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'))
    static final ExecutorUsage REPORTED = new ExecutorUsage(null, [], ['claude-fable-5': new ModelUsage(new TokenUsage(1, 1, 0, 0), null)])
    static final ToolTrace TRACE = new ToolTrace(new AttemptKey('T', 'build', 0), [])

    protected InMemoryTracker tracker = new InMemoryTracker()
    protected final VirtualClock clock = new VirtualClock(NOW)

    protected ProviderRoundGate refusing() {
        ProviderRoundGate.refusing(new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), clock), law().executors())
    }

    protected ProviderRoundGate admittingAll() {
        ProviderRoundGate.admittingAll(new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), clock), law().executors())
    }

    protected ConditionRef recorded(ConditionRecord record) {
        tracker.recordCondition(null, record, TEXT)
    }

    /** A condition record of claude under team-a whose time came a margin and a second ago. */
    protected static ConditionRecord due(ModelScope scope = ModelScope.ALL) {
        record(scope: scope, resetsAt: NOW.minusSeconds(61))
    }

    protected static RoundEnd completed(ExecutorUsage usage = REPORTED) {
        new RoundEnd.Executed(ExecutionResult.completed(usage, TRACE, []))
    }

    /** Admits {@code round} through {@code gate} and tells it {@code end}. */
    protected static void run(ProviderRoundGate gate, GatedRound round, RoundEnd end) {
        gate.told(gate.admit(round), end)
    }
}
