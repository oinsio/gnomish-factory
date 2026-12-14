package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.SkippedVerdictSource;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepStamp;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdict;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The one way the sweep's decision matrix reports a verdict (`sandbox-lifecycle`, "Uniform verdict
 * events"): every line names the object, its role, its mode, its task, the stamp it was judged by
 * and the reason, so a reader never reconciles two spellings of one verdict across the matrix's
 * paths.
 *
 * <p>Implements FR9 of add-serve-sandbox-lifecycle; FR12, UX4 of harden-verification-integrity.
 */
final class SweepVerdictEmitter {

    private final SweepVerdictListener listener;

    SweepVerdictEmitter(SweepVerdictListener listener) {
        this.listener = listener;
    }

    /** A verdict that was reached: what the matrix decided, and did. */
    void emit(
            SandboxLifecycleClassification c,
            String name,
            SweepVerdictCategory category,
            String reason,
            @Nullable Duration age) {
        emitRemoval(c, name, category, reason, age, null);
    }

    /**
     * A removal that was reached, with the count of the denials read from the guard it took
     * (design D17 of fix-egress-denial-channel; NFR-O3): null when it read no guard.
     */
    void emitRemoval(
            SandboxLifecycleClassification c,
            String name,
            SweepVerdictCategory category,
            String reason,
            @Nullable Duration age,
            @Nullable Integer guardDenials) {
        listener.onVerdict(new SweepVerdict(
                category,
                name,
                roleLabel(c),
                c.mode().label(),
                c.baseTaskKey(),
                reason,
                age,
                null,
                stampOf(c),
                guardDenials));
    }

    /**
     * A skipped verdict, naming where it failed (`sandbox-lifecycle`: "a tracker or runtime error
     * during evaluation"; F90 of tighten-spec-contract): an unjudged ownership is the tracker's, a
     * refused action or an unreadable object is the runtime's.
     */
    void emitSkipped(
            SandboxLifecycleClassification c,
            String name,
            SkippedVerdictSource source,
            String reason,
            @Nullable Duration age) {
        listener.onVerdict(new SweepVerdict(
                SweepVerdictCategory.SKIPPED_NO_VERDICT,
                name,
                roleLabel(c),
                c.mode().label(),
                c.baseTaskKey(),
                reason,
                age,
                source,
                stampOf(c),
                null));
    }

    /**
     * The stamp the verdict names (UX4 of harden-verification-integrity): the instance label is
     * minted into the subprocess family here, the family of the {@code docker} listing it was parsed
     * out of — the classification keeps it a {@code String} because the ownership verdict compares
     * it, and a carrier answers no comparison.
     */
    static SweepStamp stampOf(SandboxLifecycleClassification c) {
        String instance = c.instance();
        return new SweepStamp(instance == null ? null : UntrustedText.subprocess(instance), c.epoch());
    }

    /** The role as a verdict line spells it: {@code main-box}, {@code seed-helper}, … */
    static String roleLabel(SandboxLifecycleClassification c) {
        return c.role().name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
