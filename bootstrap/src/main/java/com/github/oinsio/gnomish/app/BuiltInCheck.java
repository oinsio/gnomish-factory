package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.check.BoundCheck;
import com.github.oinsio.gnomish.app.port.check.TryDenials;
import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.executorcontract.Executor;

/**
 * A verdict built-in's check half of its {@link RegistryEntry}: its {@link CheckBinding}, and the read
 * of the box the run's check source holds across the chain. A built-in runs in no environment of its
 * own — in the held verification box, or on the host — so each of its tries reads that source's box
 * and releases nothing (design D14 of fix-egress-denial-channel).
 *
 * <p>Implements FR1, FR13 of migrate-verify-to-executor-contract; FR14 of fix-egress-denial-channel.
 */
final class BuiltInCheck {

    private final CheckBinding binding;
    private final TryDenials denials;

    /**
     * @param binding what binds the executor to one check round; never null
     * @param denials the read of the run's held box, which every check try of the built-in asks; never
     *     null
     */
    BuiltInCheck(CheckBinding binding, TryDenials denials) {
        this.binding = binding;
        this.denials = denials;
    }

    /** A new executor for one check round, in no environment of its own; never null. */
    Executor executor(VerifyCheck.Executor judged, CheckRef ref, Workspace workspace, StageDefinition stage) {
        return binding.bind(judged, ref, workspace, stage);
    }

    /** That executor as a bound check: no adoption, nothing to release, the held box's read. */
    BoundCheck bound(VerifyCheck.Executor judged, CheckRef ref, Workspace workspace, StageDefinition stage) {
        return new BoundCheck(executor(judged, ref, workspace, stage), null, () -> {}, denials);
    }
}
