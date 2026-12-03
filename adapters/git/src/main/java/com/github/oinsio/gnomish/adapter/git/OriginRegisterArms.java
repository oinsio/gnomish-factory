package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.Optional;
import java.util.function.BiPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What origin's observed register does to the clone's register when the replica reconcile acts on
 * the pair (design D23 rule 2, D24 of harden-verification-integrity): the register moves only
 * forward, from the clone's {@code L} to origin's {@code O}, except for the one named exception —
 * the discard of a diverged local line under a tenure. A candidate below the clone's register is
 * never written; one WARN names both values.
 *
 * <p>The decision only: {@link FactoryRegister} writes it in the transaction that moves the branch
 * ({@link FactoryRegister#adopt}) or verifies it unmoved ({@link FactoryRegister#follow}).
 * Ancestry is an oracle, as in {@link ReplicaRelation}.
 *
 * <p>Implements FR19, FR20 of harden-verification-integrity.
 */
final class OriginRegisterArms {

    private static final Logger log = LoggerFactory.getLogger(OriginRegisterArms.class);

    private OriginRegisterArms() {}

    /**
     * Where the branch already holds origin's line (equal or ahead): origin's register, when the
     * clone's may move forward to it — {@code L} absent or an ancestor of {@code O}, and {@code O}
     * on the local line.
     *
     * @param taskId the task, for the warning
     * @param localTip the clone's branch tip
     * @param local the clone's register, {@code L}
     * @param origin origin's observed register, {@code O}
     * @param isAncestor whether its first argument is an ancestor of, or equal to, its second
     * @return {@code O} when the register moves to it; empty when it stays
     */
    static Optional<String> forward(
            String taskId,
            String localTip,
            Optional<String> local,
            Optional<String> origin,
            BiPredicate<String, String> isAncestor) {
        if (origin.isEmpty() || origin.equals(local)) {
            return Optional.empty();
        }
        if (!descends(taskId, local, origin.get(), isAncestor)) {
            return Optional.empty();
        }
        return isAncestor.test(origin.get(), localTip) ? origin : Optional.empty();
    }

    /**
     * The register's update in the transaction that moves the branch to origin's tip, by the six
     * arms of D24's table.
     *
     * @param taskId the task the register belongs to
     * @param local the clone's register, {@code L}
     * @param observed origin's pair as the touchpoint fetch observed it: its tip and {@code O}
     * @param relation the local line against origin's: {@code BEHIND}; {@code AHEAD}, a foreign
     *     range given up under a tenure (design D28 rule 3), origin's tip at or above {@code L}; or
     *     {@code DIVERGED} under a tenure the caller verified
     * @param isAncestor whether its first argument is an ancestor of, or equal to, its second
     * @return the register's update, or empty when it stays as it is
     */
    static Optional<RefTransaction.Update> adopting(
            String taskId,
            Optional<String> local,
            OriginObservation.Observed observed,
            DivergenceOutcome relation,
            BiPredicate<String, String> isAncestor) {
        String name = FactoryRegisterRefs.of(taskId).name();
        Optional<String> origin = observed.register();
        return switch (relation) {
            // Behind: forward only. Origin absent leaves L for the next closing push to restore at
            // origin; L and O both absent leave the pair NoRegister, classified Unregistered. A
            // foreign range given up (AHEAD, D28 rule 3) is no divergence: origin's tip stands at or
            // above L, so the register goes forward only, as from behind (FR19).
            case BEHIND, AHEAD ->
                origin.filter(o -> descends(taskId, local, o, isAncestor))
                        .map(o -> new RefTransaction.Update(name, o, expected(local, o)));
            // Diverged under a tenure, the named exception of D23 rule 2: the register follows
            // origin's line. With none at origin, an L off origin's line names a commit given up and
            // is deleted, as before this decision; an L origin's line also holds stays, the range
            // above it judged by whoever closes it (D26).
            case DIVERGED ->
                origin.isPresent()
                        ? Optional.of(new RefTransaction.Update(name, origin.get(), expected(local, origin.get())))
                        : local.filter(l -> !isAncestor.test(l, observed.tip()))
                                .map(l -> RefTransaction.Update.deletion(name, l));
            case EQUAL, NO_REMOTE_TRACKING_REF ->
                throw new IllegalArgumentException("the branch moves to origin's line only from behind, from a"
                        + " foreign range or diverged, not " + relation);
        };
    }

    /** Whether {@code O} is {@code L} or ahead of it; one WARN when the clone's register is not below. */
    private static boolean descends(
            String taskId, Optional<String> local, String origin, BiPredicate<String, String> isAncestor) {
        if (local.isEmpty() || isAncestor.test(local.get(), origin)) {
            return true;
        }
        log.warn(
                OperatorEvent.ORIGIN_REGISTER_BELOW_CLONE.head()
                        + "origin's register is not ahead of the clone's, which stays: taskId={}, clone={}, origin={}",
                taskId,
                local.get(),
                origin);
        return false;
    }

    /** The register's expected value: {@code L}, or "must not exist" in the object format's width. */
    private static String expected(Optional<String> local, String width) {
        return local.orElse("0".repeat(width.length()));
    }
}
