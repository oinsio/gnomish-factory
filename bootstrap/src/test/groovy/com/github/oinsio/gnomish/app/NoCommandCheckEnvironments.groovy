package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck

/**
 * The check environment source of a container-run fixture whose pipeline runs no command check: it
 * holds no box, so a built-in's try reads no denial (design D14 of fix-egress-denial-channel), and an
 * acquisition — a command check the fixture did not expect — fails loudly. {@code SandboxRunPieces}
 * takes a source, never null; a fixture that builds its pieces by hand passes this one.
 *
 * <p>Test fixture; not production code, never PIT-mutated.
 */
final class NoCommandCheckEnvironments implements CheckEnvironmentSource {

    static final NoCommandCheckEnvironments SOURCE = new NoCommandCheckEnvironments()

    private NoCommandCheckEnvironments() {}

    @Override
    Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        throw new IllegalStateException("this fixture runs no command check, and '${check.checkId()}' asked for an environment")
    }

    @Override
    void chainEnded(AttemptKey key) {}

    @Override
    List<Denial> heldBoxDenials() {
        []
    }
}
