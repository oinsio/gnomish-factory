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

    private static ScriptedGit landing(GitCommandResult... fetches) {
        ScriptedGit.reftableClone()
                .answers(['fetch'], fetches)
                .answer([
                    'rev-parse',
                    '--verify',
                    '--quiet',
                    'refs/remotes/origin/gnomish/T-1'
                ], 0, TIP + '\n')
                .answer([
                    'rev-parse',
                    '--verify',
                    '--quiet',
                    'refs/gnomish-factory/T-1'
                ], 0, REGISTERED + '\n')
                .answer([
                    'rev-parse',
                    '--verify',
                    '--quiet',
                    'refs/remotes/origin/gnomish-factory/T-1'
                ], 0, REGISTERED + '\n')
                .answer(['update-ref'], 0)
    }

    def "FR13, FR20: one transfer names the branch and the register, and answers the pair it landed — #landing"() {
        given:
        def git = landing(GitCommandResult.of(0, '', ''))

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', landing)

        then:
        git.calls(['fetch']).size() == 1
        refspecsOf(git.calls(['fetch'])[0]) == [
            '+gnomish/T-1:refs/remotes/origin/gnomish/T-1',
            "+refs/gnomish-factory/T-1:${destination}".toString()
        ]
        seen == new OriginObservation.Observed(TIP, Optional.of(REGISTERED))
        git.calls(['update-ref']).isEmpty()

        where:
        landing | destination
        TouchpointFetch.Landing.IN_PLACE | 'refs/gnomish-factory/T-1'
        TouchpointFetch.Landing.TRACKING | 'refs/remotes/origin/gnomish-factory/T-1'
    }

    def "FR20: any failure but a missing register is unobserved after exactly one fetch — #why"() {
        given:
        def failed = GitCommandResult.of(exit, '', stderr, termination)
        def git = landing(failed)

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)

        then:
        seen == new OriginObservation.Unobserved(failed)
        git.calls(['fetch']).size() == 1
        git.calls(['rev-parse', '--verify']).isEmpty()
        git.calls(['update-ref']).isEmpty()

        where:
        why | exit | stderr | termination
        'unreachable' | 128 | 'fatal: unable to access origin\n' | Termination.EXITED
        'no branch at origin' | 128 | "fatal: couldn't find remote ref gnomish/T-1\n" | Termination.EXITED
        // The branch refspec is forced (D24 as amended 2026-12-03), so a rejection that is still
        // possible is a ref the clone cannot write: git's words for one standing under its name.
        'a rejected update' | 254 | "error: 'refs/remotes/origin/gnomish/T-1/x' exists; cannot create 'refs/remotes/origin/gnomish/T-1'\n" | Termination.EXITED
        'cut off on deadline' | 0 | '' | Termination.TIMED_OUT
    }

    def "FR13, FR20: a branch origin holds no register for is fetched alone, and the clone's fetched copy is removed"() {
        given:
        def git = landing(
                GitCommandResult.of(128, '', "fatal: couldn't find remote ref refs/gnomish-factory/T-1\n"),
                GitCommandResult.of(0, '', ''))

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.IN_PLACE)

        then: 'origin answered: observed, with no register'
        seen == new OriginObservation.Observed(TIP, Optional.empty())
        git.calls(['fetch']).size() == 2
        refspecsOf(git.calls(['fetch'])[1]) == [
            '+gnomish/T-1:refs/remotes/origin/gnomish/T-1'
        ]

        and: 'the copy is deleted under the value it was read at'
        git.calls(['update-ref']).size() == 1
        git.calls(['update-ref'])[0].argv.contains(
        "update refs/remotes/origin/gnomish-factory/T-1 ${'0' * 40} ${REGISTERED}".toString())
    }

    def "FR20: a deletion of the fetched copy that lost to a later fetch leaves a trace only then — #deletion"() {
        given:
        def git = ScriptedGit.reftableClone()
                .answers(['fetch'], GitCommandResult.of(128, '', "fatal: couldn't find remote ref refs/gnomish-factory/T-1\n"),
                GitCommandResult.of(0, '', ''))
                .answer([
                    'rev-parse',
                    '--verify',
                    '--quiet',
                    'refs/remotes/origin/gnomish/T-1'
                ], 0, TIP + '\n')
                .answer([
                    'rev-parse',
                    '--verify',
                    '--quiet',
                    'refs/remotes/origin/gnomish-factory/T-1'
                ], 0, REGISTERED + '\n')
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
        def git = landing(GitCommandResult.of(128, '', "fatal: couldn't find remote ref refs/gnomish-factory/T-1\n"), alone)

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)

        then:
        seen == new OriginObservation.Unobserved(alone)
        git.calls(['update-ref']).isEmpty()
    }

    def "FR20: a fetch that exits zero without landing the ref is unobserved — #landed"() {
        given:
        def fetched = GitCommandResult.of(0, '', '')
        def git = ScriptedGit.reftableClone()
                .answers(['fetch'], first, fetched)
                .answer([
                    'rev-parse',
                    '--verify',
                    '--quiet',
                    'refs/remotes/origin/gnomish/T-1'
                ], 1)
                .answer(['rev-parse'], 1)
                .answer(['update-ref'], 0)

        when:
        def seen = new TouchpointFetch(git).fetch(CLONE, 'T-1', 'gnomish/T-1', TouchpointFetch.Landing.TRACKING)

        then:
        seen instanceof OriginObservation.Unobserved
        (seen as OriginObservation.Unobserved).why().contains('touchpoint fetch')

        where:
        landed | first
        'with register' | GitCommandResult.of(0, '', '')
        'branch alone' | GitCommandResult.of(128, '', "fatal: couldn't find remote ref refs/gnomish-factory/T-1\n")
    }
}
