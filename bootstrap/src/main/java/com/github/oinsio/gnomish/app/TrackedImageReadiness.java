package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.adapter.git.OriginRemote;
import com.github.oinsio.gnomish.app.git.ProjectIdentity;
import com.github.oinsio.gnomish.app.port.run.SandboxImageReadiness;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;
import com.github.oinsio.gnomish.sandbox.environment.BoxStamp;
import com.github.oinsio.gnomish.sandbox.environment.DockerImageContractInspection;
import com.github.oinsio.gnomish.sandbox.environment.DockerImageReadiness;
import java.nio.file.Path;

/**
 * The {@link SandboxImageReadiness} the {@code serve} startup assessment asks (design D17 of
 * add-sandbox-base-image): the Docker adapter's checks, with the floor probe stamped as the probe
 * asked for no task — role {@code probe} and the process's one instance id, no epoch (design D14 as
 * amended of harden-verification-integrity) — under the project identity every box of the daemon's
 * clone carries, resolved the way {@link ContainerRunSupportFactory#create} resolves it, so the
 * sandbox lifecycle sweep scoped to this project recognizes a probe a killed process left behind.
 *
 * <p>The clone and the instance id are read through the {@link ProjectScope} when the assessment runs, never at construction: the bean exists only once
 * the configuration loader resolved a project (design D9 of add-project-registry). The contract
 * inspection alone (design D1 of add-doctor-command) starts no helper, so it reads no clone and
 * resolves no ownership: it is the adapter's {@link DockerImageContractInspection}, the same half
 * {@link DockerImageReadiness#assess} runs first.
 *
 * <p>Implements FR13 of add-sandbox-base-image; FR1, NFR-R1 of add-doctor-command; FR11 of
 * harden-verification-integrity.
 */
final class TrackedImageReadiness implements SandboxImageReadiness {

    private final ProjectScope scope;
    private final SandboxProperties sandboxProperties;
    private final FactoryProperties factoryProperties;

    /**
     * @param scope the project scope: the clone {@code --dir} names and the process's instance id,
     *     both read lazily
     * @param sandboxProperties supplies the configured project identity
     * @param factoryProperties supplies the git network and docker command bounds
     */
    TrackedImageReadiness(
            ProjectScope scope, SandboxProperties sandboxProperties, FactoryProperties factoryProperties) {
        this.scope = scope;
        this.sandboxProperties = sandboxProperties;
        this.factoryProperties = factoryProperties;
    }

    @Override
    public void inspectContract(String image) {
        new DockerImageContractInspection(factoryProperties.dockerCommandTimeout()).inspect(image);
    }

    @Override
    public void inspectPresence(String image) {
        new DockerImageContractInspection(factoryProperties.dockerCommandTimeout()).inspectPresence(image);
    }

    @Override
    public void assess(String image) {
        new DockerImageReadiness(factoryProperties.dockerCommandTimeout(), ownership()).assess(image);
    }

    /** The probe's stamp: role {@code probe} and the process's instance, under the clone's project identity. */
    BoxStamp ownership() {
        Path cloneDir = scope.registeredClone().clonePath();
        var runner = new GitProcessRunner(factoryProperties.gitNetworkTimeout());
        String projectId = ProjectIdentity.resolve(
                sandboxProperties.projectId(), new OriginRemote(runner).url(cloneDir), cloneDir);
        return BoxStamp.readinessProbe(projectId, scope.instanceId());
    }
}
