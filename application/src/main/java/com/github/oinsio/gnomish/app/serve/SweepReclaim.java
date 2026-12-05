package com.github.oinsio.gnomish.app.serve;

import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership;
import java.nio.file.Path;

/**
 * The {@link LeftoverReclaim} of one run (design D17 of harden-verification-integrity, FR14): one
 * pass of the sweep over the run's project, judged by the ownership of the command that runs it —
 * the pass every container-mode entry point already sweeps through, so the reclaim adds no matrix
 * of its own.
 *
 * <p>Implements FR14 of harden-verification-integrity.
 *
 * @param pass the sweep-lifecycle evaluation seam; never null
 * @param cloneDir the run's factory clone, which names the project; never null
 * @param ownership the command's ownership of its tracked objects ({@link SweepOwnership#NONE} for
 *     {@code run}); never null
 */
public record SweepReclaim(SandboxLifecyclePass pass, Path cloneDir, SweepOwnership ownership)
        implements LeftoverReclaim {

    @Override
    public void reclaim() {
        pass.run(cloneDir, ownership);
    }
}
