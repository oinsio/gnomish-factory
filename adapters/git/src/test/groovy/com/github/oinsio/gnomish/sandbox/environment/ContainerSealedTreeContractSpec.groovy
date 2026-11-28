package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import spock.lang.IgnoreIf
import spock.lang.PendingFeature
import spock.lang.TempDir

/**
 * The container adapter passes the shared {@link SealedTreeContractSpec} against a real daemon
 * (design D7 of harden-verification-integrity), over the base image's non-root task user, and
 * additionally: every entry of the sealed directory is owned by root at mode 0555, while the
 * environment's other execs still run as the task user.
 *
 * <p>Docker-gated like {@link ContainerTaskExecutionEnvironmentContractSpec}: skips cleanly when no
 * daemon is reachable. Each feature materializes a fresh, uniquely-keyed box; the base contract's
 * {@code cleanup()} disposes it.
 *
 * <p>Implements FR1, NFR-S1, NFR-R1 of harden-verification-integrity.
 */
// Scenario: verification/sealed-assets / The law directory holds exactly the law tree
// Scenario: verification/sealed-assets / Write to the law dir fails
@IgnoreIf({
    !GiteaAvailability.dockerAvailable()
})
class ContainerSealedTreeContractSpec extends SealedTreeContractSpec implements BareGitRepoFixture {

    static final String BRANCH = 'gnomish/sealed'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '512m', 256L, '10g')

    @TempDir
    Path tempDir

    def setupSpec() {
        GitSandboxImage.ensureBuilt()
    }

    @Override
    protected TaskExecutionEnvironment arrange() {
        def source = initWorkingRepo(tempDir, 'factory-clone-' + System.nanoTime())
        new File(source.toFile(), 'seed.txt').text = 'seed'
        commitAll(source)
        gitOutput(source, 'branch', BRANCH)
        def env = new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(new DockerCli(), GitSandboxImage.IMAGE, LIMITS, new VirtualClock()),
                'sbx-sealed-' + System.nanoTime(),
                new BoxGitLink(source, new ContainerHarvestFetch(new GitProcessRunner(), source)),
                ChildEnvAllowlist.none(),
                'proj-1')
        env.materialize(BRANCH, null)
        env
    }

    def "NFR-S1: every entry is owned by root at mode 0555, and the other execs run as the task user"() {
        when:
        def dir = sealed()
        def modes = shell(dir, 'find "$1" -exec stat -c "%u %a" {} + | sort -u')
        def user = shell(dir, 'id -u')

        then:
        modes.code == 0
        modes.out.readLines() == ['0 555']
        user.out.strip() != '0'
    }

    // The sealed directory's parent, the scratch root, belongs to the task user (sandbox-image/Dockerfile:
    // the gnome owns /gnomish/**), and a directory's owner may rename any entry of it, sticky bit or
    // not: the task user moves the sealed tree aside and plants its own under the law directory's path.
    @PendingFeature(reason = 'sealed directory under the task-owned scratch root: the task user can rename it'
    + ' and plant a replacement (task 1.1 of harden-verification-integrity, reported for design review)')
    def "NFR-S1: the task user cannot replace the sealed directory"() {
        given:
        def dir = sealed()

        when:
        def swap = shell(dir, 'mv "$1" "$1.aside" && mkdir "$1" && echo "exit 0" > "$1/config.yaml"')

        then:
        swap.code != 0
    }
}
