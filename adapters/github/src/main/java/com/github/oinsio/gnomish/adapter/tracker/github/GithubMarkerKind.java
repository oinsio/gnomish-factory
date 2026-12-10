package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.ParkReason;

/**
 * The structural-marker kind vocabulary the GitHub adapter recognizes in a
 * comment body (design D9, FR7 of add-tracker-port; split into {@code park}
 * and {@code finish} by design D1 of enforce-finish-terminality): {@code
 * claim} (lease claim), {@code abort} (infrastructure abort marker), {@code
 * ack} ("acting on decision" acknowledgment), {@code note} (best-effort
 * out-of-band note, e.g. a revocation salvage note), {@code park} (a
 * working &rarr; needs-human report carrying a {@link ParkReason} payload),
 * {@code finish} (a working &rarr; delivered final report), {@code
 * progress} (a durable-progress marker that anchors abort-count
 * reconstruction without itself acting as a claim boundary; design D3 of
 * fix-abort-progress-reset), and {@code stale_claim_removed} (a reaper's
 * stale-claim-removal boundary marker; design D12 of add-claim-heartbeat), and {@code
 * index_repair} (a reaper's record that it brought a task's labels back to what its recorded truth
 * implies — deliberately NOT a claim boundary, since it implies no state of its own and must never
 * displace the boundary whose flip it completes; FR19 of harden-task-branch-contract), and {@code
 * held} (a note under the claim naming the condition that holds the task, its executor and account
 * in the marker's own fields — no claim boundary and no transition; the ready listing's held fact
 * is the newest one no claim follows; FR9 of add-subscription-limit-gate). An instance older than
 * {@code held} drops it as an unknown kind, with a warning, and reads the task as an ordinary
 * returned one.
 *
 * <p>{@code park} and {@code finish} are structurally distinct kinds rather
 * than a single dual-use marker discriminated by an optional field, because
 * a later "decline finished task" feature acts autonomously on this
 * distinction and a misread would be destructive (design D1 of
 * enforce-finish-terminality).
 *
 * <p>The wire value is the lowercase enum name (e.g. {@code "claim"}), never
 * the Java constant name, so the JSON stays stable regardless of enum
 * declaration order or renames on the Java side. The removal kind's wire value
 * is therefore {@code "stale_claim_removed"} (underscore, not the hyphenated
 * {@code stale-claim-removed} of design D12's prose): the value round-trips
 * only within this adapter — {@link GithubMarker#parse} reads back exactly what
 * {@link #wireValue()} wrote — so the separator carries no external contract,
 * and keeping the uniform {@code name().toLowerCase(ROOT)} mapping avoids a
 * per-constant override with no observable benefit.
 *
 * <p>Implements FR7 of add-tracker-port, FR4 of add-claim-heartbeat, FR1 FR2
 * of enforce-finish-terminality, FR9 of add-subscription-limit-gate.
 */
public enum GithubMarkerKind {
    CLAIM,
    ABORT,
    ACK,
    NOTE,
    PARK,
    FINISH,
    PROGRESS,
    STALE_CLAIM_REMOVED,
    INDEX_REPAIR,
    HELD;

    /** The lowercase wire value used in the structural JSON's {@code kind} field. */
    String wireValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Resolves a wire value back to its enum constant.
     *
     * @throws IllegalArgumentException if {@code wireValue} matches no known kind
     */
    static GithubMarkerKind fromWireValue(String wireValue) {
        for (GithubMarkerKind kind : values()) {
            if (kind.wireValue().equals(wireValue)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("unknown gnomish marker kind: '" + wireValue + "'");
    }
}
