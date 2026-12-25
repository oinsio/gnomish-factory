package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR13 of tighten-spec-contract (design D13): the touchpoint fetch moves the task branch and the
 * factory register in one transfer, and falls back to the branch alone only when origin carries
 * no register for the task. FR20 of harden-verification-integrity (design D24): it answers what it
 * observed — origin's tip and register as it landed them, or unobserved after exactly one fetch.
 * FR3 of fix-torn-pair-read (design D2): what it observed is what the fetch itself reported.
 * {@link TouchpointFetchReportSpec} shows the same on real git.
 */
class TouchpointFetchSpec extends Specification {

    private static final Path CLONE = Path.of('/clone')
    private static final String TIP = 'a' * 40
    private static final String REGISTERED = 'c' * 40

    /** The refspecs one fetch named: what follows the remote. */
    private static List<String> refspecsOf(ScriptedGit.Call call) {
        def argv = call.command()
        argv.drop(argv.indexOf('--end-of-options') + 2)
    }

    private static final String TRACKING = 'refs/remotes/origin/gnomish/T-1'
    private static final String REGISTER = 'refs/gnomish-factory/T-1'
    private static final String REGISTER_COPY = 'refs/remotes/origin/gnomish-factory/T-1'

    /** What a fetch into the tracking names prints for a pair it means to land. */
    private static final String LANDED_BOTH =
    "* ${'0' * 40} ${TIP} ${TRACKING}\n* ${'0' * 40} ${REGISTERED} ${REGISTER_COPY}\n"

    /** git's refusal of a fetch whose register origin does not carry. */
    private static final GitCommandResult NO_REGISTER =
    GitCommandResult.of(128, '', "fatal: couldn't find remote ref ${REGISTER}\n")

    /**
     * A git whose fetches answer in turn. The only ref it lets anyone read is the fetched copy of the
     * register, which the deletion of that copy reads first: a read of any other ref fails the spec.
     */
    private static ScriptedGit fetching(GitCommandResult... fetches) {
        ScriptedGit.reftableClone()
                .answers(['fetch'], fetches)
                .holds(REGISTER_COPY, REGISTERED)
                .answer(['update-ref'], 0)
    }

    def "FR13, FR20: one transfer names the branch and the register, and answers the pair it landed — #landing"() {
        given:
        def git = fetching(ScriptedGit.fetched((TRACKING): TIP, (destination): REGISTERED))

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', landing)

        then:
        git.calls(['fetch']).size() == 1
        refspecsOf(git.calls(['fetch'])[0]) == [
            '+gnomish/T-1:refs/remotes/origin/gnomish/T-1',
            "+refs/gnomish-factory/T-1:${destination}".toString()
        ]
        seen == new OriginObservation.Observed(TIP, Optional.of(REGISTERED))

        and: 'FR3 of fix-torn-pair-read: the pair is the report of that fetch, and no ref was read back'
        git.calls(['fetch'])[0].argv.containsAll([
            '--atomic',
            '--porcelain',
            '--verbose'
        ])
        git.calls(['show-ref']).isEmpty()
        git.calls(['update-ref']).isEmpty()

        where:
        landing | destination
        TouchpointFetch.Landing.IN_PLACE | REGISTER
        TouchpointFetch.Landing.TRACKING | REGISTER_COPY
    }

    def "FR20: any failure but a missing register is unobserved after exactly one fetch — #why"() {
        given:
        def failed = GitCommandResult.of(exit, printed, stderr, termination)
        def git = fetching(failed)

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)

        then:
        seen == new OriginObservation.Unobserved(failed)
        git.calls(['fetch']).size() == 1
        git.calls(['show-ref']).isEmpty()
        git.calls(['update-ref']).isEmpty()

