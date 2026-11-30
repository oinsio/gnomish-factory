package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.EnvironmentSalvage
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.SalvageImports
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.InstantSource
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR9, NFR-R4, design D20 of harden-verification-integrity (task 2.4), on a real daemon: a resume
 * reaches the box an earlier tenure left only through a salvage helper over its volume. A stopped
 * box is salvaged and stays stopped; a box still running is stopped first; a volume whose container
 * is gone is salvaged; the helper holds no process of the old box; a second resume over an already
 * salvaged box commits nothing.
 *
 * <p>The earlier tenure is a box created by one ownership; the resume is a {@link
 * ContainerEnvironments} under another instance, as a second factory process is.
 */
@IgnoreIf({
    !GiteaAvailability.dockerAvailable()
})
class KeptBoxSalvageContainerSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'salv-1'
    static final String BRANCH = 'gnomish/salv-1'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '512m', 256L, '10g')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    private final InstantSource clock = new VirtualClock()
    private final String key = 'kept-salv-' + System.nanoTime()
    private Path source

    def setupSpec() {
        GitSandboxImage.ensureBuilt()
    }

    def setup() {
        source = initWorkingRepo(tempDir, 'factory-clone')
        new File(source.toFile(), 'seed.txt').text = 'seed'
        commitAll(source)
        gitOutput(source, 'branch', BRANCH)
        // The branch starts at a registered closing commit, as STARTED leaves it (design D13 of tighten-spec-contract).
        gitOutput(source, 'update-ref', 'refs/gnomish-factory/' + TASK, 'refs/heads/' + BRANCH)
    }

    def cleanup() {
        [
            'ps -aq',
            'volume ls -q',
            'network ls -q'
        ].each { listing ->
            def kind = listing.split(' ')[0]
            def args = ['docker'] + listing.split(' ').toList() + [
                '--filter',
                'label=' + FactoryDockerLabels.taskLabelAssignment(key)
            ]
            def ids = run(args).readLines().findAll { !it.isBlank() }
            ids.each {
                run(kind == 'ps' ? ['docker', 'rm', '-f', it] : [
                    'docker',
                    kind,
                    'rm',
                    '-f',
                    it
                ])
            }
        }
    }

    private BoxGitLink link() {
        new BoxGitLink(source, new ContainerHarvestFetch(runner, source))
    }

    /** The box of the earlier tenure, created and left with an uncommitted tail. */
    private ContainerTaskExecutionEnvironment earlierBox() {
        def e = new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(new DockerCli(), GitSandboxImage.IMAGE, LIMITS, clock),
                BoxNames.cell(key), link(), ChildEnvAllowlist.none(), StampFixture.tracked('proj-1', TASK))
        e.materialize(BRANCH, null)
        inBox(e, "echo 'half-done' > tail.txt")
        e
    }

    /** The resuming process's environments: the same task and project, another instance. */
    private ContainerEnvironments resume() {
        def ownership = RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', new InstanceId('proj-test-instance', 'resume2'), TASK,
                StampFixture.HELD)
        new ContainerEnvironments(BoxEquipmentFixture.forBox(new DockerCli(), GitSandboxImage.IMAGE, LIMITS, clock), key,
                link(), ChildEnvAllowlist.none(), ownership, {
                    -> DenialRestoration.none()
                }, [])
    }

    /** The salvage a resume runs in the helper, observing the old box as the helper sees it. */
    private KeptWorkSalvage salvage(List<Boolean> oldRunning, List<String> helperProcesses = []) {
        { TaskExecutionEnvironment helper ->
            oldRunning << running(box())
            helperProcesses << inBox(helper, 'for p in /proc/[0-9]*; do tr "\\000" " " < $p/cmdline; echo; done')
            new EnvironmentSalvage(helper, ClaimEpochSource.NONE, SalvageImports.over(source, runner)).salvageHarvested(TASK).settled()
        } as KeptWorkSalvage
    }

    private String box() {
        'gnomish-box-' + key + '-s1'
    }

    private String tip() {
        gitOutput(source, 'rev-parse', 'refs/heads/' + BRANCH)
    }

    private void salvageLanded() {
        assert gitOutput(source, 'log', '-1', '--format=%s', BRANCH) == 'gnomish: salvage'
        assert gitOutput(source, 'show', BRANCH + ':tail.txt') == 'half-done'
        assert gitOutput(source, 'rev-parse', 'refs/gnomish-factory/' + TASK) == tip()
    }

    private boolean nothingLeft() {
        run([
            'docker',
            'ps',
            '-aq',
            '--filter',
            'label=' + FactoryDockerLabels.taskLabelAssignment(key)
        ]).isBlank() &&
        run([
            'docker',
            'volume',
            'ls',
            '-q',
            '--filter',
            'label=' + FactoryDockerLabels.taskLabelAssignment(key)
        ]).isBlank()
    }

    // Scenario: sandbox/execution-environment / A stopped box is salvaged without being started
    def "D20: a stopped box is salvaged through a helper and stays stopped until it is disposed"() {
        given: 'a box an earlier tenure left stopped with an uncommitted tail'
        earlierBox()
        assert run(['docker', 'stop', box()]) != null
        def oldRunning = []

        when:
        resume().salvageKept(BRANCH, salvage(oldRunning))

        then: 'the salvage ran while the old box stayed stopped, and its commit landed with its register'
        oldRunning == [false]
        salvageLanded()

        and: 'the old box and the helper were disposed afterwards'
        nothingLeft()
    }

    // Scenario: sandbox/execution-environment / A surviving box is read, not run in
    def "D20: a box still running is stopped before its salvage"() {
        given: 'a box an earlier tenure left running'
        earlierBox()
        assert running(box())
        def oldRunning = []

        when:
        resume().salvageKept(BRANCH, salvage(oldRunning))

        then:
        oldRunning == [false]
        salvageLanded()
        nothingLeft()
    }

    // Scenario: sandbox/execution-environment / A volume whose container is gone is still salvaged
    def "D20: a volume whose container is gone is still salvaged"() {
        given: 'only the volume and the network of a box an earlier tenure left'
        earlierBox()
        run(['docker', 'rm', '-f', box()])
        assert !exists(box())

        when:
        resume().salvageKept(BRANCH, salvage([]))

        then:
        salvageLanded()
        nothingLeft()
    }

    // Scenario: sandbox/execution-environment / A stopped box is salvaged without being started
    def "D20: the helper holds no process of the old box"() {
        given: 'a box an earlier tenure left with a process of the gnome still running in it'
        def e = earlierBox()
        inBox(e, 'nohup tail -f /dev/null >/dev/null 2>&1 &')
        assert inBox(e, 'for p in /proc/[0-9]*; do tr "\\000" " " < $p/cmdline; echo; done').contains('tail -f /dev/null')
        def seen = []

        when:
        resume().salvageKept(BRANCH, salvage([], seen))

        then: 'the helper saw only its own processes'
        seen.size() == 1
        !seen.first().contains('tail -f /dev/null')
        salvageLanded()
    }

    def "D20, NFR-R4: a second resume over an already salvaged box commits nothing"() {
        given: 'a resume killed after its salvage landed, before it disposed the box'
        earlierBox()
        def killed = { TaskExecutionEnvironment helper ->
            new EnvironmentSalvage(helper, ClaimEpochSource.NONE, SalvageImports.over(source, runner)).salvage(TASK)
            throw new IllegalStateException('killed after the salvage, before the dispose')
        } as KeptWorkSalvage
        try {
            resume().salvageKept(BRANCH, killed)
        } catch (IllegalStateException ignored) {
        }
        salvageLanded()
        def salvaged = tip()
        assert exists(box())

        when: 'the next resume settles the same box'
        resume().salvageKept(BRANCH, salvage([]))

        then: 'nothing new was committed, and the box is gone'
        tip() == salvaged
        gitOutput(source, 'rev-parse', 'refs/gnomish-factory/' + TASK) == salvaged
        nothingLeft()
    }

    private static String inBox(TaskExecutionEnvironment e, String script) {
        def handle = e.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8)
        def code = handle.waitForExit()
        assert code == 0: "in-box script failed (${code}): ${script}\n${out}"
        out.trim()
    }

    private static boolean running(String container) {
        run([
            'docker',
            'inspect',
            '-f',
            '{{.State.Running}}',
            container
        ]).trim() == 'true'
    }

    private static boolean exists(String container) {
        run([
            'docker',
            'ps',
            '-a',
            '--format',
            '{{.Names}}'
        ]).readLines().contains(container)
    }

    private static String run(List<String> args) {
        def process = new ProcessBuilder(args).redirectErrorStream(true).start()
        def out = new String(process.inputStream.readAllBytes(), StandardCharsets.UTF_8)
        process.waitFor()
        out
    }
}
