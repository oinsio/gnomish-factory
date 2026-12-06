package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import spock.lang.TempDir

/**
 * The host adapter passes the shared {@link SealedTreeContractSpec} (design D7 of
 * harden-verification-integrity), and additionally: every entry of the sealed directory is at mode
 * 0555 in the host scratch area; a seal before materialize is refused; and the scratch area's
 * teardown removes a sealed directory with it.
 *
 * <p>Implements FR1, NFR-S1, NFR-R1 of harden-verification-integrity.
 */
// Scenario: verification/sealed-assets / The law directory holds exactly the law tree
// Scenario: verification/sealed-assets / Write to the law dir fails
class HostSealedTreeContractSpec extends SealedTreeContractSpec {

    @TempDir
    Path workingCopy

    @Override
    protected TaskExecutionEnvironment arrange() {
        def e = host()
        e.materialize('task/sealed', null)
        e
    }

    private HostTaskExecutionEnvironment host() {
        new HostTaskExecutionEnvironment(workingCopy, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
    }

    def "NFR-S1: every entry of the sealed directory is at mode 0555, in the scratch area"() {
        when:
        def dir = sealed()
        def entries = Files.walk(Path.of(dir.path())).withCloseable {
            it.toList()
        }

        then:
        dir.path() == Path.of(env.scratchRoot()).resolve(LawDir.NAME).toAbsolutePath().toString()
        entries.size() == 10 // the directory itself, three subdirectories and six files
        entries.every {
            PosixFilePermissions.toString(Files.getPosixFilePermissions(it)) == 'r-xr-xr-x'
        }
    }

    def "a seal before materialize is refused"() {
        when:
        host().sealTree(SealedTree.of(TREE))

        then:
        thrown(IllegalStateException)
    }

    def "NFR-R1: dispose removes the scratch area with its sealed directory"() {
        given:
        def dir = Path.of(sealed().path())
        def scratch = Path.of(env.scratchRoot())

        when:
        env.dispose()

        then:
        !Files.exists(dir)
        !Files.exists(scratch)
    }

    def "NFR-R1: a re-seal replaces a sealed directory whose link was planted, without following it"() {
        given: 'the law directory replaced by a link to a directory outside the scratch area'
        def outside = Files.createDirectories(workingCopy.resolve('outside'))
        Files.writeString(outside.resolve('kept'), 'kept')
        def e = arrange()
        env = e
        Files.createSymbolicLink(Path.of(e.scratchRoot()).resolve(LawDir.NAME), outside)

        when:
        def dir = sealed()

        then: 'the link is gone, the tree sealed in its place, and the outside directory untouched'
        !Files.isSymbolicLink(Path.of(dir.path()))
        Files.readString(outside.resolve('kept')) == 'kept'
        PosixFilePermissions.toString(Files.getPosixFilePermissions(outside)) != 'r-xr-xr-x'
    }
}
