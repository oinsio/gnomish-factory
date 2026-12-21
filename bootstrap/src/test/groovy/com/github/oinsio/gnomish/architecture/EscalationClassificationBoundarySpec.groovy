package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR9, FR12 of model-task-run-aggregate (design D8, D12, rows "{@code TaskRun.handle}", "{@code
 * TaskRun.replyRequired}" and "{@code TakeOutcomeMapper.parkReason}"): what an escalation kind means
 * is decided by two owners, and every other file that tells the kinds apart only reads them.
 *
 * <p>The scan reads the production Java of every module, comments stripped, for a {@code case} or
 * an {@code instanceof} that names a variant of {@link EscalationReport}: qualified ({@code
 * EscalationReport.DecisionNeeded}), or by its simple name in a file that imports the variant. The
 * variants are read from the sealed type itself, so a seventh kind is scanned with no edit here.
 * The files that match must be exactly the list below, each with its reason and each asserted
 * reached. {@code TakeLoadedBranchRoutes} and {@code TakeDecisionResume} are not on it: they ask
 * {@code TakeOutcomeMapper.parkReason} and the task run instead of testing a kind themselves.
 */
class EscalationClassificationBoundarySpec extends Specification {

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/'
    private static final String DOMAIN = 'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/'

    /** The list of design D12 on 2026-12-18, after group 9, each with why it tells the kinds apart. */
    private static final Map<String, String> ALLOWED = [
        (DOMAIN + 'TaskRun.java'): 'an owner: the return rule and replyRequired',
        (APP + 'app/take/TakeOutcomeMapper.java'): 'an owner: the park reason',
        (DOMAIN + 'EscalationKind.java'): 'the word owner of the kinds',
        ('adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/TaskEscalationMapper.java'): 'the wire mapper of task.json',
        (APP + 'status/json/EscalationMapper.java'): 'the wire mapper of the status JSON',
        (APP + 'status/StatusLineFormatter.java'): 'a renderer: reads the fields of one kind to print them',
        (APP + 'app/TerminalOutcomeRender.java'): 'a renderer: reads the fields of one kind to print them',
        (APP + 'status/StatusTextRenderer.java'): 'a renderer: reads the fields of one kind to print them',
        (APP + 'status/OutcomeLines.java'): 'a renderer: reads the fields of one kind to print them',
        (APP + 'app/EscalationParkComment.java'): 'a renderer: reads the fields of one kind to print them',
        (DOMAIN + 'DecisionBuilder.java'): 'reads the question a decision answers',
        (APP + 'app/EscalationResume.java'): 'the PipelineMismatch rule of run alone',
        (APP + 'app/RunnerOutcomeLoop.java'): 'the PipelineMismatch rule of run alone',
    ]

    private static final List<String> VARIANTS = EscalationReport.permittedSubclasses*.simpleName

    // FR9, D12: no third file decides what a kind means
    def "D12: only the listed files tell the escalation kinds apart, each reached"() {
        given: 'the production Java of every module, comments stripped'
        def sources = RepoSourceTree.productionSources { String path ->
            path.endsWith('.java')
        }

        expect: 'the scan reached the tree, and every listed file'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        def paths = sources.collect { RepoSourceTree.relative(it) }
        ALLOWED.keySet().every { paths.contains(it) }

        and: 'the files that test a kind are exactly the list'
        sources.findAll {
            testsKind(RepoSourceTree.code(it))
        }.collect {
            RepoSourceTree.relative(it)
        }.sort() ==
        ALLOWED.keySet().sort()
    }

    // The detector is the gate: over a clean tree it finds only the listed files, so these say it
    //     would find a new test of a kind, and leave the shapes that are none alone.
    def "the detector: #shape"() {
        expect:
        testsKind(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'a qualified case' | 'case EscalationReport.DecisionNeeded asked -> asked;' || true
        'a deconstructing case' | 'case EscalationReport.AttemptsExhausted(var limit) -> limit;' || true
        'a qualified instanceof' | 'if (report instanceof EscalationReport.BudgetExhausted) {' || true
        'a spaced instanceof' | 'if (report instanceof EscalationReport . CannotVerify v) {' || true
        'an imported variant' | 'import com.github.oinsio.gnomish.domain.engine.EscalationReport.PipelineMismatch;\nif (r instanceof PipelineMismatch) {' || true
        'a variant of another type' | 'if (stop instanceof Stop.DecisionNeeded asked) {' || false
        'a simple name not imported' | 'case DecisionNeeded asked -> asked;' || false
        'a construction' | 'return new EscalationReport.AttemptsExhausted(limit);' || false
        'a javadoc mention' | '/** a {@code case EscalationReport.DecisionNeeded} */\nclass Foo {}' || false
    }

    def "the variants are read from the sealed report"() {
        expect:
        VARIANTS.size() == EscalationReport.permittedSubclasses.length
        VARIANTS.contains('DecisionNeeded')
    }

    private static boolean testsKind(String code) {
        def names = VARIANTS.join('|')
        if (code =~ /(?:case|instanceof)\s+EscalationReport\s*\.\s*(?:$names)(?![\w$])/) {
            return true
        }
        def imported = VARIANTS.findAll {
            code =~ /import\s+[\w.]*EscalationReport\s*\.\s*$it\s*;/
        }
        imported.any { code =~ /(?:case|instanceof)\s+$it(?![\w$.])/ }
    }
}
