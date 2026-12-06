package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.domain.branch.TipRelation
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of tighten-spec-contract (design D13, amended 2026-10-13): every move of the task branch and
 * its register is one ref transaction — a closing commit lands both, an admitted gnome range moves the branch alone, an adoption of
 * origin's line moves the branch with origin's observed register (FR20 of
 * harden-verification-integrity, D24). Over the port, the transaction each write
 * sends; over a real repository, that a refused compare-and-swap moves neither ref.
 */
class FactoryRegisterSpec extends Specification implements BareGitRepoFixture {

    private static final Path CLONE = Path.of('/clone')
    private static final String NEW = '1' * 40
    private static final String OLD = '2' * 40
    private static final String ORIGIN = '3' * 40
    private static final String REGISTER = '4' * 40

    @TempDir
    Path tempDir

    def "FR13, FR19: a closing commit moves the branch and the register, each under the value the reading gave"() {
        given:
        def git = new ScriptedGit().answer(['update-ref'], 0)
        def reading = reading(new TipRelation.AboveRegister(REGISTER, OLD))

        when:
        def result = new FactoryRegister(git).close(CLONE, 'T-1', NEW, reading, JudgedRange.hostUndefended(reading))

        then:
        result.exitCode() == 0
        git.calls(['update-ref'])*.argv == [
            [
                'update-ref',
                '--stdin',
                'start',
                "update refs/heads/gnomish/T-1 ${NEW} ${OLD}".toString(),
                "update refs/gnomish-factory/T-1 ${NEW} ${REGISTER}".toString(),
                'prepare',
                'commit'
            ]
        ]
    }

    def "FR19: a branch's first closing commit expects its register not to exist"() {
        given:
        def git = new ScriptedGit().answer(['update-ref'], 0)
        def reading = new FactoryRegisterRead.RegisterReading(
                OLD, Optional.empty(), new TipRelation.NoRegister('refs/gnomish-factory/T-1', OLD, false))

        when:
        new FactoryRegister(git).close(CLONE, 'T-1', NEW, reading, JudgedRange.hostUndefended(reading))

        then:
        git.calls(['update-ref'])*.argv*.get(4) == [
            "update refs/gnomish-factory/T-1 ${NEW} ${'0' * 40}".toString()
        ]
    }

    def "FR18, FR19: a closing commit is refused before git runs — #why"() {
        given:
        def git = new ScriptedGit().answer(['update-ref'], 0)
        def reading = reading(relation)

        when:
        new FactoryRegister(git).close(CLONE, 'T-1', NEW, reading, judged.call(reading))

        then:
        thrown(IllegalStateException)
        git.calls(['update-ref']).isEmpty()

        where:
        why | relation | judged
        'the range was refused' | new TipRelation.AboveRegister(REGISTER, OLD) | { r ->
            JudgedRange.refused(r)
        }
        'the judgement is for another reading' | new TipRelation.AboveRegister(REGISTER, OLD) | { r ->
            JudgedRange.hostUndefended(FactoryRegisterSpec.reading(new TipRelation.AtRegister()))
        }
        'the pair diverged' | new TipRelation.Diverged(REGISTER, OLD) | { r ->
            JudgedRange.hostUndefended(r)
        }
    }

    def "FR19: an admitted gnome range moves the branch alone, the register verified unmoved"() {
        given:
        def git = new ScriptedGit().answer(['update-ref'], 0)

        when:
        new FactoryRegister(git).advance(CLONE, 'T-1', NEW, reading(new TipRelation.AboveRegister(REGISTER, OLD)))

        then:
        git.calls(['update-ref'])*.argv == [
            [
                'update-ref',
                '--stdin',
                'start',
                "update refs/heads/gnomish/T-1 ${NEW} ${OLD}".toString(),
                "update refs/gnomish-factory/T-1 ${REGISTER} ${REGISTER}".toString(),
                'prepare',
                'commit'
            ]
        ]
    }

