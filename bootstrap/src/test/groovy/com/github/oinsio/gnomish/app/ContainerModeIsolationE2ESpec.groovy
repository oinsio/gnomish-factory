package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.sandbox.*
import com.github.oinsio.gnomish.sandbox.SandboxEgress
import com.github.oinsio.gnomish.sandbox.environment.*
import com.github.oinsio.gnomish.sandbox.environment.BoxHeadroom
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout
/**
 * M2 + M3 of add-sandbox-core (task 9.3), over the production {@link
 * ContainerEnvironments} seam — exactly what the container-mode runner
 * materializes through:
 *
 * <ul>
 *   <li><b>M2 (fail-closed self-check):</b> a task network that silently lost
 *       its {@code --internal} flag — D5's "silent protection degradation"
 *       class — is caught by the mandatory self-check before any gnome-product
 *       process executes, and the thrown probe failure names the probe (UX2);
 *   <li><b>M3 (no secrets in the box):</b> the environment observed inside a
 *       healthy box contains only the image's own {@code ENV} plus the
 *       factory-set proxy fragment — no tracker token, no host-inherited
 *       variable of the factory process.
 * </ul>
 *
 * <p>Implements M2, M3, FR8, FR9, NFR-S1 of add-sandbox-core.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class ContainerModeIsolationE2ESpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    def gitRunner = new GitProcessRunner()
    Path cloneDir
    String key

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'iso-project')
        Files.writeString(cloneDir.resolve('seed.txt'), 'seed\n')
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', 'gnomish/iso-task')
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(key)
    }

    /**
     * The per-task seam over the installation's real docker, its box names minted by the fixture's
     * sequential suffix source (design D12 of harden-verification-integrity), so the first box's
     * objects of a key are known before it exists — what lets a spec plant a degraded network
     * under the name the box will take.
     */
    private ContainerEnvironments environments(String taskKey) {
        key = taskKey
        // real-time-wiring: a real Docker box, whose guard readiness the self-check's pause must
        //     really wait for (end-to-end layer); the time source is not the subject here.
        def timing = new BoxTiming(new TimeEquipment(InstantSource.system(), new ThreadSleeper()), Duration.ofMinutes(5))
        new ContainerEnvironments(
                new BoxEquipment(new DockerCli(timing.dockerCommandTimeout()),
                new SandboxProperties(FakeAgentSandboxImage.ensureBuilt('plain-round'), null, null, null, [], false, null, null, null, null, null, null),
                SandboxEgress.none(), timing, tempDir.resolve('guard-config'),
                ImageContractCheck.current(), new SequentialBoxSuffixes(), new BoxHeadroom(DiskThresholds.DEFAULTS, LeftoverReclaim.NONE)),
                taskKey,
                new BoxGitLink(cloneDir, new ContainerHarvestFetch(gitRunner, cloneDir)),
                ChildEnvAllowlist.none(),
                StampFixture.manual('test-project'),
                { -> DenialRestoration.none() },
                [])
    }

    // M2: the self-check catches broken isolation fail-closed — no gnome process may run in a
    // box whose task network is not internal-only.
    // Scenario: sandbox/sandbox-egress / Silent protection degradation is caught
    def "a task network without the internal flag fails the self-check before any gnome process"() {
        given: 'a pre-existing task network created WITHOUT --internal (the degradation D5 names)'
        def taskKey = "iso-broken-${System.nanoTime()}"
        new ProcessBuilder('docker', 'network', 'create',
                '--label', 'com.github.oinsio.gnomish.factory=true',
                '--label', "com.github.oinsio.gnomish.task=${taskKey}".toString(),
                // the name the first box of the key takes (the fixture's suffix source mints s1 first)
                "gnomish-net-${taskKey}-s1".toString()).start().waitFor()

        when: 'the environment materializes (create() reuses the surviving network)'
        environments(taskKey).roundEnvironment(RoundToken.of('c0ffee')).materialize('gnomish/iso-task', null)

        then: 'the self-check rejects the environment, naming the failed probe (UX2)'
        def failure = thrown(SelfCheckFailedException)
        failure.message.contains('direct-egress') || failure.message.contains('isolation')
    }

    // M3: the box environment holds no tracker token and no host-inherited variable — only the
    // image ENV plus the factory-set proxy fragment survive into an exec child.
    // Scenario: lifecycle/claim-heartbeat / The gnome never sees the tracker
    def "the in-box environment contains no tracker token and no host-inherited variables"() {
        given: 'a healthy materialized guarded environment'
        def taskKey = "iso-env-${System.nanoTime()}"
        def environment = environments(taskKey).roundEnvironment(RoundToken.of('c0ffee'))
        environment.materialize('gnomish/iso-task', null)

        when: 'the full environment is dumped from inside the box'
        def handle = environment.exec(new ExecCommand(['env'], [:], null, StderrPolicy.MERGED))
        def output = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8)
        handle.waitForExit()
        def names = output.readLines().findAll {
            it.contains('=')
        }.collect {
            it.substring(0, it.indexOf('='))
        }

        then: 'every observed variable is either image ENV or the factory-set proxy fragment'
        // The image's own ENV is read from the image, not listed by hand: the sandbox base image
        //     bakes the JVM and Maven proxy plumbing too (design D7 of add-sandbox-base-image).
        def allowed = imageEnvNames(FakeAgentSandboxImage.ensureBuilt('plain-round')) + [
            'HOME',
            'HOSTNAME',
            'PWD',
            'OLDPWD',
            'SHLVL',
            'TERM',
            'HTTP_PROXY',
            'HTTPS_PROXY',
            'http_proxy',
            'https_proxy',
        ] as Set
        names.every { allowed.contains(it) }

        and: 'no tracker or external-check credential name appears (NFR-S1)'
        !names.contains('GNOMISH_GITHUB_TOKEN')
        !names.contains('GNOMISH_GITHUB_ACTIONS_TOKEN')

        and: 'not one of the factory process own env vars leaked in (M3)'
        def hostOnly = System.getenv().keySet() - allowed
        names.intersect(hostOnly).isEmpty()
    }

    /** The variable names the image's own {@code ENV} sets, from its configuration. */
    private static Set<String> imageEnvNames(String image) {
        def env = TestDockerCommand.succeed([
            'image',
            'inspect',
            '-f',
            '{{range .Config.Env}}{{println .}}{{end}}',
            image
        ])
        .readLines().findAll { it.contains('=') }
        env.collect { it.substring(0, it.indexOf('=')) } as Set
    }
}
