package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * NFR-R3, design D10 and D18 of harden-verification-integrity (task 3.1): the daemon's live set has
 * one construction and a closed list of writers. It is built once per process, by the process's one
 * {@code ContainerSupports} component, and handed to every installation's box equipment; a name
 * enters it only where a box or a salvage helper is created, and leaves it only where one is
 * disposed or kept — the box creation ({@code ContainerTaskExecutionEnvironment}), the self-check's
 * keep ({@code SelfCheckedEnvironment}), the run's keep and the resume's settlement ({@code
 * KeptBoxSettlement}), and the salvage helper's owner ({@code SalvageHelpers}, {@code
 * SalvageHelper}).
 *
 * <p>The gate over every production source, comments stripped. The scan asserts it reached the
 * whole production tree and every allowlisted file.
 */
class LiveBoxesWriterBoundarySpec extends Specification {

    private static final String ENV = 'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/'

    private static final String SET = ENV + 'LiveBoxes.java'

    private static final Map<String, List<String>> ALLOWED = [
        // one set per process: the process's one container-supports component builds it
        (/\bnew\s+LiveBoxes\s*\(/): [
            'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerSupports.java',
            // the fixtures' stand-ins for a process: the box equipment a spec builds directly, and
            // the scripted daemon, which holds one set as the process does
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/sandbox/environment/BoxEquipmentFixture.groovy',
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/sandbox/environment/ScriptedSandboxDocker.groovy'
        ],
        // a name enters before a creation: a box's, or a salvage helper's
        (/\breserveBox\s*\(/): [
            SET,
            ENV + 'ContainerTaskExecutionEnvironment.java',
            ENV + 'SalvageHelpers.java'
        ],
        // a name leaves after a disposal or a keep, or when its creation did not go through
        (/\breleaseBox\s*\(/): [
            SET,
            ENV + 'ContainerTaskExecutionEnvironment.java',
            ENV + 'SelfCheckedEnvironment.java',
            ENV + 'KeptBoxSettlement.java',
            ENV + 'SalvageHelpers.java',
            ENV + 'SalvageHelper.java'
        ],
    ]

    def "NFR-R3, D18: only the named writers spell #shape"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def relative = sources.collect { RepoSourceTree.relative(it) }
        def spelling = sources.findAll { RepoSourceTree.code(it) =~ shape }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        expect: 'the scan reached the whole production tree and every allowlisted file'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        relative.containsAll(allowed + [SET])

        and: 'only the allowlisted files spell the shape'
        spelling == allowed.sort()

        where:
        shape << ALLOWED.keySet().toList()
        allowed = ALLOWED[shape]
    }

    // The detector over seeded lines: a call is found, a commented one is not.
    def "the detector finds a seeded write and leaves a commented one alone: #line"() {
        expect:
        (RepoSourceTree.codeOnly(line) =~ shape).find() == found

        where:
        line | shape || found
        'equipment.liveBoxes().reserveBox(minted);' | /\breserveBox\s*\(/ || true
        '// live.reserveBox(minted);' | /\breserveBox\s*\(/ || false
        'live.releaseBox (name);' | /\breleaseBox\s*\(/ || true
        'private final LiveBoxes live = new LiveBoxes();' | /\bnew\s+LiveBoxes\s*\(/ || true
    }
}
