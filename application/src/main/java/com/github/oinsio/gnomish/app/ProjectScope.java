package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The project a project-scoped command works in: the registered clone the configuration loader
 * resolved from {@code --dir}, and the identity this process works under there (FR3, FR10, design
 * D2, D9 of add-project-registry). Every one of the seven project-scoped commands takes it, so the
 * directory a command works in is the one the registry matched — no command resolves {@code --dir}
 * itself — and the one instance id this process works under, which names the project (FR11, design
 * D14 as amended of harden-verification-integrity).
 *
 * <p>The clone is read when a command runs, never at construction: the {@code registeredClone}
 * bean exists only once the loader resolved a project, and a context booted for {@code project
 * add} or with no command line has none. A command that runs without it is a wiring defect — the
 * loader refuses an unregistered directory before the context exists — so {@link #registeredClone()} fails
 * loudly instead of falling back to a directory of its own. The instance id is read the same way:
 * it is the lazy singleton {@link ProcessInstanceConfiguration} builds from that clone, so every
 * read in the process answers the one id.
 *
 * <p>Implements FR3, FR10 of add-project-registry; FR11 of harden-verification-integrity.
 */
@Component
final class ProjectScope {

    private final ObjectProvider<RegisteredClone> resolvedClone;
    private final ObjectProvider<InstanceId> processInstance;

    /**
     * @param resolvedClone the {@code registeredClone} bean the configuration loader registers,
     *     read lazily (design D9 of add-project-registry)
     * @param processInstance the process's one instance id, the lazy bean built from that clone
     *     (design D14 as amended of harden-verification-integrity)
     */
    ProjectScope(ObjectProvider<RegisteredClone> resolvedClone, ObjectProvider<InstanceId> processInstance) {
        this.resolvedClone = resolvedClone;
        this.processInstance = processInstance;
    }

    /**
     * The registered clone {@code --dir} names.
     *
     * @throws IllegalStateException if no project was resolved for this process
     */
    RegisteredClone registeredClone() {
        RegisteredClone clone = resolvedClone.getIfAvailable();
        if (clone == null) {
            throw new IllegalStateException("no registered clone in this process: the configuration loader resolves"
                    + " --dir before a project-scoped command runs");
        }
        return clone;
    }

    /**
     * This process's one instance id, {@code <project>-<instance>-<suffix>}: the id its claims and
     * tracker markers are issued under, its board readers read under, and its boxes are stamped
     * with (FR11, design D14 as amended of harden-verification-integrity). Every read answers the
     * same id.
     *
     * @throws IllegalStateException if no project was resolved for this process
     */
    InstanceId instanceId() {
        // The process with no project is refused by the clone's own read, before the bean built
        // from the clone is asked for.
        registeredClone();
        return processInstance.getObject();
    }
}
