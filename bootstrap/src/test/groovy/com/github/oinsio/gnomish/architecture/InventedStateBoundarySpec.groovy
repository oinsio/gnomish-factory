package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR16, design D14 and D11 row "RecordedStateRead" of fix-untruthful-operator-reports: a result's
 * state is the one the engine returned or the one the task branch records, never one made up for
 * the occasion. The two failure arms of a claimed run ({@code TakeCrashAbort}, {@code
 * TakeQuarantinePark}) used to report the start state of the pipeline's first stage —
 * zero rounds, at a stage the task may have left long ago — and the summary read that as the
 * record. They now take the state from {@code RecordedStateRead}, and this gate keeps the old way
 * from coming back there or anywhere else.
 *
 * <p>The scan covers {@code application/src/main} and {@code bootstrap/src/main}, comments
 * stripped: the start state's factory, {@code atStart(} ({@code TaskState.atStart}, which asks {@code
 * Advancement} for the start position, design D5 of model-task-run-aggregate; it replaced {@code
 * atStageStart(String)}), appears only in the files of the allowlist, each with the reason its stage
 * start is true, and each asserted reached and still spelling the call, so a moved or
 * emptied file fails instead of widening the gate. Test sources are not scanned: fixtures build
 * stage starts on purpose.
 */
class InventedStateBoundarySpec extends Specification {

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/app/'
    private static final String BOOT = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/'

    /** The files whose stage start is the truth, with the reason. */
    private static final Map<String, String> ALLOWED = [
        (APP + 'TakeFreshClaim.java'): 'a fresh claim records no round: the state the new branch is created with',
        (APP + 'TakeContainerFreshClaim.java'): 'a fresh claim records no round: the container twin of TakeFreshClaim',
        (APP + 'TaskTierLaw.java'): 'the invalid-law park, reached through bind from the two fresh claims only, before any round',
        (APP + 'HostResumeMechanics.java'): 'the legal shape of a branch with no state yet (a pre-contract tip) resumes its first stage',
        (BOOT + 'ContainerTipReader.java'): 'the container twin of HostResumeMechanics: an absent state file is a branch with no state yet',
        (APP + 'AdHocTaskSynthesizer.java'): 'a new task, synthesized for run: nothing is recorded yet',
        (APP + 'take/TrackerTaskSynthesizer.java'): 'a new task, synthesized from a tracker task: nothing is recorded yet',
    ]

    private static final List<String> SCANNED_ROOTS = [
        'application/src/main/',
        'bootstrap/src/main/'
    ]

    // FR16, D14: the stage start is spelled only where it is true
    def "FR16: atStart( appears in production only in the allowlisted files"() {
        given: 'every production source of the two layers, comments stripped'
        def sources = RepoSourceTree.productionSources { path ->
            SCANNED_ROOTS.any { path.startsWith(it) }
        }
        def spelling = sources.findAll {
            spellsStageStart(RepoSourceTree.code(it))
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        expect: 'the scan reached every allowlisted file'
        def scanned = sources.collect { RepoSourceTree.relative(it) } as Set
        ALLOWED.keySet().findAll { !scanned.contains(it) }.isEmpty()

        and: 'no file outside the allowlist spells the call, and every listed file still does'
        spelling == (ALLOWED.keySet() as List).sort()
    }

    // The detector is the gate: over a clean tree it never fires, so a seeded call must be found
    //     and a comment that names the old way must not be.
    def "the detector finds a seeded stage start and leaves a commented one alone: #shape"() {
        expect:
        spellsStageStart(source) == detected

        where:
        shape | source || detected
        'the invented state' | 'TaskState finalState = TaskState.atStart(order.run().definition());' || true
        'a static import' | 'return atStart(definition);' || true
        'a javadoc mention' | ' * used to pass {@code TaskState.atStart(definition)} here' || false
        'a trailing comment' | 'var state = states.read(clone, id); // not atStart(definition)' || false
        'another name ending alike' | 'var at = flatStart(definition);' || false
        'the recorded read' | 'var state = states.read(order.run().cloneDir(), order.taskId());' || false
    }

    private static boolean spellsStageStart(String source) {
        source.readLines().any {
            RepoSourceTree.codeOnly(it) =~ /\batStart\(/
        }
    }
}
