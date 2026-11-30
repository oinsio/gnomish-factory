package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.gittransfer.GitTransfer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R6 of harden-verification-integrity (design D21, "Step sequence across processes"; {@code
 * lock-scope.md}, "Writers from different processes"): two imports of one box's {@code HEAD} — two
 * resumes, or a resume beside a revocation — write objects without a lock, and the ref transaction
 * is the first and only lock they share. Both are held at the merge until both have read the branch,
 * so both decide on the same tip: one lands, the other loses the compare-and-swap, reads again and
 * finds the winner's trailer — it owes nothing, and the branch carries one salvage commit.
 */
class SalvageImportRaceSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'RACE-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)

    @TempDir
    Path tempDir

    /** The real runner, holding each caller at its merge until both callers reached theirs. */
    static final class MergeGate implements GitRunner {

        final GitProcessRunner real = new GitProcessRunner()
        final CountDownLatch both = new CountDownLatch(2)

        @Override
        GitCommandResult run(Path cwd, String... args) {
            if (args.any { it == 'merge-tree' }) {
                both.countDown()
                assert both.await(30, TimeUnit.SECONDS): 'the other import never reached its merge'
            }
            real.run(cwd, args)
        }

        @Override
        GitCommandResult run(Path cwd, GitTransfer transfer) {
            real.run(cwd, transfer)
        }

        @Override
        GitCommandResult run(Path cwd, RefTransaction transaction) {
            real.run(cwd, transaction)
        }
    }

    def "NFR-R6: two imports of one box's HEAD land one salvage commit; the loser owes nothing"() {
        given: 'a box whose salvage commit was harvested to the quarantine'
        def cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        new File(cloneDir.toFile(), 'seed.txt').text = 'seed'
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        gitOutput(cloneDir, 'update-ref', 'refs/gnomish-factory/' + TASK, 'refs/heads/' + BRANCH)
        def registered = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
        def box = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        new File(box.workingCopy.toFile(), 'work.txt').text = 'left behind'
        gitOutput(box.workingCopy, 'add', '-A')
        gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnomish: salvage')
        box.harvest()
        def gate = new MergeGate()
        def pool = Executors.newFixedThreadPool(2)

        when: 'two importers run at once on real threads'
        def outcomes = pool.invokeAll((1..2).collect { {
                -> SalvageImports.over(cloneDir, gate).importHarvested(TASK)
            } as Callable<SalvageOutcome>
        }, 60, TimeUnit.SECONDS)*.get()

        then: 'one landed and the other owed nothing'
        outcomes.sort() == [
            SalvageOutcome.LANDED,
            SalvageOutcome.OWED_NOTHING
        ]

        and: 'the branch carries one salvage commit, on the register it found, with the register'
        def tip = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
        commitsIn(cloneDir, registered + '..' + tip).size() == 1
        gitOutput(cloneDir, 'rev-parse', tip + '^') == registered
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/' + TASK) == tip

        cleanup:
        pool?.shutdownNow()
    }
}
