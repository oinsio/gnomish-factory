package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.OriginRemote
import com.github.oinsio.gnomish.app.git.ProjectIdentity
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.DockerCommandFailedException
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode

import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of add-sandbox-base-image (design D17): the startup assessment's image readiness stamps the
 * floor probe {@code tracked}, under the project identity every box of the daemon's clone carries,
 * read from the clone when the assessment runs; and it really asks the runtime. FR11, design D14
 * as amended of harden-verification-integrity: the probe asked for no task carries the probe role
 * and the process's one instance id, and no epoch.
 */
class TrackedImageReadinessSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    ProjectScope scope

    private TrackedImageReadiness readiness(Path clone, String configuredProjectId) {
        scope = RegisteredCloneFixture.scope(RegisteredCloneFixture.registered(tempDir.resolve('home'), clone))
        new TrackedImageReadiness(
                scope,
                new SandboxProperties(null, null, null, null, null, false, configuredProjectId, null, null, null, null, null),
                new FactoryProperties(null, null, null, null))
    }

    def "FR13: the helper is tracked, under the configured project identity"() {
        given:
        def clone = initWorkingRepo(tempDir, 'project')

        expect:
        with(readiness(clone, 'acme-widgets').ownership().ownership()) {
            mode() == OwnershipMode.TRACKED
            projectId() == 'acme-widgets'
        }
    }

    def "FR11: the probe asked for no task carries the probe role and the process's one instance id, no epoch"() {
        given:
        def clone = initWorkingRepo(tempDir, 'project')

        when:
        def stamp = readiness(clone, 'acme-widgets').ownership()

        then:
        stamp.role().name() == 'PROBE'
        stamp.instance() == scope.instanceId()
        stamp.epoch().isEmpty()
    }

    def "FR13: without a configured identity, the clone's own origin names the project, as a box's does"() {
        given:
        def clone = initWorkingRepo(tempDir, 'project')
        Files.writeString(clone.resolve('README.md'), 'widgets\n')
        commitAll(clone, 'init')
        addOrigin(clone, tempDir)

        expect: 'the identity ContainerRunSupportFactory stamps on the boxes of this clone'
        readiness(clone, null).ownership().ownership().projectId() ==
                ProjectIdentity.resolve(null, new OriginRemote(new GitProcessRunner()).url(clone), clone)
    }

    def "FR13: the assessment asks the real runtime, which refuses an image it does not hold"() {
        given:
        def clone = initWorkingRepo(tempDir, 'project')

        when:
        readiness(clone, 'acme-widgets').assess('gnomish-test/no-such-image:absent')

        then: 'an inspect the runtime answered with a refusal, or a runtime it could not reach — never a pass'
        def failure = thrown(RuntimeException)
        failure instanceof DockerCommandFailedException || failure instanceof ContainerRuntimeUnavailableException
    }

    def "FR1, NFR-R1 of add-doctor-command: the contract inspection reads no clone and asks the real runtime"() {
        given: 'a clone provider that fails if it is ever read'
        def readiness = new TrackedImageReadiness(
                RegisteredCloneFixture.lazyScope({
                    -> throw new AssertionError('the inspection read the clone')
                }),
                new SandboxProperties(null, null, null, null, null, false, 'acme-widgets', null, null, null, null, null),
                new FactoryProperties(null, null, null, null))

        when:
        readiness.inspectContract('gnomish-test/no-such-image:absent')

        then: 'an inspect the runtime answered with a refusal, or a runtime it could not reach — never a pass'
        def failure = thrown(RuntimeException)
        failure instanceof DockerCommandFailedException || failure instanceof ContainerRuntimeUnavailableException
    }

    def "FR1, NFR-R1 of add-doctor-command: the presence inspection reads no clone and asks the real runtime"() {
        given: 'a clone provider that fails if it is ever read'
        def readiness = new TrackedImageReadiness(
                RegisteredCloneFixture.lazyScope({
                    -> throw new AssertionError('the inspection read the clone')
                }),
                new SandboxProperties(null, null, null, null, null, false, 'acme-widgets', null, null, null, null, null),
                new FactoryProperties(null, null, null, null))

        when:
        readiness.inspectPresence('gnomish-test/no-such-image:absent')

        then: 'an inspect the runtime answered with a refusal, or a runtime it could not reach — never a pass'
        def failure = thrown(RuntimeException)
        failure instanceof DockerCommandFailedException || failure instanceof ContainerRuntimeUnavailableException
    }
}
