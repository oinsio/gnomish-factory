package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The result of parsing a GitHub structural comment body back into its
 * coordination fields (design D9, FR7 of add-tracker-port): the marker
 * {@code kind}, the {@code instance} that posted it, the {@code at}
 * timestamp, the marker format {@code version}, the {@code humanText}
 * remainder — the plain-text line(s) that followed the hidden HTML comment
 * in the original comment body, verbatim — and the optional {@code reason}
 * field a {@link GithubMarkerKind#PARK} marker carries (the dedicated
 * park-kind marker's wire-level {@code reason} field, holding the lowercase
 * wire value of a {@link com.github.oinsio.gnomish.app.port.tracker.ParkReason};
 * every other kind, including {@link GithubMarkerKind#FINISH}, leaves it
 * {@code null}). The dedicated {@code park}/{@code finish} kinds replaced the
 * earlier dual-use {@code report} kind (enforce-finish-terminality design D1),
 * so a park is never inferred from field presence.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR7 of add-tracker-port, FR9 of add-subscription-limit-gate.
 *
 * @param kind the recognized marker kind
 * @param instance the identifier of the instance that posted the marker; never blank
 * @param at when the marker was created; never null
 * @param version the structural-JSON format version the marker was rendered with
 * @param humanText the human-readable text following the structural comment line
 * @param reason the wire value of the park reason for a {@code PARK} marker,
 *     or {@code null} for every other marker
 * @param identity the content identity keying the find-then-upsert primitive
 *     (FR11 of harden-task-branch-contract), or {@code null} for a marker
 *     written before that contract or outside the upsert protocol
 * @param epoch the tenure's claim epoch the write was stamped with (FR13), or
 *     {@code null} when the writer held no tenure — and on a {@code claim}
 *     marker, whose own comment id is the epoch
 * @param held the condition a {@code held} marker names, its key and model scope (FR9, D20 of
 *     add-subscription-limit-gate), or
 *     {@code null} on every other kind; never null on a {@code held} marker, which parses only with
 *     one
 */
public record ParsedMarker(
        GithubMarkerKind kind,
        String instance,
        Instant at,
        int version,
        UntrustedText humanText,
        @Nullable String reason,
        @Nullable GithubCommentIdentity identity,
        @Nullable ClaimEpoch epoch,
        @Nullable ConditionIdentity held) {}
