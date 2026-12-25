package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.BaseRemedy
import com.github.oinsio.gnomish.app.port.git.OriginContact
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.testfixtures.standin.StandInLog
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6, FR8, FR9 of add-base-ref-resolution (design D11, D11a; ADR 0006): the narrow refresh fetch
 * of a resolved base. Each kind lands where git itself would put it, the commit is always read back
 * from the destination rather than from {@code FETCH_HEAD}, and the two failure classes stay apart
 * — a deterministic refusal parks the task, only an unanswered remote is charged to the daemon.
 */
class BaseRefreshSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()

    private Path origin
    private Path work
    private Path clone

    def setup() {
        (work, origin, clone) = initBaseRefTopology(tempDir, ['v1.0']) { Path w ->
            gitOutput(w, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'tag', '-a', 'v1.0', '-m', 'release')
        }
    }

    /** Every wait the refresh spent, in order — the budget as elapsed virtual time. */
    private final VirtualSleeper sleeper = new VirtualSleeper(new VirtualClock())

    /**
     * The production budget — {@link GitInfrastructureRetry#DEFAULT_ATTEMPTS} and the production
     * backoff — measured on virtual time, so an outage exhausts the real bound in microseconds.
     */
    private BaseRefresh refresh(GitProcessRunner boundRunner = runner) {
        new BaseRefresh(boundRunner, new GitInfrastructureRetry(VirtualTimeEquipment.waitingOn(sleeper),
                GitInfrastructureRetry.DEFAULT_ATTEMPTS, GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF))
    }

    /** Adds a commit on {@code branch} in the upstream work repo and publishes it to origin. */
    private String advance(String branch, String file) {
        gitOutput(work, 'checkout', branch)
        commit(work, file, 'more')
        assert gitExitCode(work, 'push', 'origin', branch) == 0
        gitOutput(work, 'rev-parse', 'HEAD')
    }

    // Scenario: git/git-task-persistence / A fetched success says origin was contacted
    // Scenario: git/git-task-persistence / Fresh base at claim
    def "FR6: a branch base is refreshed to origin's current tip"() {
        given: 'origin has moved past what the clone fetched at clone time'
        Path log = tempDir.resolve('branch.log')
        def advanced = advance('develop', 'c.txt')
        assert gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop') != advanced

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, 'develop')

        then: 'the answer is origin\'s tip, and the remote-tracking ref now carries it'
        outcome == new BaseRefreshOutcome.Refreshed('develop', advanced, BaseRefKind.BRANCH, OriginContact.CONTACTED)
        gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop') == advanced

        and: 'the outcome says CONTACTED exactly because a fetch ran (FR1)'
        recordedSubcommands(log).count('fetch') == 1
    }

    // Scenario: git/git-task-persistence / Tag base lands in refs/tags without force
    def "FR6: a tag base lands in refs/tags and reports the commit, not the tag object"() {
        given: 'a clone that does not yet hold the tag'
        Path log = tempDir.resolve('tag.log')
        assert gitExitCode(clone, 'tag', '-d', 'v1.0') == 0
        def tagged = gitOutput(work, 'rev-parse', 'v1.0^{commit}')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, 'v1.0')

        then: 'the annotated tag is peeled, so the branch can start from a commit'
        outcome == new BaseRefreshOutcome.Refreshed('v1.0', tagged, BaseRefKind.TAG, OriginContact.CONTACTED)
        gitOutput(clone, 'rev-parse', 'refs/tags/v1.0^{commit}') == tagged

        and: 'no other tag was auto-followed in'
        gitOutput(clone, 'for-each-ref', '--format=%(refname)', 'refs/tags') == 'refs/tags/v1.0'

        and: 'the outcome says CONTACTED exactly because a fetch ran (FR1)'
        recordedSubcommands(log).count('fetch') == 1
    }

    // Scenario: git/git-task-persistence / Diverging local tag parks the task
    def "FR6: a local tag diverging from origin's refuses without moving it, naming both commits"() {
        given: 'the clone holds v1.0 pointing somewhere else entirely'
        def originCommit = gitOutput(clone, 'rev-parse', 'refs/tags/v1.0')
        def elsewhere = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/main')
        assert gitExitCode(clone, 'tag', '-f', 'v1.0', elsewhere) == 0

        when:
        def outcome = refresh().refresh(clone, 'v1.0')

        then: 'a task-level refusal, with both sides of the disagreement in the report'
        outcome instanceof BaseRefreshOutcome.Refused
        def report = (outcome as BaseRefreshOutcome.Refused).refusal().reason()
        report.contains(elsewhere)
        report.contains(originCommit)
        replaceableBy(outcome) == 'Delete or re-point the local tag.'

        and: "the operator's tag is exactly where it was"
        gitOutput(clone, 'rev-parse', 'refs/tags/v1.0') == elsewhere
    }

    // Scenario: git/git-task-persistence / A clone-served success says origin was not contacted
    // Scenario: git/git-task-persistence / SHA base already present needs no network
    def "FR8: a commit base the clone already holds costs no network at all"() {
        given:
        Path log = tempDir.resolve('sha-present.log')
        def held = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, held)

        then:
        outcome == new BaseRefreshOutcome.Refreshed(held, held, BaseRefKind.COMMIT, OriginContact.CLONE_ONLY)

        // NFR-R1 of signal-outage-gate-on-origin-contact: learning the contact fact adds no
        //     subprocess of its own — CLONE_ONLY is read off the path taken, not off the network.
        and: 'neither the refs read nor the fetch was needed — this is the offline --base case'
        !recordedSubcommands(log).contains('fetch')
        !recordedSubcommands(log).contains('ls-remote')
    }

    // FR7, D7 (revised 2026-09-10): a pin recording COMMIT names an object, not a ref. The refresh
    //     goes straight to the object store and never asks origin about the ref namespaces — which
    //     is what keeps a branch or tag later created under that hex-looking name out of the answer.
    def "FR7: a pinned COMMIT base is resolved as an object, never as a ref name"() {
        given:
        Path log = tempDir.resolve('pinned-sha.log')
        def held = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString()))
                .refresh(clone, held, BaseRefKind.COMMIT)

        then:
        outcome == new BaseRefreshOutcome.Refreshed(held, held, BaseRefKind.COMMIT, OriginContact.CLONE_ONLY)

        and: 'no refs read ran at all — the pin already said which namespace this is'
        !recordedSubcommands(log).contains('ls-remote')
    }

    // FR7, D7: a pinned COMMIT the clone does not hold and that is too short to fetch by is a
    //     deterministic refusal naming the pin — never a fall-through to the ref namespaces, which
    //     would re-open the ambiguity the pin closed.
    def "FR7: a pinned COMMIT the clone lacks and cannot fetch by name refuses, naming the pin"() {
        given: 'an abbreviation no object in this clone matches'
        def absent = 'abcdef1'

        when:
        def outcome = refresh().refresh(clone, absent, BaseRefKind.COMMIT)

        then:
        outcome instanceof BaseRefreshOutcome.Refused
        (outcome as BaseRefreshOutcome.Refused).refusal().reason().contains(absent)
        (outcome as BaseRefreshOutcome.Refused).refusal().reason().contains('cannot be found in this clone under that name')
        replaceableBy(outcome) == "If this clone has a branch or a tag called 'abcdef1', delete or rename it. " +
                'Otherwise fetch into this clone a branch of origin that holds the commit.'
    }

    def "FR8: an abbreviated commit the clone holds resolves to its full name offline"() {
        given:
        def held = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')

        when:
        def outcome = refresh().refresh(clone, held.substring(0, 10))

        then:
        outcome instanceof BaseRefreshOutcome.Refreshed
        (outcome as BaseRefreshOutcome.Refreshed).commit() == held
        (outcome as BaseRefreshOutcome.Refreshed).kind() == BaseRefKind.COMMIT

        and: 'the object was already here, so nothing reached origin (FR1)'
        (outcome as BaseRefreshOutcome.Refreshed).contact() == OriginContact.CLONE_ONLY
    }

    // Scenario: git/git-task-persistence / A fetched success says origin was contacted
    // Scenario: git/git-task-persistence / Absent SHA is fetched as objects only
    // Scenario: git/git-task-persistence / The refresh writes no FETCH_HEAD
    def "FR6: a commit base the clone lacks is fetched as objects only, with no ref written"() {
        given: 'a commit published to origin after this clone was made'
        Path log = tempDir.resolve('sha-absent.log')
        def advanced = advance('develop', 'd.txt')
        assert gitExitCode(clone, 'cat-file', '-e', advanced + '^{commit}') != 0
        def refsBefore = gitOutput(clone, 'for-each-ref', '--format=%(refname)')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, advanced)

        then:
        outcome == new BaseRefreshOutcome.Refreshed(advanced, advanced, BaseRefKind.COMMIT, OriginContact.CONTACTED)
        gitExitCode(clone, 'cat-file', '-e', advanced + '^{commit}') == 0

        and: 'no ref was created for it, and FETCH_HEAD was never even written'
        gitOutput(clone, 'for-each-ref', '--format=%(refname)') == refsBefore
        !Files.exists(clone.resolve('.git/FETCH_HEAD'))

        and: 'the outcome says CONTACTED exactly because a fetch-by-SHA ran (FR1)'
        recordedSubcommands(log).count('fetch') == 1
    }

    // Scenario: git/git-task-persistence / A name origin holds as both a branch and a tag parks the task
    def "D11a: a name origin holds as both a branch and a tag parks the task, fetching neither"() {
        given: 'origin carries hotfix in both namespaces'
        def branchCommit = gitOutput(work, 'rev-parse', 'develop')
        def tagCommit = gitOutput(work, 'rev-parse', 'main')
        assert gitExitCode(work, 'push', 'origin', "${branchCommit}:refs/heads/hotfix") == 0
        assert gitExitCode(work, 'push', 'origin', "${tagCommit}:refs/tags/hotfix") == 0
        Path log = tempDir.resolve('collision.log')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, 'hotfix')

        then: 'a refusal naming both commits — git would have silently preferred the tag'
        outcome instanceof BaseRefreshOutcome.Refused
        def report = (outcome as BaseRefreshOutcome.Refused).refusal().reason()
        report.contains("refs/heads/hotfix is ${branchCommit}, refs/tags/hotfix is ${tagCommit}")
        replaceableBy(outcome) == 'On origin, rename the branch or the tag, whichever is not the base.'

        and: 'no fetch was attempted for either namespace'
        !recordedSubcommands(log).contains('fetch')
    }

    // Scenario: git/git-task-persistence / A ref origin holds in neither namespace parks the task
    def "FR6: a ref origin holds in neither namespace parks the task"() {
        when:
        def outcome = refresh().refresh(clone, 'no-such-base')

        then:
        outcome instanceof BaseRefreshOutcome.Refused
        (outcome as BaseRefreshOutcome.Refused).refusal().reason()
                .contains('neither refs/heads/no-such-base nor refs/tags/no-such-base exists there')
        replaceableBy(outcome) == "Push a branch or a tag called 'no-such-base' to origin."
    }

    // FR12 of fix-torn-pair-read (design D11): only the pinned namespace is read, so only it is named.
    def "FR12: a pinned #kind origin no longer holds is refused by its kind, beside another ref of its name"() {
        given:
        gitOutput(origin, 'update-ref', other, 'refs/heads/develop')

        when:
        def outcome = refresh().refresh(clone, 'gone', kind)

        then:
        def reason = (outcome as BaseRefreshOutcome.Refused).refusal().reason().forLog()
        reason == "Origin holds no ${label} named 'gone', which this task is pinned to."
        replaceableBy(outcome) == "Restore the ${label} 'gone' on origin."

        where:
        kind | label | other
        BaseRefKind.BRANCH | 'branch' | 'refs/tags/gone'
        BaseRefKind.TAG | 'tag' | 'refs/heads/gone'
    }

    // Scenario: git/git-task-persistence / Unreachable remote creates no branch
    def "FR9: an unreachable origin is unavailable, never a refusal, and no ref moves"() {
        given:
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('gone.git').toString())
        def refsBefore = gitOutput(clone, 'for-each-ref', '--format=%(refname) %(objectname)')

        when:
        def outcome = refresh().refresh(clone, 'develop')

        then: 'the infrastructure class — the one the daemon is charged for'
        outcome instanceof BaseRefreshOutcome.Unavailable
        !(outcome instanceof BaseRefreshOutcome.Refused)

        and: 'fail-closed: nothing in the clone changed'
        gitOutput(clone, 'for-each-ref', '--format=%(refname) %(objectname)') == refsBefore
    }

    def "FR9: a clone with no origin is a deterministic refusal, not an outage"() {
        given:
        FixtureGitConfig.removeRemote(clone, 'origin')

        when:
        def outcome = refresh().refresh(clone, 'develop')

        then:
        outcome instanceof BaseRefreshOutcome.Refused
        (outcome as BaseRefreshOutcome.Refused).refusal().reason().contains("no 'origin' remote")

        and: 'the remedy repairs the clone, since no other base would help'
        def remedy = (outcome as BaseRefreshOutcome.Refused).refusal().remedy()
        remedy instanceof BaseRemedy.RepairThenReturn
        remedy.action().contains("Configure 'origin' in this clone")
    }

    // Scenario: git/git-task-persistence / The refresh runs under the network bounds and the clone lock
    def "FR9: only the unanswered arm is re-asked, and the budget is bounded"() {
        given: 'a git whose refs read always fails, counting the invocations'
        Path gitBinary = StandIn.recording(tempDir, 'refuse-ls-remote-recorded')

        when:
        def outcome = refresh(new GitProcessRunner(gitBinary.toString())).refresh(clone, 'develop')

        then:
        outcome instanceof BaseRefreshOutcome.Unavailable
        StandInLog.blocks(gitBinary).size() == GitInfrastructureRetry.DEFAULT_ATTEMPTS

        and: 'the waits between them are the production backoff, doubling and bounded'
        sleeper.slept == [
            GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF,
            GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF.multipliedBy(2)
        ]
    }

    def "FR9: a deterministic refusal is answered on the first attempt, never retried"() {
        given:
        Path log = tempDir.resolve('refused.log')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, 'no-such-base')

        then:
        outcome instanceof BaseRefreshOutcome.Refused
        recordedSubcommands(log).count('ls-remote') == 1

        and: 'no infrastructure budget is spent on a settled fact'
        sleeper.slept.isEmpty()
    }

    def "NFR-P1: a refreshed branch costs exactly one refs read and one fetch"() {
        given:
        Path log = tempDir.resolve('cost.log')
        advance('develop', 'e.txt')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, 'develop')

        then:
        outcome instanceof BaseRefreshOutcome.Refreshed
        recordedSubcommands(log).count('ls-remote') == 1
        recordedSubcommands(log).count('fetch') == 1
    }

    def "FR6: an abbreviated commit the clone lacks is asked of origin as a ref name"() {
        given: 'hex, but too short for any remote to be asked for it as an object'
        def unheld = advance('develop', 'abbrev.txt').substring(0, 12)
        assert gitExitCode(clone, 'rev-parse', '--verify', '--quiet', unheld + '^{commit}') != 0
        Path log = tempDir.resolve('abbrev.log')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, unheld)

        then: 'it falls through to the namespaces rather than sending a guess to origin'
        outcome instanceof BaseRefreshOutcome.Refused
        (outcome as BaseRefreshOutcome.Refused).refusal().reason().contains(unheld)
        recordedSubcommands(log).count('ls-remote') == 1
        !recordedSubcommands(log).contains('fetch')
    }

    def "FR6: a local tag already agreeing with origin's is refreshed, not refused"() {
        given: 'the clone holds v1.0 at exactly the commit origin holds it at'
        def agreed = gitOutput(clone, 'rev-parse', 'refs/tags/v1.0')

        when:
        def outcome = refresh().refresh(clone, 'v1.0')

        then:
        outcome instanceof BaseRefreshOutcome.Refreshed
        (outcome as BaseRefreshOutcome.Refreshed).kind() == BaseRefKind.TAG
        gitOutput(clone, 'rev-parse', 'refs/tags/v1.0') == agreed
    }

    def "FR9: a branch or tag fetch origin refuses while still reachable is a task-level refusal"() {
        given: 'a git that answers every refs read for real but fails every fetch'
        assert gitExitCode(clone, 'tag', '-d', 'v1.0') == 0
        advance('develop', 'stale.txt')

        when:
        def outcome = refresh(new GitProcessRunner(StandIn.git('refuse-fetch').toString())).refresh(clone, base)

        then: 'origin still answers the probe, so the non-delivering fetch is a refusal, not an outage'
        outcome instanceof BaseRefreshOutcome.Refused
        (outcome as BaseRefreshOutcome.Refused).refusal().reason().contains(expectedDetail)
        (outcome as BaseRefreshOutcome.Refused).refusal().reason().contains('either origin refused to serve it, or this clone could not store what origin sent')
        (outcome as BaseRefreshOutcome.Refused).refusal().remedy() instanceof BaseRemedy.RepairThenReturn
        (outcome as BaseRefreshOutcome.Refused).refusal().remedy().action().forLog().startsWith('On origin, check ')

        and: 'fail-closed: the stale tracking ref this clone still holds is never reported as fresh'
        !(outcome instanceof BaseRefreshOutcome.Refreshed)

        where:
        base || expectedDetail
        'develop' || 'branch fetch of develop'
        'v1.0' || 'tag fetch of v1.0'
    }

    def "FR9: a branch or tag fetch that delivers nothing against an unreachable origin is infrastructure"() {
        given: 'a git that answers the base refs read but fails every fetch and every probe of HEAD'
        assert gitExitCode(clone, 'tag', '-d', 'v1.0') == 0
        advance('develop', 'stale2.txt')

        when:
        def outcome = refresh(new GitProcessRunner(StandIn.git('refuse-fetch-and-origin-probe').toString())).refresh(clone, base)

        then: 'the same non-delivering fetch, the opposite class — because the probe got no answer either'
        outcome instanceof BaseRefreshOutcome.Unavailable
        !(outcome instanceof BaseRefreshOutcome.Refused)
        !(outcome instanceof BaseRefreshOutcome.Refreshed)

        where:
        base << ['develop', 'v1.0']
    }

    // Scenario: git/git-task-persistence / A remote refusing fetch-by-SHA parks the task
    def "FR9: a commit origin is reachable but will not serve is a task-level refusal"() {
        given: 'a commit this clone lacks, and a git whose fetch fails while ls-remote answers'
        def advanced = advance('develop', 'g.txt')
        assert gitExitCode(clone, 'cat-file', '-e', advanced + '^{commit}') != 0

        when:
        def outcome = refresh(new GitProcessRunner(StandIn.git('refuse-fetch').toString())).refresh(clone, advanced)

        then: 'the probe separates "declined" from "unreachable" without reading git\'s wording'
        outcome instanceof BaseRefreshOutcome.Refused
        replaceableBy(outcome).contains('uploadpack.allowAnySHA1InWant')
        replaceableBy(outcome).contains('push a branch that holds it')
    }

    def "FR9: a commit whose fetch fails against an unreachable origin is infrastructure"() {
        given:
        def advanced = advance('develop', 'h.txt')
        assert gitExitCode(clone, 'cat-file', '-e', advanced + '^{commit}') != 0
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('gone.git').toString())

        when:
        def outcome = refresh().refresh(clone, advanced)

        then: 'the same failed fetch, the opposite class — because the probe got no answer either'
        outcome instanceof BaseRefreshOutcome.Unavailable
    }

    def "FR6: a fetch that exits zero without delivering the ref is unavailable, not refreshed"() {
        given: 'a branch this clone has no tracking ref for, and a git whose fetch is a silent no-op'
        gitOutput(work, 'checkout', '-b', 'feature/late')
        commit(work, 'late.txt', 'late')
        assert gitExitCode(work, 'push', 'origin', 'feature/late') == 0
        assert gitExitCode(clone, 'rev-parse', '--verify', '--quiet', 'refs/remotes/origin/feature/late') != 0

        when:
        def outcome = refresh(new GitProcessRunner(StandIn.git('fetch-noop').toString()))
                .refresh(clone, 'feature/late')

        then: 'the exit code alone is never enough — the destination has to exist'
        outcome instanceof BaseRefreshOutcome.Unavailable
        (outcome as BaseRefreshOutcome.Unavailable).reason().contains('left no refs/remotes/origin/feature/late')
    }

    // Scenario: git/git-task-persistence / A branch base force-updates its remote-tracking ref
    // Scenario: git/git-task-persistence / A populated submodule does not widen the refresh
    // Scenario: git/git-task-persistence / The refresh writes no FETCH_HEAD
    def "FR6: every refresh fetch carries the flags that keep it narrow"() {
        given:
        Path log = tempDir.resolve("flags-${base}.log")
        advance('develop', "flags-${base}.txt")

        when:
        refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, base)

        then: 'one refspec, no auto-followed tags, no configured refmap, no FETCH_HEAD, full depth'
        def fetchArgv = recordedArgv(log).find { it.contains('fetch') }
        fetchArgv.contains('--no-tags')
        fetchArgv.contains('--no-write-fetch-head')
        fetchArgv.contains('--refmap=')
        fetchArgv.contains('fetch.prune=false')
        fetchArgv.contains(refspec)
        !fetchArgv.contains('--depth')

        and: 'no submodule recursion, by flag and by configuration (FR3 of own-git-transfer-argv)'
        fetchArgv.contains('--no-recurse-submodules')
        fetchArgv.contains('-c fetch.recurseSubmodules=no')
        fetchArgv.contains('-c submodule.recurse=false')

        and: 'every received object is validated, with the three legacy ids ignored (FR5)'
        fetchArgv.contains('-c fetch.fsckObjects=true')
        fetchArgv.contains('-c transfer.fsckObjects=true')
        fetchArgv.contains('-c fetch.fsck.badTimezone=ignore')
        fetchArgv.contains('-c fetch.fsck.missingSpaceBeforeDate=ignore')
        fetchArgv.contains('-c fetch.fsck.zeroPaddedFilemode=ignore')

        and: 'only a branch is forced — a tag is fetched under git\'s own create-or-refuse rule'
        fetchArgv.contains('+' + refspec) == forced

        where:
        base | refspec || forced
        'develop' | 'refs/heads/develop:refs/remotes/origin/develop' || true
        'v1.0' | 'refs/tags/v1.0:refs/tags/v1.0' || false
    }

    // FR12 of fix-torn-pair-read (design D11): the instruction is a value of its own, never the reason's tail.
    //     The obstacle is this base, so the remedy leaves room for the way on without it.
    private static String replaceableBy(BaseRefreshOutcome outcome) {
        def refusal = (outcome as BaseRefreshOutcome.Refused).refusal()
        def action = (refusal.remedy() as BaseRemedy.RepairOrReplace).action().forLog()
        assert !refusal.reason().contains(action)
        action
    }
}
