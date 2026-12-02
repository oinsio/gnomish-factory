package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.domain.branch.TipRelation
import java.nio.file.Path
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR19 of harden-verification-integrity (design D23; {@code lock-scope.md}, "Writers from different
 * processes"): two closing writers of one pair, on real threads and one real clone. Each reads the
 * pair, writes its commit as an object (no lock), and offers the one ref transaction both share; the
 * transaction's compare-and-swap on both expected values decides. One lands; the other moves neither
 * ref, reads the pair again — which now stands on the winner's commit — and lands on top of it, so
 * no write is lost and the register never names a commit its branch has left.
 */
class PairWriteRaceSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'T-1'
    static final String HEAD = 'refs/heads/gnomish/T-1'
    static final String REGISTER = 'refs/gnomish-factory/T-1'

    @TempDir
    Path tempDir

    def "FR19: of two closing writers that read one pair, one lands and the other reads the pair again and lands on it"() {
        given: 'a registered task branch'
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def runner = new GitProcessRunner()
        def base = currentHead(repo)
        assert runner.run(repo, 'update-ref', HEAD, base).exitCode() == 0
        assert runner.run(repo, 'update-ref', REGISTER, base).exitCode() == 0
        def barrier = new CyclicBarrier(2)
        def lost = new AtomicInteger()

        when: 'both writers read the pair, build a commit on its tip, and meet at the transaction'
        def writers = (1..2).collect { n ->
            Thread.ofVirtual().start {
                def first = true
                while (true) {
                    def reading = new FactoryRegisterRead(runner).at(repo, TASK, HEAD)
                    assert reading.relation() instanceof TipRelation.AtRegister
                    def commit = closingOn(runner, repo, reading.tip(), "gnomish: writer ${n}")
                    if (first) {
                        barrier.await(30, TimeUnit.SECONDS)
                        first = false
                    }
                    def result = new FactoryRegister(runner).close(repo, TASK, commit, reading, JudgedRange.nothingAbove(reading))
                    if (result.exitCode() == 0) {
                        return
                    }
                    lost.incrementAndGet()
                }
            }
        }
        writers*.join(60_000)

        then: 'exactly one transaction was lost, and the loser landed after reading the pair again'
        writers.every { !it.alive }
        lost.get() == 1
        def tip = gitOutput(repo, 'rev-parse', HEAD)
        gitOutput(repo, 'rev-parse', REGISTER) == tip
        gitOutput(repo, 'rev-list', '--count', base + '..' + tip) == '2'
        gitOutput(repo, 'log', '--format=%s', base + '..' + tip).readLines().toSorted() ==
                [
                    'gnomish: writer 1',
                    'gnomish: writer 2'
                ]
    }

    private static String closingOn(GitProcessRunner runner, Path repo, String tip, String subject) {
        def tree = runner.run(repo, 'rev-parse', tip + '^{tree}').stdout().forParsing().strip()
        runner.run(repo, '-c', 'user.email=f@b.c', '-c', 'user.name=f', 'commit-tree', tree, '-p', tip, '-m', subject)
                .stdout().forParsing().strip()
    }
}
