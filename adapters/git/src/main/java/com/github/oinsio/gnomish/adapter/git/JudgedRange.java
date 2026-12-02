package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;

/**
 * The proof, held by whoever moves a task's register, that the range above it was judged (design
 * D26 of harden-verification-integrity): made for one {@link RegisterReading}, and accepted by the
 * pair's writers ({@link FactoryRegister#close}, {@link PairCommitWrite}) only for that reading. The
 * constructor is private, so its four forms are the whole vocabulary:
 *
 * <ul>
 *   <li><b>inspected</b> — {@link #over} ran the one {@link GnomeRangeInspection} over {@code
 *       register..top} and it came back clean; the only way to a judged non-empty range;
 *   <li><b>nothing above</b> ({@link #nothingAbove}) — a reading that is {@link
 *       TipRelation.AtRegister}, closed at its tip: no inspection runs;
 *   <li><b>refused</b> ({@link #refused}) — the range failed, and the one commit that closes it is
 *       the task's {@code Aborted} outcome, built from the registered envelope; accepted only by
 *       {@link #expectedRegisterOfAbort};
 *   <li><b>host undefended</b> ({@link #hostUndefended}) — host mode judges no range at the
 *       register's move (NG3, NG10); the name is the exemption, and {@code
 *       HostUndefendedRangeBoundarySpec} lists its callers.
 * </ul>
 *
 * <p>Implements FR18, FR19 of harden-verification-integrity.
 */
final class JudgedRange {

    /** What one judgement of a reading came to. */
    sealed interface Judgement {

        /** The range passed, or there was none. */
        record Passed(JudgedRange range) implements Judgement {}

        /** A commit of the range broke the gnome range rule; {@code reason} names it. */
        record Violated(UntrustedText reason) implements Judgement {}

        /** The inspection could not produce its evidence. */
        record CannotVerify(UntrustedText evidence) implements Judgement {}

        /** The tip is neither at nor above its register; nothing may land on the pair. */
        record Unlandable(UntrustedText pair) implements Judgement {}
    }

    private enum Form {
        INSPECTED,
        NOTHING_ABOVE,
        REFUSED,
        HOST_UNDEFENDED
    }

    private final RegisterReading reading;
    private final Form form;

    private JudgedRange(RegisterReading reading, Form form) {
        this.reading = reading;
        this.form = form;
    }

    /** Judges {@code register..tip} of {@code reading} under the gnome range rule, for a commit on the tip. */
    static Judgement over(GnomeRangeInspection inspection, RegisterReading reading) {
        return over(inspection, reading, reading.tip(), AdmissionRule.gnomeRange());
    }

    /**
     * Judges {@code register..top} of {@code reading} under {@code rule}: {@code top} is the tip, or
     * a harvest the caller checked descends from it.
     */
    static Judgement over(GnomeRangeInspection inspection, RegisterReading reading, String top, AdmissionRule rule) {
        boolean closingOnTip = top.equals(reading.tip());
        switch (reading.relation()) {
            case TipRelation.AtRegister ignored
            when closingOnTip -> {
                return new Judgement.Passed(new JudgedRange(reading, Form.NOTHING_ABOVE));
            }
            case TipRelation.AtRegister ignored -> {}
            case TipRelation.AboveRegister ignored -> {}
            case TipRelation.Diverged ignored -> {
                return new Judgement.Unlandable(describe(reading));
            }
            case TipRelation.NoRegister ignored -> {
                return new Judgement.Unlandable(describe(reading));
            }
        }
        String register = reading.registered().orElseThrow().id();
        return switch (inspection.inspect(register, top, rule)) {
            case RangeVerdict.Clean ignored -> new Judgement.Passed(new JudgedRange(reading, Form.INSPECTED));
            case RangeVerdict.CannotVerify cannot -> new Judgement.CannotVerify(cannot.evidence());
            case RangeVerdict.Violated violated
            when closingOnTip ->
                // Every range this clone admits passed the admission's stricter rule, so a range
                // above the register that fails here came from elsewhere — origin, or a hand push.
                new Judgement.Violated(UntrustedText.factory("the range " + register + ".." + top
                        + " above the register was not admitted by this clone: "
                        + violated.reason().forLog()));
            case RangeVerdict.Violated violated -> new Judgement.Violated(violated.reason());
        };
    }

    /**
     * The form of a reading that is {@link TipRelation.AtRegister}, closed at its tip: there is no
     * range above the register to judge.
     *
     * @throws IllegalStateException for any other relation
     */
    static JudgedRange nothingAbove(RegisterReading reading) {
        if (!(reading.relation() instanceof TipRelation.AtRegister)) {
            throw new IllegalStateException(
                    "a range stands above the register: " + describe(reading).forLog());
        }
        return new JudgedRange(reading, Form.NOTHING_ABOVE);
    }

    /** The {@code Aborted} outcome's form: the range of {@code reading} failed, and nothing is taken from it. */
    static JudgedRange refused(RegisterReading reading) {
        return new JudgedRange(reading, Form.REFUSED);
    }

    /** Host mode's form: the range of {@code reading} is not judged at the register's move (NG3, NG10). */
    static JudgedRange hostUndefended(RegisterReading reading) {
        return new JudgedRange(reading, Form.HOST_UNDEFENDED);
    }

    /**
     * The register's expected value for a write of the pair as {@code read} saw it — present for a
     * tip at or above the register, empty for a branch's first closing commit (no register: only a
     * form that judges nothing reaches one, since {@link #over} refuses it) — after checking this
     * judgement was made for that reading.
     *
     * @throws IllegalStateException for another reading, any other relation, or a refused range
     */
    Optional<String> expectedRegister(RegisterReading read) {
        if (form == Form.REFUSED) {
            throw new IllegalStateException("a refused range is closed by the Aborted outcome alone: "
                    + describe(read).forLog());
        }
        return expectedRegisterOfAbort(read);
    }

    /** As {@link #expectedRegister}, a refused range accepted: the {@code Aborted} outcome's writer alone. */
    Optional<String> expectedRegisterOfAbort(RegisterReading read) {
        if (!reading.equals(read)) {
            throw new IllegalStateException("the range was judged for another reading of the pair: "
                    + describe(read).forLog());
        }
        return switch (read.relation()) {
            case TipRelation.AtRegister ignored ->
                Optional.of(read.registered().orElseThrow().id());
            case TipRelation.AboveRegister ignored ->
                Optional.of(read.registered().orElseThrow().id());
            case TipRelation.NoRegister ignored -> Optional.empty();
            case TipRelation.Diverged ignored ->
                throw new IllegalStateException(
                        "the pair takes no closing commit: " + describe(read).forLog());
        };
    }

    /** The pair as read, for a refusal that names it. */
    static UntrustedText describe(RegisterReading reading) {
        String register = reading.registered()
                .map(RegisteredCommit::id)
                .orElseGet(() -> reading.relation() instanceof TipRelation.NoRegister none
                        ? "none (" + none.register() + ")"
                        : "none");
        return UntrustedText.factory("the task branch at " + reading.tip() + " with its register at " + register + " ("
                + reading.relation().getClass().getSimpleName() + ")");
    }
}
