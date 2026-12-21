package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.sandbox.environment.KeptBox
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.lang.reflect.Modifier
import spock.lang.Specification

/**
 * FR9, NFR-R4, M6, design D12 and D18 of harden-verification-integrity (task 2.3): a box is never
 * entered again. The only way to obtain a box to run in is to create one — {@code materialize}
 * lists, inspects and starts nothing before it creates — and an existing box is reached only as a
 * {@link KeptBox}, found by its stamp, which has no exec.
 *
 * <p>The gate over every production source, comments stripped: no {@code reattach(}; no {@code
 * start} argv but the live box's own guard restart; the container-state inspect only in its definition and the OOM annotation of a
 * finished exec; the stamped listing only in its definition and the finder {@code KeptBoxes}; the
 * two creation files reaching neither; {@code KeptBox}'s constructor (only in itself and the finder),
 * the finder's construction and the rejected-box form each in its allowlisted files; the keeper reached only through {@code KeptBox}, and by the container environment
 * for the stop of the box it created itself (design D13 as amended 2026-12-02); the salvage helper created
 * only by {@code SalvageHelpers}, its commands naming the kept box by its volume alone (design D20). The scan asserts it reached
 * the whole production tree, {@code sandbox/docker/src/main} and every allowlisted file.
 */
class BoxReentryBoundarySpec extends Specification {

    private static final String ENV = 'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/'

    private static final String KEPT_BOX = ENV + 'KeptBox.java'

    /** The finder: the one file that lists stamped objects and builds a found {@code KeptBox}. */
    private static final String KEPT_BOXES = ENV + 'KeptBoxes.java'

    private static final String HELPER_COMMANDS = ENV + 'SalvageHelperCommands.java'

    /** The creation files: nothing that reads an existing box may appear in them. */
    private static final List<String> CREATION = [
        ENV + 'ContainerTaskExecutionEnvironment.java',
        ENV + 'ContainerMaterializer.java'
    ]

