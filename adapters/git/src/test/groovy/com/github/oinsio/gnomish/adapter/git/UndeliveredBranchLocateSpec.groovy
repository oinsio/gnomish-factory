package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR15 of fix-torn-pair-read (design D13): which answer the locate gives for a touchpoint fetch that
 * failed. Origin is asked about every fetch that ran to its own exit in a clone with an origin, and
 * only "origin carries the branch" is answered as undelivered. That answer is retried like an
 * unanswered origin; every other answer stays what it was. Specified against {@link ScriptedGit},
 * because the subject is which question is asked and how often.
 */
class UndeliveredBranchLocateSpec extends Specification {

    static final Path CLONE = Path.of('/clone')
    static final String TASK = 'PROJ-7'
    static final String TRACKING = TaskBranchRefs.tracking(TASK)
    static final String REGISTER = FactoryRegisterRefs.of(TASK).name()
    static final String TIP = 'a' * 40

    static final GitCommandResult FAILED = GitCommandResult.of(1, '', 'fatal: bad object refs/heads/unrelated')
    static final GitCommandResult CUT_OFF = GitCommandResult.of(143, '', '', Termination.TIMED_OUT)
    static final GitCommandResult INVALID = GitCommandResult.of(128, '', FetchRefusalSpec.FETCH_REFUSAL)

    static final GitCommandResult CARRIES = GitCommandResult.of(0, "${TIP}\trefs/heads/gnomish/${TASK}\n", '')
    static final GitCommandResult ABSENT = GitCommandResult.of(0, '', '')
    static final GitCommandResult UNKNOWN = GitCommandResult.of(128, '', 'fatal: unable to access origin')

    def "FR15: with #copy, a failed fetch of a branch origin carries is answered as undelivered, once the budget is spent"() {
        given:
        def git = originThat(CARRIES, held).answer(['fetch'], FAILED)

        when:
        def location = locate(git)

        then: "the reason is git's own, and it says that origin carries the branch"
        reasonOf(location, held).contains('origin carries gnomish/PROJ-7')
        reasonOf(location, held).contains('fatal: bad object refs/heads/unrelated')

        and: 'every attempt fetched, and asked origin once'
        git.calls(['fetch']).size() == GitInfrastructureRetry.DEFAULT_ATTEMPTS
        git.calls(['ls-remote']).size() == GitInfrastructureRetry.DEFAULT_ATTEMPTS

        where:
        copy | held
        'an earlier copy in the clone' | true
        'no copy in the clone' | false
    }

    // Scenario: tracker/tracker-take / A transfer cut by the network settles within the retry
    def "FR15: with #copy, an attempt that delivers after a failed one gives the ordinary observed answer"() {
        given:
        def git = originThat(CARRIES, held)
                .answers(['fetch'], FAILED, ScriptedGit.fetched((TRACKING): TIP, (REGISTER): TIP))

        expect:
        locate(git) == new BranchLocation.RemoteTracking(
                new BranchLocation.OriginRead.Observed(TIP, Optional.of(TIP)))
        git.calls(['fetch']).size() == 2

        where:
        copy | held
        'an earlier copy in the clone' | true
        'no copy in the clone' | false
    }

    def "FR15: an earlier copy stays unobserved after one fetch when #situation"() {
        given:
        def git = originThat(answer, true, configured).answer(['fetch'], fetch)

        when:
        def location = locate(git) as BranchLocation.RemoteTracking

        then:
        location.origin() instanceof BranchLocation.OriginRead.Unobserved
        (location.origin() as BranchLocation.OriginRead.Unobserved).ref() == TRACKING

        and: 'origin is asked only about a fetch that ran to its own exit, in a clone that has an origin'
        git.calls(['fetch']).size() == 1
        git.calls(['ls-remote']).size() == asked

        where:
        situation | answer | configured | fetch || asked
        'origin does not answer' | UNKNOWN | true | FAILED || 1
        'origin answers that it holds no such branch' | ABSENT | true | FAILED || 1
        'the clone has no origin' | CARRIES | false | FAILED || 0
        'the fetch was cut off' | CARRIES | true | CUT_OFF || 0
    }

    // Scenario: tracker/tracker-take / Fetch failure never forks a duplicate branch
    // Scenario: tracker/tracker-take / Every non-confirming locate failure is infrastructure
    def "FR15: with no copy in the clone, #situation is answered #expected.simpleName"() {
        given:
        def git = originThat(answer, false, configured).answer(['fetch'], fetch)

        expect:
        expected.isInstance(locate(git))
        git.calls(['fetch']).size() == attempts

        where:
        situation | answer | configured | fetch || expected | attempts
        'an origin that does not answer' | UNKNOWN | true | FAILED || BranchLocation.Unavailable | 3
        'a cut-off fetch of a branch origin carries' | CARRIES | true | CUT_OFF || BranchLocation.Unavailable | 3
        'an origin that holds no such branch' | ABSENT | true | FAILED || BranchLocation.NotFound | 1
        'a clone that has no origin' | CARRIES | false | FAILED || BranchLocation.NotFound | 1
    }

    def "FR15: a refusal of object validation is answered first, and asks origin nothing beside an earlier copy"() {
        given:
        def git = originThat(CARRIES, true).answer(['fetch'], INVALID)

        expect:
        locate(git) instanceof BranchLocation.Refused
        git.calls(['fetch']).size() == 1
        git.calls(['ls-remote']).isEmpty()
    }

    /** A clone without the local branch, with an earlier tracking ref or none, whose origin gives {@code answer}. */
    private static ScriptedGit originThat(GitCommandResult answer, boolean held, boolean configured = true) {
        def git = ScriptedGit.reftableClone()
        if (held) {
            git.holds(TRACKING, 'b' * 40)
        }
        git.misses().answer(['ls-remote'], answer).answer(['remote', 'get-url'], configured ? 0 : 2)
    }

    private static BranchLocation locate(ScriptedGit git) {
        new TaskBranchLocator(git, VirtualTimeGitRetries.gitInfrastructure()).locate(CLONE, TASK)
    }

    /** The reason of the undelivered member the answer must be, the copy's ref checked on the way. */
    private static def reasonOf(BranchLocation location, boolean held) {
        if (!held) {
            assert location instanceof BranchLocation.Undelivered
            return location.reason()
        }
        def origin = (location as BranchLocation.RemoteTracking).origin()
        assert origin instanceof BranchLocation.OriginRead.Undelivered
        assert origin.ref() == TRACKING
        origin.reason()
    }
}
