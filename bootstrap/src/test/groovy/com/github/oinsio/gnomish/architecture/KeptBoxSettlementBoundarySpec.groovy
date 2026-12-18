package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR17, NFR-R3 of model-task-run-aggregate (design D20, "Enforcement"): no step removes a kept box
 * before a lifecycle write. The disposal of an existing environment is called only by the
 * preparation every continuation starts with ({@code ContainerResumePreparation}), after the
 * lifecycle commit it continues, and by the delivered cleanup ({@code DeliveredCleanup}), after its
 * cleanup commit; the port declares it ({@code SandboxRunSupport}) and its one implementation
 * realizes it ({@code ContainerRunSupport}). Five callers disposed the box before the write until
 * task 9.1a of model-task-run-aggregate; one coming back is a new file in the list below.
 *
 * <p>A whole-tree question over two modules, so it lives in {@code :bootstrap}, as {@link
 * BaseHeadDefaultBoundarySpec} does. Comments are stripped: a javadoc may still say where the
 * disposal used to be. Each allowed file is asserted reached, so a renamed or moved owner fails
 * the gate rather than shrinking it.
 */
class KeptBoxSettlementBoundarySpec extends Specification {

    private static final String CALL = 'disposeExistingEnvironment'

    /** The four files of design D20 that may name the disposal, and no other. */
    private static final List<String> ALLOWED = [
        'application/src/main/java/com/github/oinsio/gnomish/app/ContainerResumePreparation.java',
        'application/src/main/java/com/github/oinsio/gnomish/app/DeliveredCleanup.java',
        'application/src/main/java/com/github/oinsio/gnomish/app/port/run/SandboxRunSupport.java',
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerRunSupport.java',
    ]

    private static List<File> scanned() {
        RepoSourceTree.productionSources { String path ->
            (path.startsWith('application/src/main/') || path.startsWith('bootstrap/src/main/')) && path.endsWith('.java')
        }
    }

    // Scenario: sandbox/execution-environment / No step removes a kept box before a lifecycle write
    def "FR17, D20: only the preparation, the delivered cleanup, the port and its implementation name the disposal"() {
        given: 'every production source of the application and the composition root, comments stripped'
        def sources = scanned()

        expect: 'the scan reached both modules, and every allowed file'
        sources.size() > 300
        def paths = sources.collect { RepoSourceTree.relative(it) }
        ALLOWED.every { paths.contains(it) }

        and: 'the files that name the disposal in code are exactly the four'
        offenders(sources) == ALLOWED.sort()
    }

    // The detector is the gate: over a clean tree it finds only the allowed files, so these say
    //     it would find a caller, and that a comment naming the call is no caller.
    def "the detector finds a call of the disposal and leaves a commented one alone: #shape"() {
        expect:
        namesDisposal(source) == detected

        where:
        shape | source || detected
        'a direct call' | 'support.disposeExistingEnvironment();' || true
        'a method reference' | 'approve(repository, taskId, gated, definition, support::disposeExistingEnvironment);' || true
        'a javadoc mention' | ' * the box was disposed by {@code disposeExistingEnvironment} before the write' || false
        'a trailing comment' | 'support.salvageLeftovers(taskId); // not disposeExistingEnvironment' || false
    }

    private static List<String> offenders(List<File> sources) {
        sources.findAll { namesDisposal(RepoSourceTree.code(it)) }
        .collect { RepoSourceTree.relative(it) }
        .sort()
    }

    private static boolean namesDisposal(String source) {
        source.readLines().any {
            RepoSourceTree.codeOnly(it).contains(CALL)
        }
    }
}
