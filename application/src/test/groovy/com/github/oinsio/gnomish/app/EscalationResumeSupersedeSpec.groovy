package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.console.DialogConsole
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * The {@code run} path's {@code --decision} is a human's reply like the tracker's (design D8, second
 * amendment of 2026-12-07, of add-decision-arbiter): {@link EscalationResume} hands the builder the
 * decisions the resumed context records, so a {@code Supersedes: #<n>} line naming one of them
 * overrules it, and a line naming none is recorded overruling none with the one WARN the {@code
 * take} path raises, naming the task and the number.
 *
 * <p>FR8, FR9 of add-decision-arbiter.
 */
class EscalationResumeSupersedeSpec extends Specification {

    private static final Instant NOW = Instant.parse('2026-12-07T10:00:00Z')
    private static final TaskContext THREE_RECORDED = new TaskContext('manual-3', UntrustedText.tracker('title'),
    UntrustedText.tracker('body'), (1..3).collect {
        new Decision("decision ${it}", 'build', 'claude@built-in', NOW, DecisionScope.TASK)
    })
    private static final TaskOutcome.Escalated ESCALATED = new TaskOutcome.Escalated(
    StartStates.at('build'), THREE_RECORDED, new EscalationReport.AttemptsExhausted(3))

    private EscalationResume resume = new EscalationResume(new DialogConsole(new ScriptedConsoleIO()),
    Clock.fixed(NOW, ZoneOffset.UTC), new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-3'))

    def "an operator's --decision opening with a line naming #n over three records supersedes #supersedes, #warnings WARN"() {
        given:
        def decision = "Supersedes: #${n}\nPatch it after all."
        RunnerOutcomeLoop.Resumption resumption = null

        when:
        def logs = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            resumption = resume.resume(RunRepositoryDouble.escalated(ESCALATED), ESCALATED, decision, RuleFreeLaw.DEFINITION)
        }

        then: 'the decision is appended after the three, its body the whole --decision'
        resumption.context().decisions().size() == 4
        resumption.context().decisions().last().body() == decision
        resumption.context().decisions().last().author() == 'operator'
        resumption.context().decisions().last().supersedes() == supersedes

        and: 'a line naming no earlier record is one WARN naming the task and the line'
        logs.size() == warnings
        logs.every {
            it.formattedMessage.startsWith(OperatorEvent.SUPERSEDE_LINE_MISTYPED.head()) &&
            it.argumentArray.toList() == [
                'manual-3',
                "Supersedes: #${n}".toString()
            ]
        }

        where:
        n || supersedes | warnings
        2 || 2 | 0
        7 || null | 1
    }
}
