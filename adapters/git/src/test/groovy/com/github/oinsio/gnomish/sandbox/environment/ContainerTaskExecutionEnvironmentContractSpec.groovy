package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.gittransfer.GitVersion
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import java.time.InstantSource
import spock.lang.IgnoreIf
import spock.lang.TempDir

/**
 * Task 4.5, M1 of add-sandbox-core: the container adapter passes the same
 * port-level contract the host adapter passes, against a real Docker daemon — a
 * labelled internal network, working-copy volume, and keep-alive container per
 * environment, with {@code exec}, the streamed file channel, harvest, idempotent
 * dispose, and the passport all driven only through the port.
 *
 * <p>Docker-gated (mirroring the Gitea E2E layer, {@code .claude/rules/testing.md}):
 * skips cleanly when no daemon is reachable, using the same probe {@link
 * GiteaAvailability}. Each feature materializes a fresh, uniquely-keyed
 * environment so a leftover object from a crashed run never collides; {@code
 * cleanup()} in the base contract disposes it.
 *
 * <p>Implements FR3, FR4, NFR-S3, NFR-R2, M1 of add-sandbox-core.
 */
// Scenario: sandbox/execution-environment / Contract suite runs against any adapter
@IgnoreIf({
    !GiteaAvailability.dockerAvailable()
})
class ContainerTaskExecutionEnvironmentContractSpec extends TaskExecutionEnvironmentContract implements BareGitRepoFixture {

    static final String BRANCH = 'gnomish/contract'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '512m', 256L, '10g')

    @TempDir
    Path tempDir

    private final InstantSource clock = new VirtualClock()

    def setupSpec() {
        GitSandboxImage.ensureBuilt()
    }

    @Override
    protected Optional<TaskExecutionEnvironment> arrange() {
        def source = initWorkingRepo(tempDir, 'factory-clone-' + System.nanoTime())
        new File(source.toFile(), 'seed.txt').text = 'seed'
        commitAll(source)
        gitOutput(source, 'branch', BRANCH)
        // A tag on the task branch's tip: the seed feature asserts it never reaches the box.
        gitOutput(source, 'tag', 'factory-tag', BRANCH)
        def key = 'sbx-contract-' + System.nanoTime()
        def harvester = new ContainerHarvestFetch(new GitProcessRunner(), source)
        def env = new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(new DockerCli(), GitSandboxImage.IMAGE, LIMITS, clock),
                BoxNames.cell(key), new BoxGitLink(source, harvester), ChildEnvAllowlist.none(), 'proj-1')
        env.materialize(BRANCH, null)
        Optional.of(env)
    }

    @Override
    protected String portName() {
        'TaskExecutionEnvironment (container)'
    }

    // FR7, FR10 of own-git-transfer-argv: the seed clone runs as the owner's value inside the
    //     helper image, so the operator's tags stay out of the box; and the image's git meets the
    //     floor the seed clone's local-clone protections depend on (an image requirement, asserted
    //     once here rather than at startup, where only the factory host's git is checked).
    // Scenario: git/git-task-persistence / Operator tags do not enter the box
    def "seed: the box holds no tag after materialize, and the helper image's git is at or above the floor"() {
        given: 'a materialized environment whose factory clone carries a tag on the task branch'
        def e = materialized()

        when: 'the box lists its tags'
        def tags = e.exec(ExecCommand.of([
            'git',
            '-C',
            ContainerTaskExecutionEnvironment.WORKING_COPY,
            'tag'
        ]))
        def listed = readFully(tags.output())

        then: 'none: the seed clone followed no tag'
        tags.waitForExit() == 0
        listed.trim().isEmpty()

        when: 'the box reports its git version'
        def version = e.exec(ExecCommand.of([
            'git',
            '--version'
        ]))
        def line = readFully(version.output())

        then: 'it parses, and it is not below the factory\'s one floor (FR11, design D9 of add-sandbox-base-image)'
        version.waitForExit() == 0
        GitVersion.parse(line).present
        !GitVersion.parse(line).get().isBelow(GitVersion.FLOOR)
    }

    // FR11 of add-sandbox-base-image (design D7, D9): the test image is built FROM the base and adds
    //     no git; the floor check runs the image's own git on the real daemon and lets it through.
    // Scenario: sandbox/sandbox-base-image / The base's git passes the box's floor check
    def "FR11: an image FROM the base with no git of its own passes the seed-clone floor check"() {
        given: 'the image\'s only git is the base\'s, under /opt/git'
        def which = TestDockerCommand.shell(GitSandboxImage.IMAGE, 'gnome', 'command -v git')
        assert which.success().strip() == '/opt/git/bin/git'

        when: 'the floor check probes the image\'s git through the real daemon'
        new BoxGitFloor(new DockerCli(), 'sbx-floor-' + System.nanoTime(), new ObjectOwnership(OwnershipMode.TRACKED, 'proj-1'))
                .require(GitSandboxImage.IMAGE)

        then: 'it passes, and a box materializes on the image (its seed clone ran behind the same check)'
        noExceptionThrown()
        materialized() != null
    }
}
