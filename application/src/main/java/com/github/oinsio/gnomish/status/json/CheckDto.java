package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's per-check shape carried under an attempt's {@code checks}
 * array: {@code ref}, {@code verdict}, {@code findings}, {@code durationMillis}
 * (spec.md canonical example). {@code verdict} renders as a bare lowerCamel string
 * discriminator ({@code "pass"} / {@code "fail"} / {@code "cannotVerify"}) with the
 * domain {@code Verdict}'s payload flattened onto this same record, following the
 * canonical example literally (its {@code verdict} is a sibling of {@code
 * findings}/{@code durationMillis}, not a nested object):
 *
 * <ul>
 *   <li>{@code Verdict.Pass} — {@code verdict = "pass"}, {@code findings} carrying
 *       the results below the threshold (possibly empty; design D5 as amended of
 *       migrate-verify-to-executor-contract),
 *       {@code reason}/{@code details} both {@code null}, {@code runUrl} carrying
 *       the platform run link when the verdict has one
 *   <li>{@code Verdict.Fail} — {@code verdict = "fail"}, {@code findings} populated,
 *       {@code reason}/{@code details}/{@code runUrl} all {@code null}
 *   <li>{@code Verdict.CannotVerify} — {@code verdict = "cannotVerify"}, {@code
 *       findings = []}, {@code reason}/{@code details} populated from the verdict,
 *       {@code runUrl} {@code null}
 * </ul>
 *
 * <p>{@code severity} is the check's severity token on every check, so an advisory result reads as
 * a note, distinct from a failure (FR6, UX2 of harden-verification-integrity).
 *
 * <p>{@code denials} carries the egress denials of the check's own requests, in the finding shape
 * the round's {@code denials} use and without their identities, apart from the round's list. It is
 * written only when the check was refused something, so a check refused nothing shows no section
 * for them; a reader takes an absent field as empty (FR19, UX5 of fix-egress-denial-channel). It is
 * observability only: {@code verdict} reads the same with or without it.
 *
 * <p>Implements FR11, M3 of add-manual-run; NFR-O2 of add-sandbox-core; FR7 of
 * migrate-verify-to-executor-contract; FR6, UX2 of harden-verification-integrity; FR19, UX5 of
 * fix-egress-denial-channel.
 *
 * @param ref the label of the check that ran
 * @param verdict the lowerCamel verdict discriminator
 * @param findings the check's structured findings: a {@code fail}'s, or a {@code
 *     pass}'s results below the threshold; empty for {@code cannotVerify}
 * @param durationMillis the wall time the check took, in milliseconds
 * @param reason the {@code cannotVerify} short cause, or {@code null} otherwise
 * @param details the {@code cannotVerify} free-text detail, or {@code null}
 *     otherwise
 * @param runUrl the passing external check's platform run URL, or {@code null}
 *     when the verdict carries none
 * @param severity the check's severity token, {@code "blocking"} or {@code "advisory"} (FR6 of
 *     harden-verification-integrity)
 * @param denials the egress denials of the check's requests; omitted when empty (FR19 of
 *     fix-egress-denial-channel)
 */
public record CheckDto(
        String ref,
        String verdict,
        List<FindingDto> findings,
        long durationMillis,
        @Nullable String reason,
        @Nullable String details,
        @Nullable String runUrl,
        String severity,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FindingDto> denials) {}
