package com.github.oinsio.gnomish.adapter.git

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of tighten-spec-contract (design D13, amended 2026-10-13): the runner's typed entry for a ref
 * transaction hands the script to {@code git update-ref --stdin} — the refs land together on a real
 * repository, a refused precondition lands none, and a working directory that does not exist is
 * answered the way every other command's is.
 *
 * <p>FR5 of fix-torn-pair-read (design D4): what git does with a ref the transaction only verifies,
 * on a real repository of the reftable backend, which the fixture asserts.
 */
class GitProcessRunnerRefTransactionSpec extends Specification implements BareGitRepoFixture {

    /** The ref a transaction verifies: a task's register, by its owner's spelling. */
    static final String REGISTER = FactoryRegisterRefs.of('T-1').name()

    @TempDir
    Path tempDir

    def "FR13: the script reaches git on standard input, and both refs land"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commit(repo, 'a.txt', 'first')
        def head = currentHead(repo)

        when:
        def result = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update('refs/heads/one', head, null),
            new RefTransaction.Update('refs/heads/two', head, null),
        ]))

        then:
        result.exitCode() == 0
        gitOutput(repo, 'rev-parse', 'refs/heads/one') == head
        gitOutput(repo, 'rev-parse', 'refs/heads/two') == head
    }

    def "FR13: a refused compare-and-swap on one ref lands neither, and says so"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commit(repo, 'a.txt', 'first')
        def head = currentHead(repo)

        when:
        def result = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update('refs/heads/one', head, null),
            new RefTransaction.Update('refs/heads/two', head, '0' * 39 + '1'),
        ]))

        then:
        result.exitCode() != 0
        !result.stderr().isBlank()
        gitExitCode(repo, 'rev-parse', '--verify', '--quiet', 'refs/heads/one') != 0
    }

    def "a working directory that does not exist is git's own 128, as for every command"() {
        when:
        def result = new GitProcessRunner().run(tempDir.resolve('missing'), new RefTransaction([
            new RefTransaction.Update('refs/heads/one', '1' * 40, null)
        ]))

        then:
        result.exitCode() == 128
        result.stderr().contains('cwd does not exist')
    }

    def "FR5: an update lands when the verified ref names the commit, and the verified ref stays"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commit(repo, 'a.txt', 'first')
        def first = currentHead(repo)
        commit(repo, 'b.txt', 'second')
        def second = currentHead(repo)
        gitOutput(repo, 'update-ref', REGISTER, first)

        when:
        def result = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update('refs/heads/one', second, null)
        ], [
            new RefTransaction.Verification.Names(REGISTER, first)
        ]))

        then:
        result.exitCode() == 0
        gitOutput(repo, 'rev-parse', 'refs/heads/one') == second
        gitOutput(repo, 'rev-parse', REGISTER) == first
    }

    def "FR5: nothing lands when the verified ref #state"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commit(repo, 'a.txt', 'first')
        def first = currentHead(repo)
        commit(repo, 'b.txt', 'second')
        def second = currentHead(repo)
        if (exists) {
            gitOutput(repo, 'update-ref', REGISTER, second)
        }

        when:
        def result = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update('refs/heads/one', second, null)
        ], [
            new RefTransaction.Verification.Names(REGISTER, first)
        ]))

        then:
        result.exitCode() != 0
        result.stderr().contains(REGISTER)
        !refExists(repo, 'refs/heads/one')
        refExists(repo, REGISTER) == exists

        where:
        state | exists
        'names another commit' | true
        'does not exist' | false
    }

    def "FR5: an absence check passes on an absent ref and creates none (#format)"() {
        given:
        def repo = tempDir.resolve(format)
        repo.toFile().mkdirs()
        gitOutput(repo, 'init', "--object-format=${format}")
        assert gitOutput(repo, 'rev-parse', '--show-ref-format') == 'reftable'
        commit(repo, 'a.txt', 'first')
        def head = currentHead(repo)
        assert head.length() == width

        when:
        def result = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update('refs/heads/one', head, null)
        ], [
            new RefTransaction.Verification.Absent(REGISTER, head)
        ]))

        then:
        result.exitCode() == 0
        gitOutput(repo, 'rev-parse', 'refs/heads/one') == head
        !refExists(repo, REGISTER)

        where:
        format | width
        'sha1' | 40
        'sha256' | 64
    }

    def "FR5: an absence check refuses the whole transaction when the ref exists"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commit(repo, 'a.txt', 'first')
        def head = currentHead(repo)
        gitOutput(repo, 'update-ref', REGISTER, head)

        when:
        def result = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update('refs/heads/one', head, null)
        ], [
            new RefTransaction.Verification.Absent(REGISTER, head)
        ]))

        then:
        result.exitCode() != 0
        result.stderr().contains(REGISTER)
        !refExists(repo, 'refs/heads/one')
        gitOutput(repo, 'rev-parse', REGISTER) == head
    }

    private boolean refExists(Path repo, String ref) {
        gitExitCode(repo, 'rev-parse', '--verify', '--quiet', ref) == 0
    }
}
