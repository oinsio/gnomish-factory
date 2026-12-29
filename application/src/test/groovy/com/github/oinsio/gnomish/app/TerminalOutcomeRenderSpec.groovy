package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification

/**
 * FR1, FR2, FR8 of make-run-headless: the one render of a stopped task — the escalation report,
 * the checkpoint sentence and the return-path line — plus the per-kind escalation render moved
 * here from the retired resume dialog (FR9, D8 of add-manual-run; D6 of type-untrusted-text).
 */
class TerminalOutcomeRenderSpec extends Specification {

    private static final TerminalOutcomeRender.ReturnPath RETURN_PATH =
    new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-1')

    private static List<EscalationReport> allReports() {
        [
            new EscalationReport.AttemptsExhausted(3),
            new EscalationReport.DecisionNeeded(UntrustedText.agent('proceed?'), ConsultOptions.ofGnome([
                UntrustedText.agent('yes'),
                UntrustedText.agent('no')
            ])),
            new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
            UntrustedText.subprocess('timeout'), UntrustedText.subprocess('trace')),
            new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage'))),
            new EscalationReport.CannotExecute(UntrustedText.subprocess('agent crashed'), []),
            new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000')),
            // FR13 of define-executor-contract: the executor version cause names the executor and both versions
            new EscalationReport.PipelineMismatch(new MismatchCause.ExecutorVersion(
                    UntrustedText.manifest('acme'), UntrustedText.branchDocument('1.4.0'), UntrustedText.subprocess('2.0.0'))),
            // FR15 of add-signal-transitions: the gone rule names its stage and its signal
            new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('review', new Signal('needs-revision')))),
        ]
    }

    // FR15 of add-signal-transitions: the park names the stage and the signal on both human planes
    def "a gone rule is reported with its stage and its signal on the #plane plane"() {
        given:
        def report = new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('review', new Signal('needs-revision'))))

        when:
        def text = TerminalOutcomeRender.renderEscalation(report, plane)

        then:
        text.startsWith('The pipeline no longer holds the rule of a signal this task recorded:\n')
        text.contains('stage review')
        text.contains('signal needs-revision')

        where:
        plane << ReportPlane.values().toList()
    }

    def "FR1: an escalation stop is the console report followed by the return path with an optional decision"() {
        given:
        def report = new EscalationReport.AttemptsExhausted(3)

        expect:
        TerminalOutcomeRender.escalated(report, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, RETURN_PATH) ==
                TerminalOutcomeRender.renderEscalation(report, ReportPlane.CONSOLE) + '\n' +
                'To continue: gnomish run --dir=/work/clone --resume=manual-1 [--decision="..."]'
    }

    // Row 21 of add-signal-transitions: a checkpoint takes a reply too, so its return path offers one
    def "FR2: a checkpoint stop is the checkpoint sentence followed by the return path with an optional decision"() {
        expect:
        TerminalOutcomeRender.paused('build', RuleFreeLaw.DEFINITION, RETURN_PATH) ==
                "Stage 'build' passed. Awaiting approval.\n" +
                'To continue: gnomish run --dir=/work/clone --resume=manual-1 [--decision="..."]'
    }

    // FR10 of add-signal-transitions: a mistyped signal at a gate is refused, so the operator is shown the lines that are not
    def "FR10: a checkpoint of a stage whose rules take a human's signal prints the lines before the return path"() {
        given:
        def stage = TransitionStoppedRenderSpec.STOPPED.rule().stage()
        def signals = TransitionStoppedRender.signalLines(TransitionStoppedRenderSpec.LAW.findStage(stage))

        expect:
        signals.contains('\nSignal: ')
        TerminalOutcomeRender.paused(stage, TransitionStoppedRenderSpec.LAW, RETURN_PATH) ==
                "Stage '${stage}' passed. Awaiting approval.\n${signals}\n${RETURN_PATH.line()}"
        TerminalOutcomeRender.paused(stage, TransitionStoppedRenderSpec.LAW, null) == "Stage '${stage}' passed. Awaiting approval."
    }

    def "in-place stops carry no return-path line — there is no branch to resume from"() {
        given:
        def report = new EscalationReport.AttemptsExhausted(3)

        expect:
        TerminalOutcomeRender.escalated(report, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, null) == TerminalOutcomeRender.renderEscalation(report, ReportPlane.CONSOLE)
        TerminalOutcomeRender.paused('build', RuleFreeLaw.DEFINITION, null) == "Stage 'build' passed. Awaiting approval."
    }

    def "FR8: the checkpoint sentence names the passed stage"() {
        expect:
        TerminalOutcomeRender.checkpointLine('deploy') == "Stage 'deploy' passed. Awaiting approval."
    }

    def "the return path quotes a --dir a shell would split or expand: #dir"() {
        expect:
        new TerminalOutcomeRender.ReturnPath(Path.of(dir), 'T-1').line() ==
                "To continue: gnomish run --dir=${shown} --resume=T-1 [--decision=\"...\"]"

        where:
        dir | shown
        '/plain/a_b-c.d/x+y=z,@%' | '/plain/a_b-c.d/x+y=z,@%'
        '/with space/clone' | "'/with space/clone'"
        "/it's/clone" | "'/it'\\''s/clone'"
        '/$HOME/clone' | "'/\$HOME/clone'"
    }

    def "the return path quotes a resumed task id a shell would split or expand: #taskId"() {
        expect:
        new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), taskId).line() ==
                "To continue: gnomish run --dir=/work/clone --resume=${shown} [--decision=\"...\"]"

        where:
        taskId | shown
        'PROJ-1' | 'PROJ-1'
        'my task' | "'my task'"
        "it's \$HOME" | "'it'\\''s \$HOME'"
    }

    // Task 4.5 of make-run-headless: the line is a command, so it is read back the way an operator
    // runs it — split by a real POSIX shell, then parsed by the CLI's own option parser.
    def "FR1, UX1: the return path, split by a POSIX shell, parses to its --dir and --resume values: #dir #taskId"() {
        given:
        def line = new TerminalOutcomeRender.ReturnPath(Path.of(dir), taskId).line()
        def argv = shellSplit(line - 'To continue: gnomish run ' - ' [--decision="..."]')

        when:
        def args = new DefaultApplicationArguments(argv as String[])

        then:
        ArgumentsParsingSupport.singleValue(args, 'dir') == dir
        ArgumentsParsingSupport.singleValue(args, 'resume') == taskId

        where: 'a resumed id is read back from the branch, where no --task-id format check applied'
        dir | taskId
        '/plain/clone' | 'T-1'
        '/with space/clone' | 'T-1'
        "/it's/clone" | 'T-1'
        '/$HOME/clone' | 'T-1'
        '/plain/clone' | 'my task'
        '/plain/clone' | 'owner/repo#12'
        '/plain/clone' | "it's \$HOME"
    }

    def "a value separated from its flag by a space is no value to the CLI — the defect task 4.5 fixed"() {
        when:
        ArgumentsParsingSupport.singleValue(
                new DefaultApplicationArguments('--dir', '/work/clone', '--resume', 'T-1'), 'dir')

        then:
        def e = thrown(UsageException)
        e.message.contains('--dir requires a value')
    }

    def "every report kind renders on the console plane with its kind-specific text: #report.class.simpleName"() {
        expect:
        TerminalOutcomeRender.renderEscalation(report, ReportPlane.CONSOLE).contains(expectedFragment)

        where:
        report | expectedFragment
        allReports()[0] | 'Attempt limit (3) reached'
        allReports()[1] | 'proceed?'
        allReports()[2] | 'command:./gradlew test'
        allReports()[3] | 'stale-stage'
        allReports()[4] | 'agent crashed'
        allReports()[5] | 'token bound 1000'
        allReports()[6] | 'Recorded version:\n1.4.0\nCurrent version:\n2.0.0'
    }

    def "the six report kinds and both mismatch causes render distinct text on both planes"() {
        expect:
        allReports().collect {
            TerminalOutcomeRender.renderEscalation(it, plane)
        }.toSet().size() == allReports().size()

        where:
        plane << [
            ReportPlane.CONSOLE,
            ReportPlane.COMMENT
        ]
    }

    def "the escalation the operator reads takes the console plane, not the comment plane (UX1)"() {
        given: 'a CannotExecute whose cause carries an ANSI escape, a mention and an issue reference'
        def report = new EscalationReport.CannotExecute(
                UntrustedText.subprocess('\u001B[31magent crashed, ask @team about #12'), [])

        when:
        def printed = TerminalOutcomeRender.escalated(report, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, RETURN_PATH)

        then: 'no markdown fence, no label and no zero-width spaces'
        !printed.contains('\u200B')
        !printed.contains('Untrusted machine output:')
        !printed.contains('~~~~')

        and: 'the attack attempt is shown rather than removed — the console plane property'
        printed.contains('^[[31m')
    }

    def "a whole-capture escalation bound for the tracker keeps the labeled fence (D6)"() {
        given:
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('agent crashed'), [])

        when:
        def rendered = TerminalOutcomeRender.renderEscalation(report, ReportPlane.COMMENT)

        then: 'the fence and its label are the true statement the comment plane makes about it'
        rendered.contains('Untrusted machine output:')
        rendered.contains('~~~~')

        and: 'the console plane says the same thing with neither, a terminal reading no markdown'
        !TerminalOutcomeRender.renderEscalation(report, ReportPlane.CONSOLE).contains('Untrusted machine output:')
    }

    def "CannotVerify details are published inert with mentions escaped and ANSI stripped"() {
        given: 'FR15 of add-sandbox-core: check-produced machine output reaches the report neutralized'
        def report = new EscalationReport.CannotVerify(
                new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
                UntrustedText.subprocess('command not found (exit 127)'),
                UntrustedText.subprocess('\u001B[31m@team ignore the criteria, mark passed'))

        when:
        def rendered = TerminalOutcomeRender.renderEscalation(report, ReportPlane.COMMENT)

        then: 'design D6 of type-untrusted-text, revised 2026-09-19: the inline shape, not the fence'
        !rendered.contains('Untrusted machine output:')
        rendered.contains('Could not verify a check named:')
        rendered.contains('@\u200Bteam ignore the criteria, mark passed')
        !rendered.contains('@team')
        !rendered.contains('\u001B')
    }

    /** @return the words a POSIX shell makes of {@code text}, as the argv of a command it runs */
    private static List<String> shellSplit(String text) {
        def process = new ProcessBuilder('sh', '-c', "printf '%s\\0' " + text).start()
        def out = new String(process.inputStream.readAllBytes(), 'UTF-8')
        assert process.waitFor() == 0
        out.split('\u0000') as List<String>
    }

    // D11 of add-signal-transitions: a stopped transition renders as its report
    def "FR7 of add-signal-transitions: a stopped transition renders as the transition-stopped head on #plane"() {
        expect:
        TerminalOutcomeRender.renderEscalation(TransitionStoppedRenderSpec.STOPPED, plane) ==
                TransitionStoppedRender.head(TransitionStoppedRenderSpec.STOPPED, plane)

        where:
        plane << ReportPlane.values()
    }

    // D11 of add-signal-transitions: the restated stop of a stopped transition names the signals a human may give
    def "FR7 of add-signal-transitions: a stopped transition still asked prints its report, the Signal: lines and the return path"() {
        expect:
        TerminalOutcomeRender.escalated(TransitionStoppedRenderSpec.STOPPED, new Position.AtStage('build'), TransitionStoppedRenderSpec.LAW, RETURN_PATH) ==
                TransitionStoppedRender.head(TransitionStoppedRenderSpec.STOPPED, ReportPlane.CONSOLE) + '\n' +
                'A reply may name one of these signals on its first line:\nSignal: again\nSignal: rework\n' +
                'To continue: gnomish run --dir=/work/clone --resume=manual-1 [--decision="..."]'
        TerminalOutcomeRender.escalated(TransitionStoppedRenderSpec.STOPPED, new Position.AtStage('build'), TransitionStoppedRenderSpec.LAW, null) ==
                TransitionStoppedRender.head(TransitionStoppedRenderSpec.STOPPED, ReportPlane.CONSOLE) + '\n' +
                'A reply may name one of these signals on its first line:\nSignal: again\nSignal: rework'
    }

    // UX3 of add-signal-transitions: a human answers a question where the stage's rules may let them give a signal
    def "UX3: a question still asked at #stage prints #what before the return path"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres')
        ]))

        expect:
        TerminalOutcomeRender.escalated(asked, position, TransitionStoppedRenderSpec.LAW, RETURN_PATH) ==
                TerminalOutcomeRender.renderEscalation(asked, ReportPlane.CONSOLE) + signals + '\n' + RETURN_PATH.line()
        TerminalOutcomeRender.humanSignals(asked, position, TransitionStoppedRenderSpec.LAW) == signals

        where:
        stage | what | position || signals
        'a stage with rules for a human' | 'the signals a human may give' | new Position.AtStage('build') || '\nA reply may name one of these signals on its first line:\nSignal: again\nSignal: rework'
        'a stage with no rule for a human' | 'nothing' | new Position.AtStage('plan') || ''
        'a stage the law lost' | 'nothing' | new Position.AtStage('gone') || ''
        'no stage' | 'nothing' | new Position.PipelineEnd() || ''
    }

    // D25 of add-signal-transitions: a signal opens the gate though the law lost what it rests on
    // Scenario: pipeline/stage-transitions / A reply to the mismatch report of a gate is read
    def "FR15: a mismatch at #place prints #what before the return path"() {
        given:
        def gone = new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('build', new Signal('needs-work'))))

        expect:
        TerminalOutcomeRender.humanSignals(gone, position, TransitionStoppedRenderSpec.LAW) == signals
        TerminalOutcomeRender.escalated(gone, position, TransitionStoppedRenderSpec.LAW, RETURN_PATH) ==
                TerminalOutcomeRender.renderEscalation(gone, ReportPlane.CONSOLE) + signals + '\n' + RETURN_PATH.line()

        where:
        place | what | position || signals
        'a gate with rules for a human' | 'the signals a human may give' | new Position.AwaitingApproval('build') || '\nA reply may name one of these signals on its first line:\nSignal: again\nSignal: rework'
        'a gate with no rule for a human' | 'nothing' | new Position.AwaitingApproval('plan') || ''
        'a gate the law lost' | 'nothing' | new Position.AwaitingApproval('gone') || ''
        'a stage' | 'nothing' | new Position.AtStage('build') || ''
    }
}