    def "FR19: a gnome range is not admitted onto a pair that is not at or above its register — #why"() {
        given:
        def git = new ScriptedGit().answer(['update-ref'], 0)

        when:
        new FactoryRegister(git).advance(CLONE, 'T-1', NEW, reading)

        then:
        thrown(IllegalStateException)
        git.calls(['update-ref']).isEmpty()

        where:
        why | reading
        'diverged' | reading(new TipRelation.Diverged(REGISTER, OLD))
        'no register' | new FactoryRegisterRead.RegisterReading(OLD, Optional.empty(), new TipRelation.NoRegister('r', OLD, false))
    }

    def "FR13, FR19, FR20: adopting origin's observed line names both expected values from the clone's reading"() {
        given: 'the clone registered an ancestor of origin\'s register'
        def git = new ScriptedGit().answer(['merge-base'], 0).answer(['update-ref'], 0)
        def local = new FactoryRegisterRead.RegisterReading(
                OLD, Optional.of(new RegisteredCommit(REGISTER)), new TipRelation.AboveRegister(REGISTER, OLD))

        when:
        new FactoryRegister(git).adopt(
                CLONE, 'T-1', local, new OriginObservation.Observed(NEW, Optional.of(ORIGIN)),
                DivergenceOutcome.BEHIND)

        then: 'origin\'s observed values, never a tracking name, and the register only forward'
        git.calls(['rev-parse']).isEmpty()
        git.calls(['merge-base'])*.argv == [
            [
                'merge-base',
                '--is-ancestor',
                REGISTER,
                ORIGIN
            ]
        ]
        git.calls(['update-ref'])*.argv == [
            [
                'update-ref',
                '--stdin',
                'start',
                "update refs/heads/gnomish/T-1 ${NEW} ${OLD}".toString(),
                "update refs/gnomish-factory/T-1 ${ORIGIN} ${REGISTER}".toString(),
                'prepare',
                'commit'
            ]
        ]
    }

    // Scenario: git/git-task-persistence / Branch and register land together
    def "FR13: on a real clone, a refused compare-and-swap moves neither ref, a held one moves both"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, 'T-1')
        def first = currentHead(repo)
        commit(repo, 'b.txt', 'second')
        def second = currentHead(repo)
        def runner = new GitProcessRunner()
        assert runner.run(repo, 'update-ref', 'refs/heads/gnomish/T-1', first).exitCode() == 0
        assert runner.run(repo, 'update-ref', 'refs/gnomish-factory/T-1', first).exitCode() == 0

        when: 'the branch is expected somewhere it is not'
        def stale = new FactoryRegisterRead.RegisterReading(second, Optional.of(new RegisteredCommit(first)), new TipRelation.AboveRegister(first, second))
        def refused = new FactoryRegister(runner).close(repo, 'T-1', second, stale, JudgedRange.hostUndefended(stale))

        then:
        refused.exitCode() != 0
        gitOutput(repo, 'rev-parse', 'refs/heads/gnomish/T-1') == first
        gitOutput(repo, 'rev-parse', 'refs/gnomish-factory/T-1') == first

        when: 'the expectation holds'
        def read = new FactoryRegisterRead(runner).at(repo, 'T-1', 'refs/heads/gnomish/T-1')
        def landed = new FactoryRegister(runner).close(repo, 'T-1', second, read, JudgedRange.hostUndefended(read))

        then:
        landed.exitCode() == 0
        gitOutput(repo, 'rev-parse', 'refs/heads/gnomish/T-1') == second
        gitOutput(repo, 'rev-parse', 'refs/gnomish-factory/T-1') == second
    }

    static FactoryRegisterRead.RegisterReading reading(TipRelation relation) {
        new FactoryRegisterRead.RegisterReading(OLD, Optional.of(new RegisteredCommit(REGISTER)), relation)
    }
}
