package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * The one instance id of this factory process (FR11, design D14 as amended and D18 of
 * harden-verification-integrity): a singleton bean, so every reader in the process — the claim
 * and every tracker marker of {@code serve} and {@code take}, the board readers of the page inside
 * {@code serve}, {@code dashboard} and {@code board}, and every box creator — gets the same id. It
 * used to be minted on each read, so a {@code serve} with its dashboard on held two; the sandbox
 * sweep now decides by it which boxes are this instance's.
 *
 * <p>The bean is lazy, as the {@code registeredClone} bean it is built from exists only once the
 * configuration loader resolved a project (design D9 of add-project-registry); a project-scoped
 * command reads it through {@link ProjectScope#instanceId()} when it runs.
 *
 * <p>Implements FR11 of harden-verification-integrity; FR10 of add-project-registry.
 */
@Configuration
class ProcessInstanceConfiguration {

    /**
     * The process's id, {@code <project>-<instance>-<suffix>}: the project name first, so a tracker
     * comment names the project (FR10 of add-project-registry), then the configured {@code
     * factory.instance-name} and the per-process suffix. The one place the two names are joined,
     * and the one production caller of {@link InstanceId#generate}.
     *
     * @param registeredClone the clone {@code --dir} names, whose project heads the id
     * @param factoryProperties supplies the configured instance name
     */
    @Bean
    @Lazy
    InstanceId processInstanceId(RegisteredClone registeredClone, FactoryProperties factoryProperties) {
        return InstanceId.generate(registeredClone.project().value() + "-" + factoryProperties.instanceName());
    }
}
