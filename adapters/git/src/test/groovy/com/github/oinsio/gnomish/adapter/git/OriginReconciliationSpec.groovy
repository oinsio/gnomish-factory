package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3, NFR-R1, NFR-O1, NFR-C1 of fix-lifecycle-push: the touchpoint check that converts a missed
 * edge into eventually-delivered state. Origin behind or missing the branch gets a catch-up push;
 * an origin already holding the local tip costs one refs read and nothing else; an origin that
 * cannot be reached, or that holds something the local tip does not descend from, degrades to one
 * WARN and never blocks the caller.
 */
class OriginReconciliationSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    private static final String TASK_ID = 'PROJ-1'
    private static final String BRANCH = 'gnomish/PROJ-1'
    private static final String TOUCHPOINT = 'resume-start'

    private final GitProcessRunner runner = new GitProcessRunner()
    private final OriginReconciliation reconciliation = new OriginReconciliation(runner)
    private Path origin
    private Path clone

    def setup() {
        origin = initBareRepo(tempDir, 'origin.git')
        clone = tempDir.resolve('clone')
        seedClone(tempDir, origin.toString(), clone, '-q')
        Files.writeString(clone.resolve('a.txt'), 'base')
        commitAll(clone, 'init')
        gitOutput(clone, 'checkout', '-q', '-b', BRANCH)
    }

    private String commitOnBranch(String content) {
        Files.writeString(clone.resolve('a.txt'), content)
        commitAll(clone, content)
        // Each local commit here stands for a closing commit, registered as the closing push does
        //     (FR13 of tighten-spec-contract); the catch-up delivers the register with the branch.
        gitOutput(clone, 'update-ref', "refs/gnomish-factory/${TASK_ID}", 'HEAD')
        gitOutput(clone, 'rev-parse', 'HEAD')
    }

    private Optional<String> originTip() {
        new RemoteBranchTip(runner).read(clone, TASK_ID)
    }

    private void deliver() {
        assert new ClosingPush(runner).push(clone, TASK_ID).exitCode() == 0
    }

    /** Migrated to the shared helper (`.claude/rules/logging.md`) when task 5.4 touched this spec. */
    private static List<ILoggingEvent> capture(Closure<Void> emit) {
        LogCaptureSupport.capture(OriginReconciliation, Level.DEBUG, emit)
    }

    // Scenario: git/git-task-persistence / A catch-up push says origin was behind
    def "an origin missing the branch entirely is caught up"() {
        given:
        def local = commitOnBranch('one')

        when:
        def events = capture {
            reconciliation.reconcile(TASK_ID, TOUCHPOINT, clone, BRANCH, local)
        }

        then:
        originTip() == Optional.of(local)

        and: 'the catch-up is a closing push: the register landed with the branch (FR13 of tighten-spec-contract)'
        gitOutput(origin, 'rev-parse', "refs/gnomish-factory/${TASK_ID}") == local

        and: 'the catch-up is visible to a diagnosis, and silent on the operator plane'
        // FR12 of harden-logging-observability: the intention and the outcome of one push are
        // two lines about one path; the failure WARN carries the decision, this one is DEBUG.
        events.any {
            it.level == Level.DEBUG && it.formattedMessage.contains('origin does not hold the task branch tip')
        }
        events.every { it.level != Level.WARN }
    }

    def "an origin holding a strict ancestor of the local tip is caught up"() {
        given:
        commitOnBranch('one')
        deliver()
        def local = commitOnBranch('two')

        when:
        reconciliation.reconcile(TASK_ID, TOUCHPOINT, clone, BRANCH, local)

        then:
        originTip() == Optional.of(local)
    }

    // Scenario: git/git-task-persistence / Up-to-date origin costs one read
    def "an up-to-date origin costs one refs read and no push"() {
        given:
        def local = commitOnBranch('one')
        deliver()
        def tipBefore = originTip()

        and: 'a git stand-in recording every subcommand the check spends (NFR-C1)'
        def log = tempDir.resolve('argv.log')
        def counting = new OriginReconciliation(new GitProcessRunner(recordingGit(log).toString()))

        when:
        def events = capture {
            counting.reconcile(TASK_ID, TOUCHPOINT, clone, BRANCH, local)
        }

        then: 'exactly one remote round-trip: the presence check, then a single refs read'
        recordedSubcommands(log) == ['remote', 'ls-remote']

        and: 'nothing moved and nothing was said'
        originTip() == tipBefore
        events.isEmpty()
    }

    // Scenario: git/git-task-persistence / Reconciliation never blocks the run
    // Scenario: git/git-task-persistence / A failed catch-up push degrades to a warning
    def "an unreachable origin degrades to one WARN without throwing"() {
        given:
        def local = commitOnBranch('one')
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('nowhere.git').toString())

        when:
        def events = capture {
            reconciliation.reconcile(TASK_ID, TOUCHPOINT, clone, BRANCH, local)
        }

        then:
        noExceptionThrown()
        def warnings = events.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.ORIGIN_RECONCILIATION_FAILED.head() + 'origin reconciliation push failed:')
        warnings[0].formattedMessage.contains("taskId=${TASK_ID}")
        warnings[0].formattedMessage.contains("branch=${BRANCH}")
        warnings[0].formattedMessage.contains("touchpoint=${TOUCHPOINT}")
    }

    def "an origin the local tip does not descend from is left alone, with a WARN"() {
        given: 'someone else pushed a divergent branch to origin'
        def other = tempDir.resolve('other')
        seedClone(tempDir, origin.toString(), other, '-q')
        gitOutput(other, 'checkout', '-q', '-b', BRANCH)
        Files.writeString(other.resolve('theirs.txt'), 'theirs')
        commitAll(other, 'theirs')
        gitOutput(other, 'push', 'origin', "refs/heads/${BRANCH}:refs/heads/${BRANCH}")
        def divergentTip = originTip()
        def local = commitOnBranch('mine')

        when:
        def events = capture {
            reconciliation.reconcile(TASK_ID, TOUCHPOINT, clone, BRANCH, local)
        }

        then: 'no push was attempted — history repair is not this check\'s business'
        originTip() == divergentTip

        and:
        def warnings = events.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.ORIGIN_RECONCILIATION_SKIPPED.head() + 'origin reconciliation skipped:')
    }

    // Scenario: git/git-task-persistence / No origin remote makes the check a no-op
    def "a clone with no origin is a silent no-op"() {
        given:
        def local = initWorkingRepo(tempDir, 'local')
        Files.writeString(local.resolve('a.txt'), 'base')
        commitAll(local, 'init')
        gitOutput(local, 'checkout', '-q', '-b', BRANCH)
        def tip = gitOutput(local, 'rev-parse', 'HEAD')

        and: 'a git stand-in recording every subcommand the check spends (NFR-C1)'
        def log = tempDir.resolve('no-origin.log')
        def counting = new OriginReconciliation(new GitProcessRunner(recordingGit(log).toString()))

        when:
        def events = capture {
            counting.reconcile(TASK_ID, TOUCHPOINT, local, BRANCH, tip)
        }

        then: 'the presence check alone — no refs read reaches out, and no push is attempted'
        recordedSubcommands(log) == ['remote']

        and:
        noExceptionThrown()
        events.isEmpty()
    }
}