        where:
        why | exit | printed | stderr | termination
        'unreachable' | 128 | '' | 'fatal: unable to access origin\n' | Termination.EXITED
        'no branch at origin' | 128 | '' | "fatal: couldn't find remote ref gnomish/T-1\n" | Termination.EXITED
        // The next three printed the line of each ref, which counts only after a zero exit
        //     (FR3 of fix-torn-pair-read).
        // The branch refspec is forced (D24 as amended 2026-12-03), so a rejection that is still
        // possible is a ref the clone cannot write: git's words for one standing under its name.
        'a rejected update' | 254 | LANDED_BOTH | "error: 'refs/remotes/origin/gnomish/T-1/x' exists; cannot create 'refs/remotes/origin/gnomish/T-1'\n" | Termination.EXITED
        'cut off on deadline' | 0 | LANDED_BOTH | '' | Termination.TIMED_OUT
        'interrupted' | 0 | LANDED_BOTH | '' | Termination.INTERRUPTED
    }

    def "FR13, FR20: a branch origin holds no register for is fetched alone, and the clone's fetched copy is removed"() {
        given:
        def git = fetching(NO_REGISTER, ScriptedGit.fetched((TRACKING): TIP))

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.IN_PLACE)

        then: 'origin answered: observed, with no register'
        seen == new OriginObservation.Observed(TIP, Optional.empty())
        git.calls(['fetch']).size() == 2
        refspecsOf(git.calls(['fetch'])[1]) == [
            '+gnomish/T-1:refs/remotes/origin/gnomish/T-1'
        ]

        and: 'FR3 of fix-torn-pair-read: the tip is the report of the second fetch, and was not read back'
        git.calls(['fetch'])[1].argv.containsAll(['--porcelain', '--verbose'])
        git.calls(['show-ref', '*', TRACKING]).isEmpty()

        and: 'the copy is deleted under the value it was read at'
        git.calls(['update-ref']).size() == 1
        git.calls(['update-ref'])[0].argv.contains(
        "update refs/remotes/origin/gnomish-factory/T-1 ${'0' * 40} ${REGISTERED}".toString())
    }

    def "FR20: a deletion of the fetched copy that lost to a later fetch leaves a trace only then — #deletion"() {
        given:
        def git = ScriptedGit.reftableClone()
                .answers(['fetch'], NO_REGISTER, ScriptedGit.fetched((TRACKING): TIP))
                .holds(REGISTER_COPY, REGISTERED)
                .answer(['update-ref'], exit, '', stderr)

        when:
        def lines = LogCaptureSupport.capture(TouchpointFetch, Level.DEBUG) {
            assert new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)
            == new OriginObservation.Observed(TIP, Optional.empty())
        }

        then:
        lines.count {
            it.formattedMessage.contains('was not removed')
        } == traces

        where:
        deletion | exit | stderr | traces
        'landed' | 0 | '' | 0
        'lost' | 1 | 'fatal: cannot lock ref\n' | 1
    }

    def "FR20: a branch-alone fetch that fails is unobserved, and nothing is deleted"() {
        given:
        def alone = GitCommandResult.of(128, '', 'fatal: unable to access origin\n')
        def git = fetching(NO_REGISTER, alone)

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)

        then:
        seen == new OriginObservation.Unobserved(alone)
        git.calls(['update-ref']).isEmpty()
    }

    // FR3 of fix-torn-pair-read (design D2): a report that is not whole is no observation. A missing
    //     register line in particular is not "origin carries no register", which only git's own
    //     refusal of the fetch says.
    def "FR3, FR20: a fetch that exits zero without reporting the whole pair is unobserved: #missing"() {
        given:
        def fetched = GitCommandResult.of(0, printed, '')
        def git = fetching(fetched)

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)

        then: 'origin was not observed, after one fetch, and nothing was deleted'
        seen == new OriginObservation.Unobserved(fetched)
        (seen as OriginObservation.Unobserved).why().contains('touchpoint fetch')
        git.calls(['fetch']).size() == 1
        git.calls(['update-ref']).isEmpty()

        where:
        missing | printed
        'nothing was printed' | ''
        'the branch line is missing' | LANDED_BOTH.readLines()[1] + '\n'
        'the register line is missing' | LANDED_BOTH.readLines()[0] + '\n'
        'the output was cut inside the register line' | LANDED_BOTH.take(LANDED_BOTH.length() - 3)
        'the output was cut inside the branch line' | LANDED_BOTH.take(60)
    }

    def "FR3, FR20: a fetch of the branch alone that exits zero without reporting its tip is unobserved: #printed"() {
        given:
        def alone = GitCommandResult.of(0, printed, '')
        def git = fetching(NO_REGISTER, alone)

        expect:
        new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)
                == new OriginObservation.Unobserved(alone)

        where:
        printed << [
            '',
            LANDED_BOTH.take(60)
        ]
    }

    // FR3 of fix-torn-pair-read: a reporting fetch over HTTP also names its requests on standard error.
    def "FR13: a missing register is recognized beside the lines a verbose fetch adds"() {
        given:
        def refused = GitCommandResult.of(128, '', "POST git-upload-pack (625 bytes)\nfatal: couldn't find remote ref ${REGISTER}\n")
        def git = fetching(refused, ScriptedGit.fetched((TRACKING): TIP))

        expect:
        new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)
                == new OriginObservation.Observed(TIP, Optional.empty())
    }
}
