package com.github.oinsio.gnomish.e2e.paidsmoke

import com.github.oinsio.gnomish.app.DecisionNeededRender
import com.github.oinsio.gnomish.app.project.ProjectRegistry
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.e2e.E2eProcessHarness
import com.github.oinsio.gnomish.e2e.E2eProcessResult
import com.github.oinsio.gnomish.e2e.PaidSmokeArbiterFixture
import com.github.oinsio.gnomish.e2e.PaidSmokeArbiterFixture.Fork
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Timeout

/**
 * The decision arbiter on the stock {@code claude} binary (task 8.2 of add-decision-arbiter, M1, U1,
 * U2): real {@code gnomish run}s, in place and host-bound, of one stage whose instructions make the
 * gnome ask about the fork the task names instead of choosing ({@link PaidSmokeArbiterFixture}).
 * The gnome and the arbiter are the built-in agent on {@code haiku}, the model the other paid
 * smoke stages use.
 *
 * <ul>
 *   <li>A fork the rules file covers, with the arbiter configured: the run completes without a park,
 *       the task's one decision is the arbiter's ({@code claude@built-in}) and selects the option the
 *       rules name, and the gnome's next round followed it. Three model sessions: the asking round,
 *       the consult, the round that follows.
 *   <li>The same fork with no arbiter (the same tree, its {@code decisions:} section cut): the run
 *       parks for a human exactly as before the change — exit 10, the question, and the no-arbiter
 *       sentence. One model session.
 *   <li>A fork the rules do not cover (U2): the arbiter declines with its analysis, the run parks
 *       with that analysis and records no decision. Two model sessions.
 * </ul>
 *
 * <p>The third feature rests on the built-in arbiter's declining form (task 8.1a, D18 as amended): the
 * decision prompt tells every arbiter to decline when its rules do not settle the question, the
 * Claude dialect's reply schema admits {@code outcome} {@code cannot_decide} with the analysis in
 * {@code rationale}, and the dialect makes it the contract's failed/quality, so cannot-decide.
 *
 * <p>Every factory round runs in a fresh configuration directory (NFR-S2 of
 * harden-verification-integrity), so the runs authenticate only through the describe's credential
 * variables ({@link PaidSmokeCredentials}); the spec fails at setup naming them when none is set.
 *
 * <p>Runs only under {@code paidSmokeTest}; spends real money.
 *
 * <p>Implements M1, U1, U2, UX2 of add-decision-arbiter.
 */
@Timeout(value = 900, unit = TimeUnit.SECONDS)
class PaidSmokeDecisionArbiterSpec extends Specification {

    /** The registry name of the built-in agent, the author an arbiter's decision carries. */
    static final String BUILT_IN = 'claude@built-in'

    /** One run's bound: up to three sessions of at most 50 s each, and the JVM around them. */
    static final Duration RUN_BOUND = Duration.ofSeconds(280)

    @Shared
    Path realBinary

    @Shared
    Map<String, String> credentials

    def setupSpec() {
        realBinary = ArgvRecorder.realBinary()
        credentials = PaidSmokeCredentials.required()
    }

    // Scenario: pipeline/decision-arbiter / Verdict selects an enumerated option
    def "M1, U1: a fork the rules cover is decided by the arbiter and the run completes without a park"() {
        given:
        Path project = PaidSmokeArbiterFixture.arbitrated()

        when:
        def result = run(project, PaidSmokeArbiterFixture.COVERED)
        report('covered fork', result)

        then: 'the pipeline completed: no park, no question for a human'
        result.exitCode() == 0
        !result.stdout().contains('The gnome asked:')

        and: 'the task holds one decision, the arbiter\'s, selecting the option the rules name'
        result.stdout().contains("#1 (by ${BUILT_IN}) [stage: ${PaidSmokeArbiterFixture.STAGE}]\n  ${PaidSmokeArbiterFixture.COVERED_CHOICE}")
        !result.stdout().contains('#2 ')

        and: 'the consult was decided, once'
        consultLines(project).size() == 1
        consultLines(project)[0].contains("verdict=decided, author=${BUILT_IN}")

        and: 'the gnome\'s next round followed the decision'
        Files.exists(project.resolve(PaidSmokeArbiterFixture.COVERED_CHOICE))
        PaidSmokeArbiterFixture.COVERED.options().findAll {
            Files.exists(project.resolve(it))
        } == [
            PaidSmokeArbiterFixture.COVERED_CHOICE
        ]
    }

