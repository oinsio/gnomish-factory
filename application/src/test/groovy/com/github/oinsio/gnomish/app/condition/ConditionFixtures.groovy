package com.github.oinsio.gnomish.app.condition

import com.github.oinsio.gnomish.app.ProviderAccounts
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import java.time.Instant

/**
 * The shared values of the provider-condition specs: a law whose one stage runs the agent ({@code
 * claude}) and which declares the program executor {@code acme}, the factory's accounts graded
 * against it, and condition records of a key.
 */
final class ConditionFixtures {

    /** The moment every spec's virtual clock starts at. */
    static final Instant NOW = Instant.parse('2026-12-09T12:00:00Z')

    static final ConditionText TEXT = new ConditionText('provider hold', 'held')

    private ConditionFixtures() {
    }

    /** A law with one agent stage and the declared program {@code acme}. */
    static PipelineDefinition law() {
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, ['/opt/acme'], [:], [], [])
        ])
    }

    /** The factory's accounts: {@code claude} under {@code team-a} unless the operator named another. */
    static ProviderAccounts accounts(Map<String, String> configured = [claude: 'team-a']) {
        ProviderAccounts.graded(configured, law())
    }

    static ConditionRecord record(Map fields = [:]) {
        new ConditionRecord(
                new ConditionKey(fields.executor as String ?: 'claude', fields.account as String ?: 'team-a'),
                fields.reason as String ?: 'quota',
                fields.containsKey('scope') ? fields.scope as ModelScope : ModelScope.ALL,
                fields.containsKey('resetsAt') ? fields.resetsAt as Instant : NOW.plusSeconds(3600),
                fields.strikes as Integer ?: 0,
                'instance-1',
                fields.recordedAt as Instant ?: NOW)
    }
}
