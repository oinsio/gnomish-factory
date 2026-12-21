package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.app.port.run.BoxInventory;
import com.github.oinsio.gnomish.sandbox.environment.DockerBoxInventory;
import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Binds the box inventory of {@code gnomish boxes} to its Docker realization (design D21 of
 * model-task-run-aggregate), over the process's one time source, which every box's age is measured
 * against, and the bound of each {@code docker} command. The inventory needs no project, so it is
 * built from host-level configuration only.
 *
 * <p>Implements FR18, FR19 of model-task-run-aggregate.
 */
@Configuration
public class BoxesConfiguration {

    /**
     * The inventory of every box the factory left on the Docker host.
     *
     * @param instantSource the process's one time source
     * @param factoryProperties the configuration whose {@code docker-command-timeout} bounds each command
     * @return the inventory
     */
    @Bean
    BoxInventory boxInventory(InstantSource instantSource, FactoryProperties factoryProperties) {
        return DockerBoxInventory.create(instantSource, factoryProperties.dockerCommandTimeout());
    }
}
