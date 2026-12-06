package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import org.jspecify.annotations.Nullable;

/**
 * One run's law, opened once (design D8 as amended 2026-12-04 of harden-verification-integrity): the
 * binding it was opened from, the commit that binding peeled to, and the run's {@link
 * EnvironmentLaw}, which seals the law tree — read once, at the run's first seal — into every
 * environment a round or a check of the run runs in. A run opens its law where its binding is first
 * known, through {@link RunAssembly#openLaw}, and hands this value on: the describe preflight takes
 * it, {@link DescribedLaw} carries it to the engine assembly, and every operation that may create a
 * box takes its {@link #environmentLaw()} as an argument. Nothing opens the law a second time.
 *
 * <p>The composition root's run law is the one implementation; the assembly refuses any other.
 *
 * <p>Implements FR1 of harden-verification-integrity; FR15 of add-base-ref-resolution.
 */
public interface OpenedLaw {

    /** Which repository and tree the law was opened from. */
    LawBinding binding();

    /**
     * The commit the binding peeled to at the opening — the start point of a task branch cut under
     * it (FR15, D12 of add-base-ref-resolution).
     *
     * @return the law commit, or {@code null} where a working-tree binding's root is no repository
     */
    @Nullable
    ObjectId lawCommit();

    /**
     * The run's law as the role every environment-materializing site seals through.
     *
     * @return the run's one environment law; never null
     */
    EnvironmentLaw environmentLaw();
}
