package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.check.PinCheck;
import com.github.oinsio.gnomish.adapter.law.LawMaterializer;
import com.github.oinsio.gnomish.adapter.law.LawSource;
import com.github.oinsio.gnomish.adapter.law.LawSources;
import com.github.oinsio.gnomish.adapter.law.PipelineLaw;
import com.github.oinsio.gnomish.adapter.law.PipelineLawReader;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import org.jspecify.annotations.Nullable;

/**
 * One run's law, opened: the seam where a {@link LawBinding} becomes the bare-object reader of
 * its repository, the {@link LawSource} its files are read through, the frozen {@link
 * PipelineLaw}, and the pin-check that vouches for its checks' definition files — all from one peel of the
 * binding's revision (design D12 of add-base-ref-resolution). Extracted from {@code RunAssembler}
 * as the owner of this responsibility: the assembler wires executors, checks and consoles, and
 * asks this class for the law and the pin-check instead of resolving either itself.
 *
 * <p>Law reads and pin reads share the one {@link GitObjects} opened here, over the binding's own
 * repository root, so the pin paths — repository-relative by design — and the law commit are read
 * from the same object store by construction.
 *
 * <p><b>One opening per run</b> (design D8 as amended 2026-12-04 of harden-verification-integrity):
 * a run's law is opened once, where its binding is first known, through {@link RunAssembly#openLaw}
 * — the one production call of {@link #open} — and returned to the use-case layer as the {@link
 * OpenedLaw} this class alone implements. The engine assembly takes it back through {@link #of},
 * which refuses any other implementation, so the frozen law, the pin-check and the law tree sealed
 * into every environment of the run are read through one opening; the tree itself is read once, at
 * the run's first seal ({@link LawMaterializer}).
 *
 * <p>Implements FR11, M5 of add-base-ref-resolution; FR16, D10 of add-sandbox-core; FR16 of
 * migrate-verify-to-executor-contract; FR1 of harden-verification-integrity.
 */
final class RunLaw implements OpenedLaw {

    private final LawBinding binding;
    private final LawSource source;
    private final GitObjects gitObjects;
    private final @Nullable ObjectId lawCommit;
    private final LawMaterializer environmentLaw;

    private RunLaw(LawBinding binding, LawSource source, GitObjects gitObjects, @Nullable ObjectId lawCommit) {
        this.binding = binding;
        this.source = source;
        this.gitObjects = gitObjects;
        this.lawCommit = lawCommit;
        this.environmentLaw = new LawMaterializer(source);
    }

    /**
     * Opens the law {@code binding} names: the repository's bare objects, the source for the
     * binding's medium, and the law commit peeled exactly once.
     *
     * <p>Implements FR11, M5 of add-base-ref-resolution.
     *
     * @param binding which repository and tree this run's law is bound to
     * @return the opened law; never null
     * @throws UsageException when the binding names a revision or a ref that resolves to no commit
     * @throws com.github.oinsio.gnomish.gitobjects.GitObjectsException when git could not read the ref
     *     the binding names
     */
    static RunLaw open(LawBinding binding) {
        var gitObjects = LawSources.gitObjectsOf(binding.repositoryRoot());
        var bound = LawSources.open(binding, gitObjects);
        return new RunLaw(binding, bound.source(), gitObjects, bound.lawCommit());
    }

    /**
     * The run law behind an opened law: the engine assembly's way back from the use-case layer's
     * value to the law it freezes and pin-checks from.
     *
     * @param law the run's opened law; never null
     * @return the same law; never null
     * @throws IllegalArgumentException when {@code law} was not opened by {@link #open} — a second
     *     implementation would be a second opening of the run's law
     */
    static RunLaw of(OpenedLaw law) {
        if (law instanceof RunLaw opened) {
            return opened;
        }
        throw new IllegalArgumentException("a run's law is opened only through RunAssembly.openLaw, got "
                + law.getClass().getName());
    }

    @Override
    public LawBinding binding() {
        return binding;
    }

    @Override
    public EnvironmentLaw environmentLaw() {
        return environmentLaw;
    }

    /**
     * The commit this law was opened at — the single peel of the binding's revision, and the start
     * point every task branch cut under this binding is created from (FR15, D12 of
     * add-base-ref-resolution, revised 2026-09-10).
     *
     * @return the law commit, or {@code null} where a working-tree binding's root is no repository
     */
    @Override
    public @Nullable ObjectId lawCommit() {
        return lawCommit;
    }

    /**
     * Freezes the {@code definition}'s law files in memory at invocation start (D14, FR19 of
     * add-sandbox-core), so a later edit to the same file has no effect on the running task.
     *
     * @param definition the loaded pipeline whose instructions and criteria are captured
     * @return the frozen law; never null
     */
    PipelineLaw freeze(PipelineDefinition definition) {
        return PipelineLawReader.freeze(source, definition);
    }

    /**
     * The run's pin-check (FR16, D10 of add-sandbox-core; design D17 of
     * migrate-verify-to-executor-contract), comparing against the very commit this law was opened at:
     * the law commit's own SHA wherever a ref was resolved, the checked-out commit where the law is
     * the working tree. The in-place mode's workspace may not be a git repository at all, in which
     * case a check whose pin set is not empty degrades fail-closed to a cannot-verify while a check
     * with an empty pin set runs as usual.
     *
     * @return the pin-check the run's check dispatch guards every bound executor with; never null
     */
    PinCheck pinCheck() {
        return new PinCheck(gitObjects, lawCommit);
    }
}
