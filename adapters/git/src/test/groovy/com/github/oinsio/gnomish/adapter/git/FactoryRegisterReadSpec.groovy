package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, FR2, NFR-S1 of fix-torn-pair-read (design D1): a reading of a task's branch and its register
 * returns two values that the ref store held at one moment, and it answers that a ref is absent only
 * when git said so. The repositories are real and on the reftable backend. Answers that no real
 * repository can be asked for are scripted over the runner's port.
 */
class FactoryRegisterReadSpec extends Specification implements PlumbingCommitFixture, PairMoveFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String REGISTER = FactoryRegisterRefs.of(TASK).name()
    static final Path CLONE = Path.of('/clone')
    static final String ID = 'a' * 40

    @TempDir
    Path tempDir

    // FR1: the transaction lands after the reader's first git call, whichever call that is, and so
    //     before any second one. Both pairs are sound, so a pair that is neither of them is a mix.
    // Scenario: git/git-task-persistence / A closing commit landing during a reading splits no pair
    def "FR1: a transaction that moves both refs after the reader's first git call splits no pair"() {
        given: 'a clone on reftable whose branch stands one gnome commit above its register'
        def real = new GitProcessRunner()
        def repo = initTaskWorkingRepo(tempDir, TASK)
        assert gitOutput(repo, 'rev-parse', '--show-ref-format') == 'reftable'
        def registered = currentHead(repo)
        def gnome = plumbCommit(repo, registered, 'wip: progress')
        movePair(repo, TASK, gnome, registered)

        and: 'another writer that lands a closing commit on that tip and registers it'
        def closing = plumbCommit(repo, gnome, 'gnomish: closing commit')
        def racing = ActsAfterGitCall.first(real) {
            movePair(repo, TASK, closing, closing)
        }

        and: 'the two pairs the ref store ever held, as tip and register, with their relations'
        def before = [gnome, registered]
        def after = [closing, closing]
        def relations = [(before): new TipRelation.AboveRegister(registered, gnome), (after): new TipRelation.AtRegister()]

        when:
        def reading = new FactoryRegisterRead(racing).at(repo, TASK, HEAD)
        def pair = [
            reading.tip(),
            reading.registered().map {
                it.id()
            }.orElse(null)
        ]

        then: 'the transaction did land during the reading'
        racing.hasActed()
        [
            gitOutput(repo, 'rev-parse', HEAD),
            gitOutput(repo, 'rev-parse', REGISTER)
        ] == after

        and: 'the reading is one of the two whole pairs, with the relation of that pair'
        pair in [before, after]
        reading.relation() == relations[pair]
    }

    // FR1: `show-ref` matches a pattern against the end of every ref name, so it prints both
    //     decoys. They sort after the real refs in the store's order, and the reading must not take
    //     the last line it sees.
    // Scenario: git/git-task-persistence / A ref whose name only ends like the task's is not read
    def "FR1: a ref whose name only ends like the task's branch or register is not read"() {
        given: 'a pair, and two other refs whose names end with the full names of the pair'
        def real = new GitProcessRunner()
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def registered = currentHead(repo)
        def gnome = plumbCommit(repo, registered, 'wip: progress')
        movePair(repo, TASK, gnome, registered)
        def other = plumbCommit(repo, registered, 'someone else')
        gitOutput(repo, 'update-ref', 'refs/keep/' + HEAD, other)
        gitOutput(repo, 'update-ref', 'refs/keep/' + REGISTER, other)

        when:
        def reading = new FactoryRegisterRead(real).at(repo, TASK, HEAD)

        then:
        reading.tip() == gnome
        reading.registered().get().id() == registered

        when: 'the register itself is gone and only the ref that ends like it is left'
        gitOutput(repo, 'update-ref', '-d', REGISTER)

        then: 'the other ref does not stand in for it'
        new FactoryRegisterRead(real).at(repo, TASK, HEAD).registered().isEmpty()

        when: 'the branch itself is gone too'
        gitOutput(repo, 'checkout', '-q', '--detach')
        gitOutput(repo, 'update-ref', '-d', HEAD)
        new FactoryRegisterRead(real).at(repo, TASK, HEAD)

        then:
        thrown(BranchTipUnavailableException)
    }

    def "FR2: a clone that holds the branch and no register answers an absent register"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def tip = currentHead(repo)

        when:
        def reading = new FactoryRegisterRead(new GitProcessRunner()).at(repo, TASK, HEAD)

        then:
        reading.tip() == tip
        reading.registered().isEmpty()
        gitExitCode(repo, 'rev-parse', '--verify', '--quiet', REGISTER) == 1
        reading.relation() == new TipRelation.NoRegister(REGISTER, tip, false)
    }

    // A caller located the branch before it asked, so a branch that is not there is a tip that did
    //     not resolve. It is never a reading.
    def "FR2: a clone without the branch answers no reading, with the register #register"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        gitOutput(repo, 'checkout', '-q', '--detach')
        gitOutput(repo, 'update-ref', '-d', HEAD)
        if (register == 'present') {
            gitOutput(repo, 'update-ref', REGISTER, currentHead(repo))
        }

        when:
        new FactoryRegisterRead(new GitProcessRunner()).at(repo, TASK, HEAD)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(HEAD)
        refused.message.contains("git show-ref exited ${exit} ")

        where:
        register | exit
        'present' | 0
        'absent' | 1
    }

    // Scenario: git/git-task-persistence / A failed read of the pair is not an absent register
    def "FR2: a directory that is no repository is unavailable, never an absent register"() {
        given:
        def plain = Files.createDirectories(tempDir.resolve('plain'))

        when:
        new FactoryRegisterRead(new GitProcessRunner()).at(plain, TASK, HEAD)

        then: "the refusal carries git's own account"
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref exited 128 ')
        refused.message.contains('not a git repository')
    }

    def "FR2: the register alone is absent only when git said so"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def plain = Files.createDirectories(tempDir.resolve('plain'))
        def reader = new FactoryRegisterRead(new GitProcessRunner())

        expect:
        reader.registered(repo, TASK).isEmpty()

        when:
        reader.registered(plain, TASK)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref exited 128 ')
        refused.message.contains('not a git repository')
    }

    // Git exits 128 for such a ref only when it was asked for (FactoryRegisterReadDamagedStoreSpec).
    //     The damage of one task's ref must not make every other task of the clone unavailable.
    def "FR1: a #kind of another task that names a missing object does not affect the reading"() {
        given: 'a pair whose branch stands above its register'
        def real = new GitProcessRunner()
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def registered = currentHead(repo)
        def gnome = plumbCommit(repo, registered, 'wip: progress')
        movePair(repo, TASK, gnome, registered)

        and: 'a ref of another task whose commit the clone has lost'
        def lost = plumbCommit(repo, registered, 'lost')
        gitOutput(repo, 'update-ref', broken, lost)
        Files.delete(repo.resolve('.git/objects').resolve(lost.take(2)).resolve(lost.drop(2)))
        assert gitExitCode(repo, 'show-ref', broken) == 128

        when:
        def reading = new FactoryRegisterRead(real).at(repo, TASK, HEAD)

        then: 'the pair is read whole'
        reading.tip() == gnome
        reading.registered().get().id() == registered
        reading.relation() == new TipRelation.AboveRegister(registered, gnome)

        where:
        kind | broken
        'branch' | TaskBranchRefs.head('T-2')
        'register' | FactoryRegisterRefs.of('T-2').name()
    }

    def "FR2: a register that names no commit is read as it stands, and the branch is not above it"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def tree = gitOutput(repo, 'rev-parse', 'HEAD^{tree}')
        gitOutput(repo, 'update-ref', REGISTER, tree)

        when:
        def reading = new FactoryRegisterRead(new GitProcessRunner()).at(repo, TASK, HEAD)

        then:
        reading.relation() == new TipRelation.Diverged(tree, currentHead(repo))
    }

    def "FR2: an answer that is not whole is unavailable, never an absent register: #answer"() {
        given:
        def git = new ScriptedGit().answer(['show-ref', HEAD, REGISTER], result).answer(['cat-file'], 1)

        when:
        new FactoryRegisterRead(git).at(CLONE, TASK, HEAD)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref')

        and: 'nothing was asked about a pair that was not read'
        git.calls().size() == 1

        where:
        answer | result
        'cut off before the exit' | GitCommandResult.of(0, "${ID} ${HEAD}\n", '', Termination.INTERRUPTED)
        'nothing at exit 0' | GitCommandResult.of(0, '', '')
        'a branch at exit 1' | GitCommandResult.of(1, "${ID} ${HEAD}\n", '')
        'a branch at exit 128' | GitCommandResult.of(128, "${ID} ${HEAD}\n", 'fatal: broken')
        'a short branch id' | GitCommandResult.of(0, "${ID.drop(1)} ${HEAD}\n${ID} ${REGISTER}\n", '')
        'a short register id' | GitCommandResult.of(0, "${ID} ${HEAD}\n${ID.drop(1)} ${REGISTER}\n", '')
        'a cut register name' | GitCommandResult.of(0, "${ID} ${HEAD}\n${ID} ${REGISTER.take(9)}", '')
        'a line without a name' | GitCommandResult.of(0, "${ID} ${HEAD}\n${ID}", '')
        'a name that was not asked for' | GitCommandResult.of(0, "${ID} ${HEAD}\n${ID} x${REGISTER}\n", '')
    }
}
