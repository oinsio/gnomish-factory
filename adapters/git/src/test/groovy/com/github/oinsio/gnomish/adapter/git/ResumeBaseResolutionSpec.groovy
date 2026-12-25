package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRemedy
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.OriginContact
import com.github.oinsio.gnomish.app.port.git.ResumeBaseOutcome
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12, design D13 of add-base-ref-resolution: the resume-time base resolution behind {@link
 * com.github.oinsio.gnomish.app.port.git.BaseRefGit#resolveForResume}. A remote-configured clone
 * narrow-fetches the pinned ref exactly as {@link BaseRefresh} does; a clone with no {@code origin}
 * at all reads the ref's local tip instead of refusing; a ref that resolves nowhere either way is a
 * deterministic refusal; a configured origin that never answers is the infrastructure class.
 *
 * <p>FR12, FR14 of fix-torn-pair-read (design D11): with no {@code origin}, a pin that names a branch or
 * a tag is read by its full ref name, the pin {@code HEAD} of a manual run is read as the clone's
 * checkout, and a ref that cannot be read is thrown. With an {@code origin} the pin {@code HEAD} of a
 * manual run is refused without asking it.
 */
class ResumeBaseResolutionSpec extends Specification implements BareGitRepoFixture, RefStoreDamageFixture {

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()
    private final VirtualSleeper sleeper = new VirtualSleeper(new VirtualClock())

    private Path origin
    private Path work
    private Path clone

    def setup() {
        work = initWorkingRepo(tempDir, 'work')
        gitOutput(work, 'checkout', '-b', 'main')
        commit(work, 'a.txt', 'one')
        gitOutput(work, 'checkout', '-b', 'develop')
        commit(work, 'b.txt', 'two')
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(work, 'origin', origin.toString())
        assert gitExitCode(work, 'push', 'origin', 'main', 'develop') == 0
        clone = seedClone(tempDir, origin.toString(), tempDir.resolve('clone'))
    }

    private ResumeBaseResolution resolution(GitProcessRunner boundRunner = runner) {
        new ResumeBaseResolution(boundRunner, new GitInfrastructureRetry(VirtualTimeEquipment.waitingOn(sleeper),
                GitInfrastructureRetry.DEFAULT_ATTEMPTS, GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF))
    }

    private String advance(String branch, String file) {
        gitOutput(work, 'checkout', branch)
        commit(work, file, 'more')
        assert gitExitCode(work, 'push', 'origin', branch) == 0
        gitOutput(work, 'rev-parse', 'HEAD')
    }

    // FR12: a remote-configured clone narrow-fetches the pinned ref to origin's current tip,
    // exactly the base-refresh fetch — reuse, not a second implementation.
    // Scenario: git/git-task-persistence / Autonomous resume refreshes the pinned base for the law
    // Scenario: pipeline/pipeline-config / Resume picks up human-fixed criteria
    def "a configured origin narrow-fetches the pinned ref to its current tip"() {
        given:
        Path log = tempDir.resolve('configured-origin.log')
        def advanced = advance('develop', 'c.txt')

        when:
        def outcome = resolution(new GitProcessRunner(recordingGit(log).toString())).resolve(clone, 'develop', null)

        then:
        outcome == new ResumeBaseOutcome.Bound('develop', advanced, OriginContact.CONTACTED)

        and: 'the bind says CONTACTED exactly because the delegated refresh fetched (FR1)'
        recordedSubcommands(log).count('fetch') == 1
    }

    // FR7, D7 (revised 2026-09-10): a pinned kind names the namespace to fetch, so a tag pushed
    // later under the pinned branch's name is not even looked at — no collision, no park, and the
    // law still binds to the branch's tip. Classifying afresh at every resume would instead park
    // every resume of a task whose base name was reused.
    // Scenario: git/base-ref-resolution / A tag reusing a pinned branch's name does not park the resume
    // Scenario: git/base-ref-resolution / A legacy pin without a kind is classified against origin
    def "FR7: a tag reusing a pinned branch's name does not park the resume"() {
        given: 'origin gains a tag carrying the pinned branch name, pointing elsewhere'
        def advanced = advance('develop', 'c.txt')
        gitOutput(work, 'tag', 'develop', 'refs/heads/main')
        assert gitExitCode(work, 'push', 'origin', 'refs/tags/develop') == 0

        expect: 'classifying afresh would see the collision and refuse'
        resolution().resolve(clone, 'develop', null) instanceof ResumeBaseOutcome.Refused

        and: 'the pinned kind fetches the branch namespace only'
        resolution().resolve(clone, 'develop', BaseRefKind.BRANCH)
                == new ResumeBaseOutcome.Bound('develop', advanced, OriginContact.CONTACTED)
    }

    // D13: a pinned ref that resolves nowhere on a configured origin parks the task.
    def "a configured origin refuses a pinned ref it holds in neither namespace"() {
        when:
        def outcome = resolution().resolve(clone, 'no-such-base', null)

        then:
        outcome instanceof ResumeBaseOutcome.Refused
        def refusal = (outcome as ResumeBaseOutcome.Refused).refusal()
        refusal.reason().contains('no-such-base')

        and: "the refresh's own remedy is passed on"
        refusal.remedy() == new BaseRemedy.RepairOrReplace(UntrustedText.factory(
                        "Push a branch or a tag called 'no-such-base' to origin."))
    }

    // D9, D13: a configured origin that never answers releases the claim, never parks the task.
    // Scenario: git/git-task-persistence / Autonomous resume refreshes the pinned base for the law
    def "a configured origin that never answers is the infrastructure class"() {
        given:
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('gone.git').toString())

        when:
        def outcome = resolution().resolve(clone, 'develop', null)

        then:
        outcome instanceof ResumeBaseOutcome.Unavailable
    }

    // D13: manual resume in a clone with no origin at all binds from the ref's LOCAL tip instead
    // of refusing — a resume with nothing to fetch from is a legitimate shape.
    // Scenario: git/git-task-persistence / A clone-served success says origin was not contacted
    // Scenario: git/git-task-persistence / Autonomous resume refreshes the pinned base for the law
    def "a clone with no origin binds from the ref's local tip"() {
        given:
        Path log = tempDir.resolve('no-origin.log')
        assert gitExitCode(clone, 'branch', 'release/1.18', 'refs/remotes/origin/develop') == 0
        def localTip = gitOutput(clone, 'rev-parse', 'release/1.18')
        FixtureGitConfig.removeRemote(clone, 'origin')

        when:
        def outcome = resolution(new GitProcessRunner(recordingGit(log).toString()))
                .resolve(clone, 'release/1.18', null)

        then: 'a local-tip bind never reached origin — there is none to reach (FR1)'
        outcome == new ResumeBaseOutcome.Bound('release/1.18', localTip, OriginContact.CLONE_ONLY)

        and: 'CLONE_ONLY is the path taken, not a label: no fetch ran at all (FR1, NFR-R1)'
        !recordedSubcommands(log).contains('fetch')
    }

    // D13: a clone with no origin AND a ref that resolves nowhere locally either parks the task —
    // never a silent fall-back to the pinned SHA.
    def "a clone with no origin and no local resolution refuses"() {
        given:
        FixtureGitConfig.removeRemote(clone, 'origin')

        when:
        def outcome = resolution().resolve(clone, 'release/does-not-exist', null)

        then:
        outcome instanceof ResumeBaseOutcome.Refused
        def refusal = (outcome as ResumeBaseOutcome.Refused).refusal()
        refusal.reason().contains('release/does-not-exist')
        refusal.remedy() == new BaseRemedy.RepairOrReplace(UntrustedText.factory(
                        "Restore 'release/does-not-exist' in this clone, or configure an 'origin' that holds it."))

        and: 'no network was even attempted'
        sleeper.slept.isEmpty()
    }

    // D13: a SHA already present in the clone's history costs no network, remote configured or
    // not — reusing BaseRefresh's own commit fast path.
    def "a commit base the clone already holds costs no network at all"() {
        given:
        def held = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')
        Path log = tempDir.resolve('sha-present.log')

        when:
        def outcome = resolution(new GitProcessRunner(recordingGit(log).toString())).resolve(clone, held, null)

        then: 'the refresh served it from the clone, and the resume passes that value through (FR1)'
        outcome == new ResumeBaseOutcome.Bound(held, held, OriginContact.CLONE_ONLY)

        and:
        !recordedSubcommands(log).contains('fetch')
        !recordedSubcommands(log).contains('ls-remote')
    }

    // FR12 of fix-torn-pair-read: git's lookup of a short name meets the tag first, so the pinned
    //     kind decides the namespace here as it does for a clone with an origin.
    def "FR12: with no origin a pinned #kind binds its own ref beside another of the same name"() {
        given:
        def branchCommit = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')
        def tagCommit = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/main')
        gitOutput(clone, 'update-ref', 'refs/heads/base', branchCommit)
        gitOutput(clone, 'tag', *tagOptions, 'base', tagCommit)
        FixtureGitConfig.removeRemote(clone, 'origin')

        expect: 'a pin with no kind stays a revision, which git resolves to the tag'
        resolution().resolve(clone, 'base', null) == new ResumeBaseOutcome.Bound('base', tagCommit, OriginContact.CLONE_ONLY)

        and:
        resolution().resolve(clone, 'base', kind) == new ResumeBaseOutcome.Bound(
                'base', kind == BaseRefKind.BRANCH ? branchCommit : tagCommit, OriginContact.CLONE_ONLY)

        where:
        kind | tagOptions
        BaseRefKind.BRANCH | []
        BaseRefKind.TAG | []
        BaseRefKind.TAG | ['-a', '-m', 'annotated']
    }

    def "FR12: with no origin a missing #kind is refused though #other of the same name exists"() {
        given:
        gitOutput(clone, 'update-ref', other, 'refs/remotes/origin/develop')
        FixtureGitConfig.removeRemote(clone, 'origin')

        when:
        def outcome = resolution().resolve(clone, 'base', kind)

        then:
        outcome instanceof ResumeBaseOutcome.Refused
        (outcome as ResumeBaseOutcome.Refused).refusal().reason().contains("'base' does not resolve locally either")

        where:
        kind | other
        BaseRefKind.BRANCH | 'refs/tags/base'
        BaseRefKind.BRANCH | 'refs/tags/refs/heads/base'
        BaseRefKind.TAG | 'refs/heads/base'
    }

    def "FR12: with no origin a pinned commit is bound as the revision it is"() {
        given:
        def held = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')
        FixtureGitConfig.removeRemote(clone, 'origin')

        expect:
        resolution().resolve(clone, held, BaseRefKind.COMMIT)
                == new ResumeBaseOutcome.Bound(held, held, OriginContact.CLONE_ONLY)
    }

    // FR12, FR14 of fix-torn-pair-read: neither "does not resolve", which would park the task, nor
    //     an outage of an origin the clone does not have.
    def "FR12: with no origin a pinned branch the clone cannot read is thrown (#damage)"() {
        given:
        gitOutput(clone, 'update-ref', 'HEAD', 'refs/remotes/origin/main')
        gitOutput(clone, 'update-ref', 'refs/heads/base', 'refs/remotes/origin/develop')
        FixtureGitConfig.removeRemote(clone, 'origin')
        damaged.call(this)

        when:
        resolution().resolve(clone, 'base', BaseRefKind.BRANCH)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('refs/heads/base')

        where:
        damage | damaged
        'the store cannot be opened' | { it.cutRefTablesInHalf(it.clone) }
        'the commit it names is lost' | {
            it.loseCommitOf(it.clone, 'refs/heads/base')
        }
    }

    // FR12 of fix-torn-pair-read (design D11): `git rev-parse HEAD` answers the commit of a ref called
    //     refs/tags/HEAD when the branch the clone has checked out is gone.
    def "FR12: with no origin the pin HEAD is refused when no commit is checked out, whatever a tag HEAD names"() {
        given:
        def tagCommit = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/develop')
        gitOutput(clone, 'update-ref', 'refs/tags/HEAD', tagCommit)
        gitOutput(clone, 'symbolic-ref', 'HEAD', 'refs/heads/gone')
        FixtureGitConfig.removeRemote(clone, 'origin')

        expect: 'git itself takes the tag for the checkout'
        gitOutput(clone, 'rev-parse', 'HEAD') == tagCommit

        when:
        def outcome = resolution().resolve(clone, 'HEAD', null)

        then:
        outcome instanceof ResumeBaseOutcome.Refused

        and: 'the report says what is missing and what repairs it, since a checkout is no ref to fetch'
        def refusal = (outcome as ResumeBaseOutcome.Refused).refusal()
        refusal.reason().contains('no commit checked out')
        refusal.remedy() == new BaseRemedy.RepairThenReturn(UntrustedText.factory(
                        'Check out the branch or the commit this task should be based on in this clone.'))
    }

    def "FR12: with no origin a missing tag called HEAD is refused as a ref, not as a missing checkout"() {
        given:
        gitOutput(clone, 'update-ref', 'HEAD', 'refs/remotes/origin/main')
        FixtureGitConfig.removeRemote(clone, 'origin')

        when:
        def outcome = resolution().resolve(clone, 'HEAD', BaseRefKind.TAG)

        then:
        outcome instanceof ResumeBaseOutcome.Refused
        (outcome as ResumeBaseOutcome.Refused).refusal().reason().contains("'HEAD' does not resolve locally either")
    }

    def "FR12: with no origin the pin HEAD binds the commit of #checkout beside a tag HEAD"() {
        given:
        def headCommit = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/main')
        gitOutput(clone, 'update-ref', 'refs/heads/base', headCommit)
        gitOutput(clone, *checkedOut)
        gitOutput(clone, 'update-ref', 'refs/tags/HEAD', 'refs/remotes/origin/develop')
        FixtureGitConfig.removeRemote(clone, 'origin')

        expect:
        resolution().resolve(clone, 'HEAD', null)
                == new ResumeBaseOutcome.Bound('HEAD', headCommit, OriginContact.CLONE_ONLY)

        where:
        checkout | checkedOut
        'a branch' | ['checkout', 'base']
        'a detached HEAD' | [
            'checkout',
            '--detach',
            'refs/heads/base'
        ]
    }

    // FR12 of fix-torn-pair-read (design D11): the pin HEAD names the checkout of the clone a manual run
    //     started in, so a ref of origin that happens to be called HEAD is never that base.
    def "FR12: with an origin the pin HEAD is refused and origin is not asked, when origin holds #held"() {
        given:
        def planted = gitOutput(work, 'rev-parse', 'refs/heads/develop')
        refs.each { ref ->
            gitOutput(origin, 'update-ref', ref, planted)
        }
        Path log = tempDir.resolve('pinned-head.log')

        when:
        def outcome = resolution(new GitProcessRunner(recordingGit(log).toString())).resolve(clone, 'HEAD', null)

        then: 'the commit origin holds under that name is not bound'
        outcome instanceof ResumeBaseOutcome.Refused

        and: 'the report says why no origin can answer, and how the task goes on'
        def refusal = (outcome as ResumeBaseOutcome.Refused).refusal()
        refusal.reason().contains('started from the commit its clone had checked out')
        refusal.reason().contains('origin holds no such base')
        !refusal.reason().contains('gnomish run')

        and: 'the way on is a remedy of its own, since a returned task would be refused again'
        refusal.remedy() instanceof BaseRemedy.ContinueByHand
        refusal.remedy().action().contains('`gnomish run --dir=<clone> --resume=<task>`')

        and: 'origin received no call'
        recordedSubcommands(log).disjoint(['ls-remote', 'fetch'])

        where:
        held | refs
        'a tag of that name' | ['refs/tags/HEAD']
        'a branch of that name' | ['refs/heads/HEAD']
        'neither' | []
    }

    // FR12 of fix-torn-pair-read (design D11): a pin with a kind is no checkout of a manual run, and the
    //     refresh refuses the name all the same, since HEAD is never a branch or a tag.
    def "FR12: with an origin the pin HEAD of kind #kind is refused and origin is not asked"() {
        given:
        def planted = gitOutput(work, 'rev-parse', 'refs/heads/develop')
        gitOutput(origin, 'update-ref', ref, planted)
        Path log = tempDir.resolve('pinned-head-kind.log')

        when:
        def outcome = resolution(new GitProcessRunner(recordingGit(log).toString())).resolve(clone, 'HEAD', kind)

        then:
        outcome instanceof ResumeBaseOutcome.Refused
        (outcome as ResumeBaseOutcome.Refused).refusal().reason().contains('names the checkout of a clone')

        and: 'origin received no call'
        recordedSubcommands(log).disjoint(['ls-remote', 'fetch'])

        where:
        kind | ref
        BaseRefKind.BRANCH | 'refs/heads/HEAD'
        BaseRefKind.TAG | 'refs/tags/HEAD'
        BaseRefKind.COMMIT | 'refs/tags/HEAD'
    }

    // FR12, FR14 of fix-torn-pair-read: a store git cannot open is no missing checkout.
    def "FR12: with no origin the pin HEAD of a clone that cannot be read is thrown (#kind)"() {
        given:
        gitOutput(clone, 'update-ref', 'HEAD', 'refs/remotes/origin/main')
        FixtureGitConfig.removeRemote(clone, 'origin')
        damage.call(clone.resolve('.git'))

        when:
        resolution().resolve(clone, 'HEAD', null)

        then:
        thrown(BranchTipUnavailableException)

        where:
        kind | damage
        'its store cannot be opened' | RefTables.&cutInHalf
        'git takes its store for an empty one' | RefTables.&loseList
    }
}
