package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D22 of model-task-run-aggregate, the {@code ContainerEnvironmentDisposal} row of the
 * single-owner table (task 13.1; FR21): one component says whether a box is gone. Every removal of a
 * box goes through it and answers a {@code Disposal}, judged by what the runtime still lists, so no
 * other file of the build spells a removal of a container, a volume or a network of
 * {@code DockerCommands} unless it is listed below with its reason. The owner is constructed only
 * by its consumers of D12: the run's own box, a kept box, the sweep and the box inventory's removal
 * (task 13.2, D21).
 *
 * <p>A text scan of every production source, comments stripped, that asserts it reached the whole
 * tree and every listed file, so a moved file fails instead of widening the gate.
 *
 * <p>FR21, G10 of model-task-run-aggregate.
 */
class BoxDisposalOwnerSpec extends Specification {

    private static final String ENV = 'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/'

    /** The one owner of "is the box gone". */
    private static final String OWNER = ENV + 'ContainerEnvironmentDisposal.java'

    /** Every file that may spell a removal command of {@code DockerCommands}, and why it may. */
    private static final Map<String, String> REMOVERS = [
        (OWNER): 'the owner: removes the four objects of a box and answers what the runtime still lists',
        (ENV + 'DockerCommands.java'): 'the declaration of the removal commands',
        (ENV + 'SandboxLifecycleActions.java'):
        'the sweep removes a guard, a seed helper, a salvage helper, a probe or an unrecognized object by '
        + 'its own name: each shares its key with a box that must not go with it, and a refused removal is '
        + 'that object\'s verdict',
    ]

    /** The one file that removes a container that is no object of a box, and why. */
    private static final Map<String, String> HELPER_REMOVER = [
        (ENV + 'SalvageHelperCommands.java'):
        'the salvage helper is a container of its own over a kept box\'s volume, removed by its name, not a box',
    ]

    /** The consumers of the owner (D12): each constructs it over its own docker client. */
    private static final Map<String, String> CONSTRUCTORS = [
        (ENV + 'ContainerTaskExecutionEnvironment.java'): 'the disposal of the box the environment created',
        (ENV + 'KeptBox.java'): 'the disposal of a box an earlier process kept, after its settlement',
        (ENV + 'SandboxLifecycleSweep.java'): 'the sweep\'s and the aged reaper\'s disposal of a key\'s boxes',
        (ENV + 'DockerBoxInventory.java'): 'the operator\'s removal of whole boxes, gnomish boxes rm (D21)',
    ]

    private static final Map<String, List<String>> ALLOWED = [
        (/\bremoveContainer\s*\(/): REMOVERS.keySet().toList() + HELPER_REMOVER.keySet().toList(),
        (/\bremoveVolume\s*\(/): REMOVERS.keySet().toList(),
        (/\bremoveNetwork\s*\(/): REMOVERS.keySet().toList(),
        (/\bnew\s+ContainerEnvironmentDisposal\s*\(/): CONSTRUCTORS.keySet().toList(),
    ]

    // FR21, D22: one owner of "is the box gone"; a removal elsewhere would answer nothing
    def "D22: only the owner and the listed files spell #shape"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def relative = sources.collect { RepoSourceTree.relative(it) }
        def spelling = sources.findAll { RepoSourceTree.code(it) =~ shape }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        expect: 'the scan reached the whole production tree and every listed file'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        relative.containsAll(REMOVERS.keySet() + HELPER_REMOVER.keySet() + CONSTRUCTORS.keySet())

        and: 'every listed file still spells the shape, and no other file does'
        spelling == allowed.sort()

        where:
        shape << ALLOWED.keySet().toList()
        allowed = ALLOWED[shape]
    }

    def "D22: the owner answers a disposal, and writes its disposed line only when the box is gone"() {
        given:
        def code = RepoSourceTree.code(RepoSourceTree.repoRoot().resolve(OWNER).toFile())

        expect:
        code =~ /\bDisposal\s+dispose\s*\(\s*BoxName\b/
        code =~ /\bList<Disposal>\s+disposeEach\s*\(/
        (code =~ /"container environment \{\} disposed"/).size() == 1
    }

    // The detector over seeded lines: a call is found, a commented one is not.
    def "the detector finds a seeded removal and leaves a commented one alone: #line"() {
        expect:
        (RepoSourceTree.codeOnly(line) =~ shape).find() == found

        where:
        line | shape || found
        'docker.run(DockerCommands.removeVolume(name));' | /\bremoveVolume\s*\(/ || true
        '// docker.run(DockerCommands.removeVolume(name));' | /\bremoveVolume\s*\(/ || false
        'new ContainerEnvironmentDisposal (docker).dispose(box);' | /\bnew\s+ContainerEnvironmentDisposal\s*\(/ || true
    }
}
