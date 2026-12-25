package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.gitobjects.RefTables
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2 of fix-torn-pair-read (design D1, D11): a register that the clone holds and git does not print
 * is never answered as "no register", whether it is read alone or beside the task branch. The
 * repositories are real, on the reftable backend, and damaged as the table of design D1 lists it.
 */
class FactoryRegisterReadDamagedStoreSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String REGISTER = FactoryRegisterRefs.of(TASK).name()

    static final Map<String, Closure> READS = [
        registered: { FactoryRegisterRead read, Path repo ->
            read.registered(repo, TASK)
        },
        at: { FactoryRegisterRead read, Path repo ->
            read.at(repo, TASK, HEAD)
        }
    ]

    @TempDir
    Path tempDir

    private Path repo

    def setup() {
        repo = initTaskWorkingRepo(tempDir, TASK)
        assert gitOutput(repo, 'rev-parse', '--show-ref-format') == 'reftable'
    }

    // Scenario: git/git-task-persistence / A register that names a missing object is unavailable to every reader
    def "FR2: a register that names an object the clone does not hold is unavailable to #reader"() {
        given:
        loseCommitOf(repo, REGISTER)

        when:
        READS[reader].call(new FactoryRegisterRead(new GitProcessRunner()), repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('bad ref ' + REGISTER)

        where:
        reader << READS.keySet()
    }

    // Git prints nothing and exits 1 without a message for this store, as it does for a missing ref.
    // Scenario: git/git-task-persistence / A ref store that cannot be read is not an absent register
    def "FR2: a register in a store that git cannot open is unavailable to #reader"() {
        given:
        gitOutput(repo, 'update-ref', REGISTER, currentHead(repo))
        cutRefTablesInHalf(repo)
        def silent = new GitProcessRunner().run(repo, 'show-ref', REGISTER)
        assert silent.exitCode() == 1
        assert silent.stdout().forParsing().empty && silent.stderr().forParsing().empty

        when:
        READS[reader].call(new FactoryRegisterRead(new GitProcessRunner()), repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref exited 1 ')

        where:
        reader << READS.keySet()
    }

    // Git takes such a store for an empty one and calls every ref of it missing.
    // Scenario: git/git-task-persistence / A ref store that cannot be read is not an absent register
    def "FR2, FR12: a register in a store without its tables is unavailable to #reader when #kind"() {
        given:
        gitOutput(repo, 'update-ref', REGISTER, currentHead(repo))
        damage.call(repo.resolve('.git'))
        assert gitExitCode(repo, 'show-ref', '--exists', REGISTER) == 2

        when:
        READS[reader].call(new FactoryRegisterRead(new GitProcessRunner()), repo)

        then:
        thrown(BranchTipUnavailableException)

        where:
        [kind, damage, reader] << [
            [
                [
                    'the list of its tables is gone',
                    RefTables.&loseList
                ],
                [
                    'the list of its tables is empty',
                    RefTables.&emptyList
                ],
                [
                    'its directory is gone',
                    RefTables.&loseDirectory
                ]
            ],
            READS.keySet()
        ].combinations().collect { it.flatten() }
    }

    // The pass over the store stops at the damaged block, and the lookup of one ref goes round it. So
    //     the pair is unavailable, and the register alone is still read, with its right id.
    // Scenario: git/git-task-persistence / A ref store that cannot be read is not an absent register
    def "FR2: a register behind a damaged block #block is not absent to either reader"() {
        given:
        def held = currentHead(repo)
        gitOutput(repo, 'update-ref', REGISTER, held)
        damageRefBlockBefore(repo, REGISTER, block)
        assert gitExitCode(repo, 'show-ref', REGISTER) == 1: 'the damage does not stop a pass over the store'
        def reader = new FactoryRegisterRead(new GitProcessRunner())

        expect:
        reader.registered(repo, TASK).get().id() == held

        when:
        reader.at(repo, TASK, HEAD)

        then:
        thrown(BranchTipUnavailableException)

        where:
        block << [0, 1]
    }

    // Git prints the branch, skips the register without a message, and exits 0.
    // Scenario: git/git-task-persistence / A register that exists and was not printed is not absent
    def "FR2: a register that is a symbolic ref to nothing is unavailable to #reader"() {
        given:
        gitOutput(repo, 'symbolic-ref', REGISTER, 'refs/heads/nowhere')
        assert gitOutput(repo, 'show-ref', HEAD, REGISTER) == "${currentHead(repo)} ${HEAD}"

        when:
        READS[reader].call(new FactoryRegisterRead(new GitProcessRunner()), repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(REGISTER)
        refused.message.contains(says)

        where:
        reader | says
        'registered' | 'the ref exists and does not resolve'
        'at' | 'the register exists and was not printed'
    }

    // The lookup that says "it exists" sees a later state than the reading did, so the pair is read
    //     again and is taken whole from the second reading.
    def "FR2: a register created right after the pair was read is read with the branch of that moment"() {
        given: 'a writer that lands a closing commit and creates the register after the first git call'
        def closing = plumbCommit(repo, currentHead(repo), 'gnomish: closing commit')
        def racing = ActsAfterGitCall.first(new GitProcessRunner()) {
            gitOutput(repo, 'update-ref', HEAD, closing)
            gitOutput(repo, 'update-ref', REGISTER, closing)
        }

        when:
        def reading = new FactoryRegisterRead(racing).at(repo, TASK, HEAD)

        then:
        racing.hasActed()
        reading.tip() == closing
        reading.registered().get().id() == closing
    }

    // The two readers differ here, and neither answers "no register" (design D1).
    def "FR2: a register that names no commit is refused by a reading of the register alone"() {
        given:
        gitOutput(repo, 'update-ref', REGISTER, gitOutput(repo, 'rev-parse', 'HEAD^{tree}'))

        when:
        new FactoryRegisterRead(new GitProcessRunner()).registered(repo, TASK)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(REGISTER)
        refused.message.contains('expected commit type')
    }

    // `rev-parse` of the register's name would answer the tag's commit.
    def "FR2: a tag that carries the register's full name is not the registered commit"() {
        given:
        gitOutput(repo, 'tag', REGISTER, currentHead(repo))

        expect:
        new FactoryRegisterRead(new GitProcessRunner()).registered(repo, TASK).isEmpty()
        new FactoryRegisterRead(new GitProcessRunner()).at(repo, TASK, HEAD).registered().isEmpty()
    }
}
