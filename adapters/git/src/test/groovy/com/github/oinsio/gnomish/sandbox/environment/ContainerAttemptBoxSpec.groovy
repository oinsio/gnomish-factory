package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.AdmittedHarvest
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8 of harden-verification-integrity (design D11; ADR 0021) against a real daemon: the run's round
 * box, the round role's live box keyed by the round's token, gives every round a box created for it
 * at the tip its token names. Whatever an earlier attempt left outside the working copy — a shim in a
 * declared home directory, a file in {@code /tmp}, a running process — does not reach the next
 * attempt's box, whose only input from the earlier one is the branch, and the earlier box is gone.
 */
@IgnoreIf({
    !GiteaAvailability.dockerAvailable()
})
class ContainerAttemptBoxSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'fresh-1'
    static final String BRANCH = 'gnomish/fresh-1'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '512m', 256L, '10g')
    /** A process a round leaves behind, named by an argument no image process carries. */
    static final String LEFTOVER = 'sleep 6123'

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()
    private final DockerCli docker = new DockerCli()
    private final String key = 'fresh-' + System.nanoTime()
    private Path clone
    private RoundBox box

    def setupSpec() {
        GitSandboxImage.ensureBuilt()
    }

    def setup() {
        clone = initWorkingRepo(tempDir, 'factory-clone')
        commit(clone, 'seed.txt', 'seed')
        gitOutput(clone, 'branch', BRANCH)
        gitOutput(clone, 'update-ref', 'refs/gnomish-factory/fresh-1', 'refs/heads/' + BRANCH)
        box = new RoundBox({ RoundToken served ->
            new ContainerTaskExecutionEnvironment(
                    BoxEquipmentFixture.forBox(docker, GitSandboxImage.IMAGE, LIMITS, new VirtualClock()),
                    BoxNames.cell(key), new BoxGitLink(clone, new ContainerHarvestFetch(runner, clone)),
                    ChildEnvAllowlist.none(), StampFixture.tracked())
        }, runner, clone, TASK, new CurrentRound())
    }

    def cleanup() {
        box?.dispose()
        // Whatever a box an earlier round left behind would leak if the round box failed to retire it.
        def own = 'label=' + FactoryDockerLabels.taskLabelAssignment(key)
        [
            ['ps', '-aq'],
            ['volume', 'ls', '-q'],
            ['network', 'ls', '-q']
        ].each { List<String> listing ->
            def ids = docker.run(listing + ['--filter', own]).stdout().forParsing().readLines()*.strip().findAll {
                it
            }
            def remove = listing[0] == 'ps' ? ['rm', '-f'] : [listing[0], 'rm']
            ids.each { docker.run(remove + [it]) }
        }
    }

    private RoundToken tip() {
        RoundToken.of(gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH))
    }

    private static String inBox(TaskExecutionEnvironment e, String script) {
        def handle = e.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8).trim()
        handle.waitForExit()
        out
    }

    /** The number of processes in {@code e} whose command line starts with {@link #LEFTOVER}. */
    private static int leftovers(TaskExecutionEnvironment e) {
        inBox(e, "for p in /proc/[0-9]*; do tr '\\0' ' ' < \$p/cmdline 2>/dev/null; echo; done | grep -c '^" + LEFTOVER + "'; true")
                .readLines().last() as int
    }

    /** The round-box containers of this spec's key that are running. */
    private Set<String> runningRoundBoxes() {
        def result = docker.run([
            'ps',
            '-q',
            '--filter',
            'label=' + FactoryDockerLabels.taskLabelAssignment(key),
            '--filter',
            'label=' + FactoryDockerLabels.ROLE_LABEL + '=' + ObjectRole.MAIN_BOX.label()
        ])
        assert result.ok(): "docker ps failed: ${result.stderr()}"
        result.stdout().forParsing().readLines()*.strip().findAll { it }.toSet()
    }

    /** The first attempt's work, admitted onto the branch as its round's close admits it (design D18). */
    private void commitAndAdmit(TaskExecutionEnvironment first) {
        inBox(first, "echo work > work.txt && git add -A && git commit -q -m 'attempt one'")
        first.harvest()
        assert AdmittedHarvest.admitted(AdmittedHarvest.admit(clone, TASK))
    }

    // Scenario: sandbox/execution-environment / Fresh box resets out-of-branch poisoning
    def "FR8: the next attempt starts in a box holding only the image and the branch state"() {
        given: 'the first attempt poisons its box outside the working copy and commits its work'
        def first = box.forRound(tip(), TestLaws.empty())
        // The poison goes where the gnome may write outside its working copy: a declared home
        //     directory and /tmp (the home itself and its startup files are root-owned, design D14 of
        //     add-sandbox-base-image).
        inBox(first, 'mkdir -p $HOME/.cache/shims /tmp/shims && echo "echo hijacked" > $HOME/.cache/shims/git && echo x > /tmp/shims/marker')
        def poisoned = inBox(first, 'ls $HOME/.cache/shims/git /tmp/shims/marker').readLines().size()
        commitAndAdmit(first)

        when: 'the next round opens on the moved tip'
        def second = box.forRound(tip(), TestLaws.empty())

        then: 'it runs in another box'
        poisoned == 2
        !second.is(first)

        and: 'nothing the first attempt left outside the working copy survived'
        inBox(second, 'ls $HOME/.cache/shims /tmp/shims 2>/dev/null; true') == ''
        inBox(second, 'test -d $HOME/.cache && test -w $HOME/.cache && echo writable') == 'writable'

        and: 'the branch state arrived: the committed work, on top of the seed, under the image\'s own git'
        inBox(second, 'cat work.txt') == 'work'
        inBox(second, 'cat seed.txt') == 'seed'
        inBox(second, 'git log -1 --format=%s') == 'attempt one'
    }

    // Scenario: sandbox/execution-environment / A retry starts in a new box
    def "FR8: the next attempt's round runs in a box created for it, and the previous box is not running"() {
        given:
        def first = box.forRound(tip(), TestLaws.empty())
        def firstBoxes = runningRoundBoxes()
        commitAndAdmit(first)

        when:
        def second = box.forRound(tip(), TestLaws.empty())
        def secondBoxes = runningRoundBoxes()

        then: 'one round box ran each time, and they are two'
        !second.is(first)
        firstBoxes.size() == 1
        secondBoxes.size() == 1
        firstBoxes.intersect(secondBoxes).isEmpty()
    }

    // Scenario: sandbox/execution-environment / A process left by a round does not reach the next attempt
    def "FR8: a process a round left running is absent from the next attempt's box"() {
        given: 'the first round leaves a process running in its box'
        def first = box.forRound(tip(), TestLaws.empty())
        inBox(first, 'nohup ' + LEFTOVER + ' >/dev/null 2>&1 &')
        def leftBehind = leftovers(first)
        commitAndAdmit(first)

        when:
        def second = box.forRound(tip(), TestLaws.empty())

        then:
        leftBehind == 1
        leftovers(second) == 0
    }
}
