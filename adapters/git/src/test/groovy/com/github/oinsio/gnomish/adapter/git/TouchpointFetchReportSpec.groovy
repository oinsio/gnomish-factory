package com.github.oinsio.gnomish.adapter.git

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3 of fix-torn-pair-read (design D2), on real git and a bare origin: what a touchpoint fetch
 * answers about origin's pair is what that fetch itself reported. The clone's refs may already hold
 * the result of a later fetch when the answer is built, so the spec puts that later fetch exactly
 * there, right after the first one returned.
 */
class TouchpointFetchReportSpec extends Specification implements BareGitRepoFixture {

    private static final String TASK = 'T-1'
    private static final String BRANCH = 'gnomish/T-1'
    private static final String HEAD = "refs/heads/${BRANCH}"
    private static final String TRACKING = 'refs/remotes/origin/gnomish/T-1'
    private static final String REGISTER = 'refs/gnomish-factory/T-1'
    private static final String REGISTER_COPY = 'refs/remotes/origin/gnomish-factory/T-1'

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()
    private Path writer
    private Path clone
    private String registered
    private String tip

    /** Origin holds the branch one commit above its register, and the clone fetched neither. */
    def setup() {
        writer = initTaskWorkingRepo(tempDir, TASK)
        def origin = addConvergedOrigin(writer, tempDir)
        registered = currentHead(writer)
        commit(writer, 'b.txt', 'second')
        tip = currentHead(writer)
        clone = initWorkingRepo(tempDir, 'clone')
        FixtureGitConfig.addRemote(clone, 'origin', origin.toString())
    }

    // Scenario: git/git-task-persistence / Another fetch between the transfer and its use changes no observation
    def "FR3: a second fetch that moves the refs after the first one returned changes no answer: #landing"() {
        given: 'a git beside which origin moves on and another process fetches it, as soon as the first fetch returned'
        push("${tip}:${HEAD}", "${registered}:${REGISTER}")
        String laterRegister = null
        String laterTip = null
        def git = new ActsAfterGitCall(runner, { List<String> argv ->
            argv.contains('fetch')
        }, {
            commit(writer, 'c.txt', 'third')
            laterRegister = currentHead(writer)
            commit(writer, 'd.txt', 'fourth')
            laterTip = currentHead(writer)
            push("${laterTip}:${HEAD}", "${laterRegister}:${REGISTER}")
            new TouchpointFetch(runner).fetch(clone, TASK, BRANCH, landing)
        })

        when:
        def seen = new TouchpointFetch(git).fetch(clone, TASK, BRANCH, landing)

        then: 'the answer names the pair the first fetch landed'
        seen == new OriginObservation.Observed(tip, Optional.of(registered))

        and: 'the refs hold the later pair by now'
        git.hasActed()
        gitOutput(clone, 'rev-parse', TRACKING) == laterTip
        gitOutput(clone, 'rev-parse', register) == laterRegister

        where:
        landing | register
        TouchpointFetch.Landing.IN_PLACE | REGISTER
        TouchpointFetch.Landing.TRACKING | REGISTER_COPY
    }

    // Scenario: git/git-task-persistence / Another fetch between the transfer and its use changes no observation
    def "FR3: the fetch of a branch without a register answers its own tip too"() {
        given: 'origin carries the branch alone, and moves on as soon as the fetch of the branch alone returned'
        push("${tip}:${HEAD}")
        String laterTip = null
        def git = new ActsAfterGitCall(runner, { List<String> argv ->
            argv.contains('fetch') && !argv.any { it.contains(REGISTER) }
        }, {
            commit(writer, 'c.txt', 'third')
            laterTip = currentHead(writer)
            push("${laterTip}:${HEAD}")
            new TouchpointFetch(runner).fetch(clone, TASK, BRANCH, TouchpointFetch.Landing.TRACKING)
        })

        when:
        def seen = new TouchpointFetch(git).fetch(clone, TASK, BRANCH, TouchpointFetch.Landing.TRACKING)

        then:
        seen == new OriginObservation.Observed(tip, Optional.empty())
        git.hasActed()
        gitOutput(clone, 'rev-parse', TRACKING) == laterTip
    }

    // Scenario: git/git-task-persistence / An unchanged pair is still reported
    def "FR3: a pair the clone already holds is answered with the values origin holds: #landing"() {
        given: 'an earlier touchpoint fetch landed the pair'
        push("${tip}:${HEAD}", "${registered}:${REGISTER}")
        new TouchpointFetch(runner).fetch(clone, TASK, BRANCH, landing)
        assert gitOutput(clone, 'rev-parse', TRACKING) == tip

        expect:
        new TouchpointFetch(runner).fetch(clone, TASK, BRANCH, landing) ==
                new OriginObservation.Observed(tip, Optional.of(registered))

        where:
        landing << TouchpointFetch.Landing.values().toList()
    }

    private void push(CharSequence... refspecs) {
        assert runner.run(writer, (['push', 'origin']+ refspecs*.toString()) as String[]).exitCode() == 0
    }
}