    // Scenario: pipeline/decision-arbiter / No arbiter configured
    def "M1: the same fork with no arbiter configured parks for a human exactly as before"() {
        given:
        Path project = PaidSmokeArbiterFixture.control()

        when:
        def result = run(project, PaidSmokeArbiterFixture.COVERED)
        report('control', result)

        then: 'the run parks on the gnome\'s question: exit 10'
        result.exitCode() == 10
        result.stdout().contains('The gnome asked:')

        and: 'the report says no arbiter was configured, and no consult was made'
        result.stdout().contains(noArbiterSentence())
        consultLines(project).isEmpty()

        and: 'no decision was recorded and the gnome created no file'
        !result.stdout().contains('Decisions:')
        PaidSmokeArbiterFixture.COVERED.options().every {
            !Files.exists(project.resolve(it))
        }
    }

    // Scenario: pipeline/decision-arbiter / A built-in arbiter that declines parks with its analysis
    def "U2, UX2: a fork the rules do not cover parks with the arbiter's analysis and records no decision"() {
        given:
        Path project = PaidSmokeArbiterFixture.arbitrated()

        when:
        def result = run(project, PaidSmokeArbiterFixture.UNCOVERED)
        report('uncovered fork', result)

        then: 'the run parks on the gnome\'s question: exit 10'
        result.exitCode() == 10
        result.stdout().contains('The gnome asked:')

        and: 'the report says the arbiter was consulted and could not decide, followed by its analysis'
        result.stdout().contains("The arbiter ${BUILT_IN} was consulted and could not decide. Its analysis:\n")
        consultLines(project).size() == 1
        consultLines(project)[0].contains("verdict=cannot-decide, author=${BUILT_IN}")

        and: 'no decision was recorded and the gnome created no file'
        !result.stdout().contains('Decisions:')
        PaidSmokeArbiterFixture.UNCOVERED.options().every {
            !Files.exists(project.resolve(it))
        }
    }

    private E2eProcessResult run(Path project, Fork fork) {
        new E2eProcessHarness().launch('run', project, [
            "--dir=${project}".toString(),
            "--task=${fork.task()}".toString(),
            '--mode=in-place',
            "--factory.agent-cli-binary=${realBinary}".toString()
        ], credentials).await(RUN_BOUND)
    }

    /** The no-arbiter case sentence, from its one owner, over a request no arbiter was asked about. */
    private static String noArbiterSentence() {
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent(PaidSmokeArbiterFixture.COVERED.question),
                ConsultOptions.ofGnome(PaidSmokeArbiterFixture.COVERED.options().collect {
                    UntrustedText.agent(it)
                }))
        DecisionNeededRender.caseSentence(asked, ReportPlane.CONSOLE)
    }

    /** The consult lines of the run's project log ({@code LoggingEventListener}): one per consult issued. */
    private static List<String> consultLines(Path project) {
        Path log = ProjectRegistry.scan(E2eProcessHarness.HOME).resolve(project.toAbsolutePath().normalize()).layout().logFile('default')
        if (!Files.exists(log)) {
            return []
        }
        Files.readAllLines(log).findAll {
            it.contains('arbiter consulted: ')
        }
    }

    private static void report(String what, E2eProcessResult result) {
        println "PAID-SMOKE 8.2 | ${what}: exit ${result.exitCode()}\n${result.stdout()}\n--- stderr ---\n${result.stderr()}"
    }
}
