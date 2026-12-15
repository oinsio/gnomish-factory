package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D17 as amended and D18 of harden-verification-integrity, the single-owner row "Free-space
 * probe": the container runtime's free space is read by one owner, the Docker adapter of {@code
 * RuntimeDiskProbe}, and every box creation asks it before its first object.
 *
 * <p>Three shapes, over every module's production sources, comments stripped: the {@code df} argv is
 * spelled in one file, {@code DockerRuntimeDiskProbe} (the row's grep gate); no file reads free space
 * through the JDK (the host's file system is not the runtime's storage, and a second reader would be a
 * second judge); and the commands that create a box's objects — network, volume, seed clone,
 * container — are issued by one file, {@code ContainerMaterializer}, where the free-space ask comes
 * first, so no creation path bypasses it. Each named file is asserted reached, so a moved file fails
 * instead of widening the gate.
 *
 * <p>The failed-round gate's probe (D17 as amended 2026-12-04) has no escape hatch in production: the
 * engine's ports are built in one file, which names the probe of the run's sandboxed pieces or the
 * host's none, and those pieces in one file, which hands them its environments' probe; the shorter
 * {@code EnginePorts} constructors that default it to none serve specs only.
 *
 * <p>FR14, FR15 of harden-verification-integrity.
 */
class RuntimeDiskProbeOwnerSpec extends Specification {

    private static final String SANDBOX = 'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/'

    private static final String PROBE = SANDBOX + 'DockerRuntimeDiskProbe.java'

    private static final String MATERIALIZER = SANDBOX + 'ContainerMaterializer.java'

    private static final String ASSEMBLER = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/RunAssembler.java'

    // The container run's rounds, split out of ContainerRunSupport: the one builder of the sandboxed pieces
    private static final String SUPPORT = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerRounds.java'

    private static final String CREATIONS = /DockerCommands\.(createNetwork|createVolume|runContainer|seedClone)\s*\(/

    def "FR14, D18: the df argv is spelled in one production file, the runtime's free-space probe"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, the owner among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.any { RepoSourceTree.relative(it) == PROBE }

        when:
        def spellers = sources.findAll {
            (RepoSourceTree.code(it) =~ /"df[\s"]/).find()
        }
        .collect { RepoSourceTree.relative(it) }

        then:
        spellers == [PROBE]
    }

    def "FR14, D18: no production file reads free space through the JDK"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect:
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.findAll {
            (RepoSourceTree.code(it) =~ /\bgetUsableSpace\s*\(|\bgetFreeSpace\s*\(|\bgetTotalSpace\s*\(|\bFileStore\b|\bstatvfs\b/).find()
        }.isEmpty()
    }

    def "FR14, D17: a box's objects are created in one file, after its free-space ask"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached the materializer'
        sources.any { RepoSourceTree.relative(it) == MATERIALIZER }

        when:
        def creators = sources.findAll {
            (RepoSourceTree.code(it) =~ CREATIONS).find()
        }
        .collect { RepoSourceTree.relative(it) }
        def code = RepoSourceTree.code(sources.find {
            RepoSourceTree.relative(it) == MATERIALIZER
        })
        def firstCreation = (code =~ CREATIONS).with {
            it.find() ? it.start() : -1
        }

        then:
        creators == [MATERIALIZER]
        code.indexOf('headroom.require(') >= 0
        code.indexOf('headroom.require(') <firstCreation
    }

    def "FR15, D17 as amended 2026-12-04: the one production engine port bundle names its probe, from the run's pieces"() {
        given:
        def sources = RepoSourceTree.productionSources()
        def code = { String path ->
            RepoSourceTree.code(sources.find {
                RepoSourceTree.relative(it) == path
            })
        }

        expect: 'the scan reached both owners'
        sources.any { RepoSourceTree.relative(it) == ASSEMBLER }
        sources.any { RepoSourceTree.relative(it) == SUPPORT }

        and: 'the engine ports are built in one production file, which names the probe: the pieces\' or none'
        sources.findAll {
            RepoSourceTree.code(it).contains('new EnginePorts(')
        }.collect { RepoSourceTree.relative(it) } == [ASSEMBLER]
        code(ASSEMBLER).contains('sandbox == null ? RuntimeDiskProbe.noRuntime() : sandbox.diskProbe()')

        and: 'the sandboxed pieces are built in one production file, which hands them its environments\' probe'
        sources.findAll {
            RepoSourceTree.code(it).contains('new SandboxRunPieces(')
        }.collect { RepoSourceTree.relative(it) } == [SUPPORT]
        code(SUPPORT).contains('environments.diskProbe()')
    }

    def "the detector finds a seeded spelling and leaves a commented one alone: #line"() {
        expect:
        (RepoSourceTree.codeOnly(line) =~ /"df[\s"]/).find() == found

        where:
        line | found
        'static final String S = "df -P -k /x";' | true
        'List.of("df", "-P")' | true
        '// static final String S = "df -P -k /x";' | false
        'String s = "dfx";' | false
    }
}
