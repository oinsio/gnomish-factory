package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.app.port.git.FirstPushFailedException
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): what each reader of one ref does with the three answers
 * of {@link RefLookup}. A store that cannot be opened is no missing ref to any of them, and a tag
 * that carries the full name of a missing ref does not stand in for it. The repositories are real.
 */
class RefLookupReadersSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String BRANCH = 'gnomish/T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String TRACKING = TaskBranchRefs.tracking(TASK)
    static final String COPY = FactoryRegisterRefs.of(TASK).trackingName()
    static final String QUARANTINE = FactoryRegisterRefs.quarantine(TASK).name()
    static final GitCommandResult FETCHED = GitCommandResult.of(0, '', '')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()

    private TaskBranchLocator locator() {
        new TaskBranchLocator(runner, VirtualTimeGitRetries.gitInfrastructure())
    }

    /** A clone without the task branch, whose tag called {@code ref} names a commit of its own. */
    private Path cloneWithTagCalled(String ref) {
        def clone = initTaskWorkingRepo(tempDir, 'OTHER')
        gitOutput(clone, 'tag', ref, plumbCommit(clone, currentHead(clone), 'tagged'))
        clone
    }

    /** A clone that holds the task branch, in a store git can no longer open. */
    private Path cloneWithCutStore(boolean withOrigin = false) {
        def clone = initTaskWorkingRepo(tempDir, TASK)
        if (withOrigin) {
            addConvergedOrigin(clone, tempDir)
        }
        cutRefTablesInHalf(clone)
        clone
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12, FR14: a locate in a clone whose ref store cannot be opened is refused, never answered"() {
        given: 'a clone that holds the branch and has no origin, where a missing branch means a fresh start'
        def clone = cloneWithCutStore()

        when:
        locator().locate(clone, TASK)

        then: 'neither missing nor unavailable, which its readers take for an outage of origin'
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(HEAD)
        refused.message.contains('failed to look up reference')
    }

    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called #ref does not make a missing task branch present"() {
        given:
        def clone = cloneWithTagCalled(ref)

        expect:
        locator().locate(clone, TASK) == new BranchLocation.NotFound()

        where:
        ref << [HEAD, TRACKING]
    }

    def "FR12: a tag called like the missing task branch gives no worktree"() {
        given:
        def clone = cloneWithTagCalled(HEAD)
        def manager = new TaskWorktreeManager(runner, RegisteredCloneFixture.registered(tempDir.resolve('home'), clone))

        when:
        manager.storeWorktree(TASK)

        then:
        def refused = thrown(WorktreeCreationFailedException)
        refused.message.contains('no local branch ' + HEAD)
    }

    def "FR12: a worktree is refused for an unreadable store as unreadable, not as a missing branch"() {
        given:
        def clone = cloneWithCutStore()
        def manager = new TaskWorktreeManager(runner, RegisteredCloneFixture.registered(tempDir.resolve('home'), clone))

        when:
        manager.storeWorktree(TASK)

        then:
        thrown(BranchTipUnavailableException)
    }

    def "FR12: a tag called #tag beside the task branch does not change what its worktree checks out"() {
        given: 'the worktree is added by the short name, since the full one would detach its HEAD'
        def clone = initTaskWorkingRepo(tempDir, 'OTHER')
        gitOutput(clone, 'branch', BRANCH)
        gitOutput(clone, 'tag', tag, plumbCommit(clone, currentHead(clone), 'tagged'))
        def manager = new TaskWorktreeManager(runner, RegisteredCloneFixture.registered(tempDir.resolve('home'), clone))

        when:
        def worktree = manager.storeWorktree(TASK)

        then:
        gitOutput(worktree, 'symbolic-ref', 'HEAD') == HEAD
        gitOutput(worktree, 'rev-parse', 'HEAD') == currentHead(clone)

        where:
        tag << [BRANCH, HEAD]
    }

    def "FR12: a pair whose local half is missing is no pair to reconcile, whatever a tag is called"() {
        given: 'origin holds the branch, the clone only a tag of its name'
        def clone = initTaskWorkingRepo(tempDir, TASK)
        addConvergedOrigin(clone, tempDir)
        gitOutput(clone, 'checkout', '-q', '--detach')
        gitOutput(clone, 'branch', '-D', BRANCH)
        gitOutput(clone, 'tag', HEAD, plumbCommit(clone, currentHead(clone), 'tagged'))

        expect:
        ReplicaPairReconciler.forClone(runner, clone, ClaimEpochSource.NONE).reconcile(TASK, BRANCH) ==
                DivergenceOutcome.NO_REMOTE_TRACKING_REF
    }

    def "FR12: the drop of a register copy the clone does not hold runs no transaction for a tag of its name"() {
        given:
        def clone = cloneWithTagCalled(COPY)

        when:
        def dropped = new FactoryRegister(runner).dropFetchedCopy(clone, TASK)

        then:
        dropped.succeeded()
        gitExitCode(clone, 'show-ref', '--verify', 'refs/tags/' + COPY) == 0
    }

    def "FR12: the drop of a register copy refuses a store it cannot read"() {
        when:
        new FactoryRegister(runner).dropFetchedCopy(cloneWithCutStore(), TASK)

        then:
        thrown(BranchTipUnavailableException)
    }

    def "FR12: the local tip of a missing branch is empty beside a tag of its name, and refused in an unreadable store"() {
        given:
        def reader = new LocalBranchTip(runner)
        def clone = cloneWithTagCalled(HEAD)

        expect:
        reader.read(clone, TASK).isEmpty()

        when:
        cutRefTablesInHalf(clone)
        reader.read(clone, TASK)

        then:
        thrown(BranchTipUnavailableException)
    }

    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called like the missing quarantine is not harvested by #reader"() {
        given:
        def clone = cloneWithTagCalled(QUARANTINE)

        when:
        read.call(clone)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(QUARANTINE)
        refused.message.contains('the ref does not exist')

        where:
        reader | read
        'the admission' | { Path repo ->
            new HarvestAdmission(new GitProcessRunner(), repo).quarantined(TASK)
        }
        'the salvage import' | { Path repo ->
            SalvageImports.over(repo).importHarvested(TASK)
        }
    }

    def "FR12: no round opens on a tag called like the missing task branch"() {
        given:
        def clone = cloneWithTagCalled(HEAD)

        when:
        RoundTokenMint.branchTip(runner, clone, TASK)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(HEAD)
        refused.message.contains('the ref does not exist')
    }

    def "FR12: a base tag is brought from origin beside a local tag called by its full name"() {
        given:
        def clone = cloneWithTagCalled('refs/tags/v9')
        def origin = addConvergedOrigin(clone, tempDir)
        def released = currentHead(clone)
        gitOutput(origin, 'tag', 'v9', released)

        when:
        def outcome = new TagBaseFetch(runner).fetch(clone, 'v9', released)

        then:
        outcome instanceof BaseRefreshOutcome.Refreshed
        (outcome as BaseRefreshOutcome.Refreshed).commit() == released
    }

    def "FR12, FR14: a base tag the clone could not read is refused, and origin is not blamed for it"() {
        given: 'an origin that answers'
        def clone = cloneWithCutStore(true)

        when:
        new TagBaseFetch(runner).fetch(clone, 'v9', 'a' * 40)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('refs/tags/v9')
        refused.message.contains('failed to look up reference')
    }

    def "FR12: a fetched base that left only a tag of its name was not delivered"() {
        given:
        def clone = cloneWithTagCalled(TRACKING)

        when:
        def outcome = RefreshedTip.of(runner, clone, FETCHED, TRACKING, BRANCH, BaseRefKind.BRANCH)

        then:
        outcome instanceof BaseRefreshOutcome.Unavailable
        (outcome as BaseRefreshOutcome.Unavailable).reason().contains('reported success but left no ' + TRACKING)
    }

    // Scenario: git/git-task-persistence / An unreadable ref of the clone is not an outage of origin
    def "FR12, FR14: a base branch fetched into a store the clone can no longer open is refused, and not asked again"() {
        given: 'an origin that answers, and a store damaged right after the fetch delivered'
        def clone = initTaskWorkingRepo(tempDir, TASK)
        addConvergedOrigin(clone, tempDir)
        def fetches = 0
        def damaged = new ActsAfterGitCall(runner, { List<String> argv ->
            fetches += argv.contains('fetch') ? 1 : 0
            argv.contains('fetch')
        }, { cutRefTablesInHalf(clone) })

        when:
        new BaseRefresh(damaged, VirtualTimeGitRetries.gitInfrastructure()).refresh(clone, BRANCH, BaseRefKind.BRANCH)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(TRACKING)
        refused.message.contains('failed to look up reference')
        damaged.hasActed()
        fetches == 1
    }

    def "FR12: a park whose branch tip cannot be read is announced as undelivered, and is not blocked"() {
        given:
        def clone = cloneWithCutStore(true)
        def logs = LogCaptureSupport.attach(ParkDeliveryFence)

        when:
        def verdict = new ParkDeliveryFence(runner).ensureDelivered(clone, TASK)

        then:
        verdict instanceof ParkDeliveryVerdict.Undelivered
        (verdict as ParkDeliveryVerdict.Undelivered).reportNote().contains('its tip could not be read in this clone')

        and: 'the operator gets the one event of a fence that had no tip, with the cause'
        def warned = logs.list.findAll { it.level == Level.WARN }
        warned.size() == 1
        warned[0].formattedMessage.startsWith(OperatorEvent.PARK_FENCE_TIP_UNREADABLE.head())
        warned[0].throwableProxy.message.contains(HEAD)

        cleanup:
        logs.detach()
    }

    def "FR12: a touchpoint reconcile over an unreadable store pushes nothing, throws nothing, and leaves a trace"() {
        given:
        def clone = cloneWithCutStore(true)
        def logs = LogCaptureSupport.attach(TaskBranchReconciliation, Level.DEBUG)

        when:
        new TaskBranchReconciliation(runner).reconcile(clone, TASK, 'park')

        then:
        noExceptionThrown()
        logs.list.size() == 1
        logs.list[0].level == Level.DEBUG
        logs.list[0].formattedMessage.contains('taskId=' + TASK)
        logs.list[0].formattedMessage.contains('touchpoint=park')
        logs.list[0].throwableProxy.message.contains(HEAD)

        cleanup:
        logs.detach()
    }

    def "FR12: a first push over an unreadable store fails as unread, not as a clone without the branch"() {
        given:
        def clone = cloneWithCutStore(true)
        def suppressor = new RepeatSuppressor(new VirtualClock(), RepeatSuppressor.DEFAULT_ROLL_UP_INTERVAL)

        when:
        new FirstPush(runner, VirtualTimeGitRetries.gitInfrastructure(), suppressor).deliver(TASK, clone, BRANCH)

        then:
        def failed = thrown(FirstPushFailedException)
        failed.message.contains('the clone could not read its own ' + BRANCH)
        !failed.message.contains('holds no')
    }
}
