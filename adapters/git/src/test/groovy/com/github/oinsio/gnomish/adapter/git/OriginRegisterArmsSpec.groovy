package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR19, FR20 of harden-verification-integrity (design D23 rule 2, D24), on real git and a bare
 * origin: when the replica reconcile moves the local branch to origin's line, the register goes by
 * the six arms of D24's table — forward to origin's under the clone's own as the expected value,
 * kept, or deleted with a discarded diverged line — and never below the clone's.
 *
 * <p>Origin's branch is always at {@code c3} of the line {@code c1 → c2 → c3}; {@code x} is a
 * commit of the clone's own above {@code c1}, off origin's line.
 */
class OriginRegisterArmsSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = "refs/heads/${BRANCH}"
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def underTenure = { String taskId ->
        Optional.of(new ClaimEpoch(7L))
    } as ClaimEpochSource

    private String at(Path repo, String ref) {
        def read = runner.run(repo, 'rev-parse', '--verify', '--quiet', ref)
        read.exitCode() == 0 ? read.stdout().forParsing().trim() : null
    }

    /** Origin's line c1 → c2 → c3, its register at {@code originRegister}; the clone's pair as given. */
    private Map<String, String> pair(String local, String localRegister, String originRegister) {
        def bare = initBareRepo(tempDir, 'origin.git')
        def seed = initWorkingRepo(tempDir, 'seed')
        commit(seed, 'seed.txt', 'seed')
        FixtureGitConfig.addRemote(seed, 'origin', bare.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/main')
        gitOutput(seed, 'checkout', '-b', BRANCH)
        def commits = [:]
        ['c1', 'c2', 'c3'].each { name ->
            commit(seed, "${name}.txt", name)
            commits[name] = at(seed, 'HEAD')
        }
        gitOutput(seed, 'push', 'origin', BRANCH)
        if (originRegister) {
            gitOutput(seed, 'push', 'origin', "${commits[originRegister]}:${REGISTER}")
        }
        def clone = seedClone(tempDir, bare.toString(), tempDir.resolve('clone'))
        commits.x = gitOutput(clone, 'commit-tree', "${commits.c1}^{tree}", '-p', commits.c1, '-m', 'local work, push lost')
        gitOutput(clone, 'update-ref', HEAD, commits[local])
        if (localRegister) {
            gitOutput(clone, 'update-ref', REGISTER, commits[localRegister])
        }
        commits.clone = clone.toString()
        commits
    }

    def "FR19, FR20: #arm — the branch moves to origin's tip and the register #effect"() {
        given:
        def commits = pair(local, localRegister, originRegister)
        def clone = Path.of(commits.clone)
        // The below-the-clone arm warns; OriginObservedPairSpec pins the line itself.
        def logs = LogCaptureSupport.attach(OriginRegisterArms)

        when:
        def outcome = ReplicaPairReconciler.forClone(runner, clone, underTenure).reconcile(TASK, BRANCH)

        then:
        outcome == relation
        at(clone, HEAD) == commits.c3
        at(clone, REGISTER) == (register ? commits[register] : null)

        cleanup:
        logs?.detach()

        where:
        arm | local | localRegister | originRegister | relation | register | effect
        'behind, origin at or above L' | 'c1' | 'c1' | 'c2' | DivergenceOutcome.BEHIND | 'c2' | 'moves forward to origin\'s'
        'behind, origin below L' | 'c2' | 'c2' | 'c1' | DivergenceOutcome.BEHIND | 'c2' | 'stays the clone\'s'
        'behind, no O, L present' | 'c1' | 'c1' | null | DivergenceOutcome.BEHIND | 'c1' | 'stays for the next push'
        'behind, no O, no L' | 'c1' | null | null | DivergenceOutcome.BEHIND | null | 'stays absent'
        'diverged under tenure, O' | 'x' | 'x' | 'c2' | DivergenceOutcome.DIVERGED | 'c2' | 'follows origin\'s'
        'diverged under tenure, no O' | 'x' | 'x' | null | DivergenceOutcome.DIVERGED | null | 'is deleted with the line'
    }

    // Scenario: git/git-task-persistence / A fetched register below the clone's is not written
    def "FR19, FR20: origin's register below the clone's is not written, and one warning names both — #posture"() {
        given: 'the clone registered a commit above the one origin registers, on the same line'
        def commits = pair(local, local, originRegister)
        def clone = Path.of(commits.clone)
        def logs = LogCaptureSupport.attach(OriginRegisterArms)

        when:
        def outcome = ReplicaPairReconciler.forClone(runner, clone, underTenure).reconcile(TASK, BRANCH)

        then:
        outcome == relation
        at(clone, REGISTER) == commits[local]
        def warnings = logs.list.findAll { it.formattedMessage.startsWith(OperatorEvent.ORIGIN_REGISTER_BELOW_CLONE.head()) }
        warnings.size() == 1
        warnings[0].level == Level.WARN
        warnings[0].formattedMessage.contains(commits[local])
        warnings[0].formattedMessage.contains(commits[originRegister])
        warnings[0].formattedMessage.contains("taskId=${TASK}")

        cleanup:
        logs?.detach()

        where:
        posture             | local | originRegister | relation
        'the branch equal'  | 'c3'  | 'c2'           | DivergenceOutcome.EQUAL
        'the branch behind' | 'c2'  | 'c1'           | DivergenceOutcome.BEHIND
    }
}
