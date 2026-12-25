package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.BaseRefusalReader
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15 of fix-torn-pair-read (design D13; ADR 0006): what the refresh of a base says about a fetch that
 * failed while origin answers. Origin may have refused to serve the base, or the clone could not store
 * what origin sent, so the report gives git's words first and names both causes. The repositories are
 * real: a ref of the clone that names an object the clone does not hold fails every fetch that brings
 * new objects, and an object store that cannot be written takes none.
 */
class UndeliveredBaseRefreshSpec extends Specification implements PlumbingCommitFixture {

    static final String BOTH_CAUSES =
    'either origin refused to serve it, or this clone could not store what origin sent.'
    static final String CHECK_THE_CLONE =
    'In this clone, check the ref or the object git names, and that the repository can be written.'

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()

    private Path clone
    private String advanced

    def setup() {
        def topology = initBaseRefTopology(tempDir)
        Path work = topology[0]
        clone = topology[2]
        gitOutput(clone, 'checkout', '-q', '--detach', 'refs/remotes/origin/main')
        gitOutput(work, 'checkout', 'develop')
        commit(work, 'later.txt', 'later')
        gitOutput(work, 'tag', 'v2.0')
        assert gitExitCode(work, 'push', 'origin', 'develop', 'v2.0') == 0
        advanced = currentHead(work)
    }

    private BaseRefreshOutcome refresh(String base) {
        assert gitExitCode(clone, 'ls-remote', '--exit-code', 'origin', 'refs/heads/main') == 0: 'origin answers'
        new BaseRefresh(runner, VirtualTimeGitRetries.gitInfrastructure()).refresh(clone, base)
    }

    def "FR15: a #kind base a damaged ref of the clone keeps out is refused with git's words first and both causes"() {
        given: 'a ref of no base names an object the clone does not hold'
        loseCommitOf(clone, 'refs/heads/unrelated')

        when:
        def outcome = refresh(name)

        then: 'origin answered, so this is no outage of origin'
        outcome instanceof BaseRefreshOutcome.Refused
        def report = BaseRefusalReader.PINNED_TASK.reasonAndInstruction((outcome as BaseRefreshOutcome.Refused).refusal()).forLog()

        and: "git's own words come before anything the factory says"
        report.startsWith("Git reported: the ${kind} fetch of ${name} exited ")
        report.indexOf('fatal: bad object refs/heads/unrelated') in 1..<report.indexOf("The base ${kind} '${name}' ")

        and: 'both causes are named, and what to check on each side follows them'
        report.contains("${BOTH_CAUSES} On origin, check the credentials and the access to this ${kind}. In this clone, ")
        report.endsWith(CHECK_THE_CLONE + ' Then return the task to work.')

        where:
        kind | name
        'branch' | 'develop'
        'tag' | 'v2.0'
    }

    // A commit is read back as an object, so a fetch that stored it and then failed over an unrelated ref
    //     delivered it. What keeps a commit out is a store that takes no object.
    def "FR15: a commit base the clone cannot store is refused with git's words first and both causes"() {
        given: 'an object store git cannot write'
        def store = [clone.resolve('.git/objects')]
        store.addAll(store[0].toFile().listFiles().findAll {
            it.directory
        }*.toPath())
        store.each { assert it.toFile().setWritable(false) }

        when:
        def outcome = refresh(advanced)

        then:
        outcome instanceof BaseRefreshOutcome.Refused
        def report = BaseRefusalReader.PINNED_TASK.reasonAndInstruction((outcome as BaseRefreshOutcome.Refused).refusal()).forLog()

        and:
        report.startsWith('Git reported: the commit fetch exited ')
        report.indexOf('Permission denied') in 1..<report.indexOf("The base commit ${advanced} ")

        and: 'the missing server option is something to check, and no longer the diagnosis'
        report.contains("${BOTH_CAUSES} On origin, check whether the server speaks git protocol v0 without" +
                " 'uploadpack.allowAnySHA1InWant'")
        report.contains(CHECK_THE_CLONE + ' Then return the task to work. If that is not possible, close this task')

        cleanup:
        store.each { it.toFile().setWritable(true) }
    }

    def "FR15: the advice survives the longest words git can put in front of it"() {
        given:
        def git = new ScriptedGit().answer(['ls-remote'], 0, "${advanced}\tHEAD\n")
        def fetch = GitCommandResult.of(128, '', 'fatal: ' + 'x' * 5_000)

        when:
        def outcome = RefreshedTip.of(git, clone, fetch, 'refs/remotes/origin/develop', 'develop', BaseRefKind.BRANCH)

        then:
        def report = BaseRefusalReader.PINNED_TASK.reasonAndInstruction((outcome as BaseRefreshOutcome.Refused).refusal()).forLog()
        report.contains(BOTH_CAUSES)
        report.endsWith(CHECK_THE_CLONE + ' Then return the task to work.')
    }
}
