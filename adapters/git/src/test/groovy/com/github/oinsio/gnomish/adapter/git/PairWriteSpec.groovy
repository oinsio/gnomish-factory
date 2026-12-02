package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.StaleTipException
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR19 of harden-verification-integrity (design D23 rule 1): every write of a task's register is one
 * ref transaction naming the expected value of the branch and of the register, both from one reading
 * of the pair. A writer whose reading the register outran lands nothing — through the subprocess half
 * of the owner ({@link FactoryRegister}) and the bare-object half ({@link PairCommitWrite}) alike —
 * and lands once it reads the pair again. On a real clone.
 */
class PairWriteSpec extends Specification implements BareGitRepoFixture {

    static final String HEAD = 'refs/heads/gnomish/T-1'
    static final String REGISTER = 'refs/gnomish-factory/T-1'

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()

    Path repo

    /** A registered task branch, and a later commit the register is moved to under the writer's feet. */
    private String registeredPairAndAnAdvance() {
        repo = initTaskWorkingRepo(tempDir, 'T-1')
        def first = currentHead(repo)
        commit(repo, 'b.txt', 'second')
        def second = currentHead(repo)
        assert runner.run(repo, 'update-ref', HEAD, first).exitCode() == 0
        assert runner.run(repo, 'update-ref', REGISTER, first).exitCode() == 0
        second
    }

    private FactoryRegisterRead.RegisterReading read() {
        new FactoryRegisterRead(runner).at(repo, 'T-1', HEAD)
    }

    // Scenario: git/git-task-persistence / A register write that lost its reading lands nothing
    def "FR19: a closing commit whose reading the register outran moves neither ref, and lands on a new reading"() {
        given: 'a reading of the pair, then the register moved past it'
        def moved = registeredPairAndAnAdvance()
        def reading = read()
        def judged = JudgedRange.nothingAbove(reading)
        def tip = reading.tip()
        assert runner.run(repo, 'update-ref', REGISTER, moved).exitCode() == 0
        def closing = runner.run(repo, '-c', 'user.email=f@b.c', '-c', 'user.name=f', 'commit-tree',
                gitOutput(repo, 'rev-parse', tip + '^{tree}'), '-p', tip, '-m', 'gnomish: closing').stdout().forParsing().strip()

        when:
        def lost = new FactoryRegister(runner).close(repo, 'T-1', closing, reading, judged)

        then: 'neither the branch nor the register moved'
        lost.exitCode() != 0
        gitOutput(repo, 'rev-parse', HEAD) == tip
        gitOutput(repo, 'rev-parse', REGISTER) == moved

        when: 'the writer reads the pair again: the tip is no longer at or above the register'
        def again = read()

        then: 'the new reading names the pair as it is, and no closing commit is judged for it'
        again.registered().get().id() == moved
        !(again.relation() instanceof com.github.oinsio.gnomish.domain.branch.TipRelation.AtRegister)
    }

    // Scenario: git/git-task-persistence / A register write that lost its reading lands nothing
    def "FR19: a bare-object closing commit whose reading the register outran lands nothing"() {
        given:
        def moved = registeredPairAndAnAdvance()
        def reading = read()
        assert runner.run(repo, 'update-ref', REGISTER, moved).exitCode() == 0
        def objects = GitObjects.open(repo.resolve('.git'), tempDir.toAbsolutePath())
        def who = new CommitIdentity('f', 'f@b.c')
        def now = Instant.parse('2026-12-02T00:00:00Z')
        def draft = PairCommitWrite.Draft.of([
            new TreeEdit.PutFile('c.txt', 'c'.bytes)
        ], new CommitMetadata(who, now, who, now, 'm'))

        when:
        new PairCommitWrite(objects).land('T-1', draft, reading, JudgedRange.nothingAbove(reading))

        then:
        thrown(StaleTipException)
        gitOutput(repo, 'rev-parse', HEAD) == reading.tip()
        gitOutput(repo, 'rev-parse', REGISTER) == moved
    }

    def "FR18, FR19: a write is refused before git runs when its judgement or its form does not fit the reading"() {
        given:
        registeredPairAndAnAdvance()
        def reading = read()
        def objects = GitObjects.open(repo.resolve('.git'), tempDir.toAbsolutePath())
        def who = new CommitIdentity('f', 'f@b.c')
        def now = Instant.parse('2026-12-02T00:00:00Z')
        def draft = PairCommitWrite.Draft.of([], new CommitMetadata(who, now, who, now, 'm'))
        def tipBefore = gitOutput(repo, 'rev-parse', HEAD)

        when: 'a refused range offered to a writer other than the abort'
        new PairCommitWrite(objects).land('T-1', draft, reading, JudgedRange.refused(reading))

        then:
        thrown(IllegalStateException)
        gitOutput(repo, 'rev-parse', HEAD) == tipBefore

        when: 'the abort takes it'
        new PairCommitWrite(objects).landAbort('T-1', draft, reading, JudgedRange.refused(reading))

        then: 'the branch and the register both name the abort'
        gitOutput(repo, 'rev-parse', HEAD) != tipBefore
        gitOutput(repo, 'rev-parse', REGISTER) == gitOutput(repo, 'rev-parse', HEAD)

        when: 'a judgement made for a reading the pair no longer is'
        new PairCommitWrite(objects).land('T-1', draft, read(), JudgedRange.nothingAbove(reading))

        then:
        thrown(IllegalStateException)
    }
}
