package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * What a stage a signal sent the task to is told about it, read where the stage reads it: the
 * instructions of the requests a {@code program} executor received, on both media over a real origin
 * (FR12, design D13 as amended, D16 of add-signal-transitions). The rounds are the engine's over the
 * run's own ports.
 */
abstract class EntryReasonFlowSpecBase extends ProviderHoldResumeSpecBase {

    protected static final String HEADING = '=== Why this stage runs ===\n'
    protected static final List<String> MEDIA = ['host', 'container']

    /** The main line of the feature's law. */
    protected List<StageDefinition> stages

    protected static StageDefinition stage(String name, List<TransitionRule> rules = [], DecisionsSection decisions = null, List checks = []) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'),
        'instructions.md', checks, new AutonomyLimits(2), AdvancementMode.AUTO, false, decisions, rules, Optional.empty())
    }

    protected static Decision said(String stage, String body, DecisionScope scope, Signal signal = null) {
        new Decision(body, stage, 'someone', null, null, scope, null, Optional.ofNullable(signal))
    }

    protected void applied(String medium, RunCommand command) {
        assert landed(medium, command) instanceof RunChange.Applied
    }

    protected void parked(String medium) {
        applied(medium, new RunCommand.End(new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(2)), TrackerWrite.NONE))
    }

    /** The briefing of every round the program was started for, in order. */
    protected List<String> briefings() {
        StandIn.beside(link, 'requests').toFile().readLines().findAll {
            !it.isBlank()
        }.collect {
            new ObjectMapper().readTree(it).at('/roleInputs/instructions').asText()
        }
    }

    /** The entry section of every briefing, from its heading to the next section's; empty where a briefing has none. */
    protected List<String> sections() {
        briefings().collect {
            int from = it.indexOf(HEADING)
            from < 0 ? '' : it.substring(from, it.indexOf('\n=== ', from + 1) + 1)
        }
    }

    @Override
    protected PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(2), stages, null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }
}