    /** Each shape that reaches an existing box, and the only files allowed to spell it. */
    private static final Map<String, List<String>> ALLOWED = [
        (/\breattach\s*\(/): [],
        (/List\.of\(\s*"start"/): [
            // restarts the live box's own guard, under the name its creation minted (NFR-R1)
            ENV + 'GuardCommands.java'
        ],
        (/\binspectContainerState\s*\(/): [
            ENV + 'DockerCommands.java',
            // reads the OOM flag of a container whose exec just ended — a box this process created
            ENV + 'OomAnnotatedExecHandle.java',
            // the scripted daemon's answer to that inspect
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/sandbox/environment/ScriptedSandboxDocker.groovy'
        ],
        (/\blistStamped\s*\(/): [
            ENV + 'DockerLifecycleCommands.java',
            KEPT_BOXES
        ],
        // the rejected-box form, and the finder building each box it found
        (/\bnew\s+KeptBox\s*\(/): [KEPT_BOX, KEPT_BOXES],
        (/\bnew\s+KeptBoxes\s*\(/): [
            // the run's keep, --discard-work disposal and the resume's salvage and release (D20),
            // and the sweep's key-scoped disposal
            ENV + 'KeptBoxSettlement.java',
            ENV + 'ContainerEnvironmentDisposal.java',
            // the sweep's read of the guards of the key it is about to dispose, found by the same
            // selector the disposal uses (D17 of fix-egress-denial-channel); it reads, never removes
            ENV + 'SweptGuardRead.java',
            // the box inventory (D21 of model-task-run-aggregate): the host's survey, a running box
            // found again by its stamp to be stopped, and what a removal left; it enters no box
            ENV + 'DockerBoxInventory.java',
            // the one owner of "is this object still there", which reads the listing by the object's
            // own name the finder owns (D21 of model-task-run-aggregate, as amended by the review of
            // task 13.2); it finds no box and enters none
            ENV + 'SandboxLifecycleActions.java'
        ],
        // the salvage helper, a container of its own over a kept box's volume (D20): created in one
        // place, its argv composed in one place
        (/\bnew\s+SalvageHelper\s*\(/): [ENV + 'SalvageHelpers.java'],
        (/\bSalvageHelperCommands\s*\.\s*run\s*\(/): [ENV + 'SalvageHelpers.java'],
        (/\bKeptBox\s*\.\s*rejected\s*\(/): [
            // the box the self-check just rejected, kept for inspection
            ENV + 'SelfCheckedEnvironment.java'
        ],
        (/\bnew\s+ContainerEnvironmentKeeper\s*\(/): [
            KEPT_BOX,
            // stops the box this environment itself created, after its round's closing harvest, as
            // the keep stops one box (design D13 as amended 2026-12-02): its own box, never an
            // existing one, and nothing is listed, inspected or started for it
            ENV + 'ContainerTaskExecutionEnvironment.java'
        ],
    ]

    // Scenario: sandbox/execution-environment / A stopped box is never started
    def "FR9, D12: every reach of an existing box is a KeptBox, and nothing enters one again: #shape"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def relative = sources.collect { RepoSourceTree.relative(it) }
        def spelling = sources.findAll { RepoSourceTree.code(it) =~ shape }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        expect: 'the scan reached the whole production tree, the container adapter and every allowlisted file'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        relative.any { it.startsWith(ENV) }
        relative.containsAll(allowed + CREATION + [
            KEPT_BOX,
            KEPT_BOXES,
            HELPER_COMMANDS
        ])

        and: 'only the allowlisted files spell the shape'
        spelling == allowed.sort()

        where:
        shape << ALLOWED.keySet().toList()
        allowed = ALLOWED[shape]
    }

    def "FR9, D12: the creation files list, inspect and keep nothing that exists"() {
        expect:
        CREATION.every { path ->
            !(code(path) =~ /\bKeptBox\b|\blistStamped\s*\(|\binspectContainerState\s*\(/)
        }

        and: 'the materializer keeps nothing; the environment stops only the box it created, once (D13 as amended)'
        !(code(CREATION[1]) =~ /\bstopKeeping\s*\(/)
        (code(CREATION[0]) =~ /\bstopKeeping\s*\(/).size() == 1
    }

    private static String code(String path) {
        RepoSourceTree.code(RepoSourceTree.repoRoot().resolve(path).toFile())
    }

    // D12: the type has no exec — nothing can be run in a box an existing-box reach obtained
    //     the constructor is visible to its package only, and the scan above holds every spelling of
    //     it to KeptBox and its finder
    def "D12: KeptBox and its finder offer no exec, no file channel and no start, and no constructor outside the package"() {
        given:
        def methods = KeptBox.declaredMethods.findAll { !it.synthetic }

        expect:
        [KEPT_BOX, KEPT_BOXES].every { path ->
            !(code(path) =~ /\bexec\s*\(|ContainerExecLaunches|ContainerFileChannel|ExecHandle|"start"/)
        }
        methods.every {
            it.returnType != ExecHandle && !it.name.toLowerCase().contains('exec')
        }
        KeptBox.declaredConstructors.every {
            !Modifier.isPublic(it.modifiers) && !Modifier.isProtected(it.modifiers)
        }
    }

    // D20: the salvage runs in the helper, never in the old box — the helper's own argv composer
    //     names the old box only through its volume, and execs only in the helper's own container
    def "D20: the salvage helper's commands name the kept box by its volume alone"() {
        given:
        def code = RepoSourceTree.code(RepoSourceTree.repoRoot().resolve(HELPER_COMMANDS).toFile())

        expect:
        !(code =~ /\bcontainerName\s*\(|\bguardName\s*\(|\bnetworkName\s*\(/)
        code =~ /\bvolumeName\s*\(\s*kept\s*\)/
        code =~ /\bsalvageHelperName\s*\(/
    }

    // The detector over seeded lines: a call is found, a commented one is not.
    def "the detector finds a seeded reach and leaves a commented one alone: #line"() {
        expect:
        (RepoSourceTree.codeOnly(line) =~ shape).find() == found

        where:
        line | shape || found
        'materializer.reattach(name, inspect, branch, pin);' | /\breattach\s*\(/ || true
        '// materializer.reattach(name, inspect, branch, pin);' | /\breattach\s*\(/ || false
        'return new KeptBox(docker, name, true);' | /\bnew\s+KeptBox\s*\(/ || true
        'docker.run(List.of("start", name));' | /List\.of\(\s*"start"/ || true
        'new KeptBoxes (docker).find(selector)' | /\bnew\s+KeptBoxes\s*\(/ || true
    }
}
