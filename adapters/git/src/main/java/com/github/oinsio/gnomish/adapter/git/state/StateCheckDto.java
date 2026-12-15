package com.github.oinsio.gnomish.adapter.git.state;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's per-check shape carried under an attempt's
 * {@code checks} array: {@code ref}, {@code verdict}, {@code findings}, {@code
 * durationMillis} — mirrors {@code status.json}'s {@code CheckDto} flattening
 * field-for-field (design D5), as a distinct class in this package. {@code
 * verdict} renders as a bare lowerCamel string discriminator ({@code "pass"} /
 * {@code "fail"} / {@code "cannotVerify"}) with the domain {@code Verdict}'s
 * payload flattened onto this same record rather than nested:
 *
 * <ul>
 *   <li>{@code Verdict.Pass} — {@code verdict = "pass"}, {@code findings} carrying
 *       the results below the threshold (possibly empty; design D5 as amended of
 *       migrate-verify-to-executor-contract),
 *       {@code reason}/{@code details} both {@code null}, {@code runUrl} carrying
 *       the platform run link when the verdict has one
 *   <li>{@code Verdict.Fail} — {@code verdict = "fail"}, {@code findings}
 *       populated, {@code reason}/{@code details}/{@code runUrl} all {@code null}
 *   <li>{@code Verdict.CannotVerify} — {@code verdict = "cannotVerify"}, {@code
 *       findings = []}, {@code reason}/{@code details} populated from the verdict,
 *       {@code runUrl} {@code null}
 * </ul>
 *
 * <p>{@code severity} is the check's {@code Severity} wire token ({@code "blocking"} / {@code
 * "advisory"}), written on every check so a resumed run reads back whether the result gated the
 * stage; it is absent from a document written before it existed, which reads as {@code blocking}
 * (FR6 of harden-verification-integrity).
 *
 * <p>{@code denials} are the egress denials the check's own requests were refused, those of its
 * requests that answered {@code pending} included, in the one denial shape attempts use ({@link
 * StateDenialMapper}); written on every check, possibly empty, as an attempt's list is, and absent
 * from a document written before it existed, which reads as an empty list (FR15, NFR-R2 of
 * fix-egress-denial-channel). No derived field reads it.
 *
 * <p>Implements FR3, FR4 of add-git-workflow; NFR-O2 of add-sandbox-core; FR7 of
 * migrate-verify-to-executor-contract; FR6 of harden-verification-integrity; FR15, NFR-R2 of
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
 * @param severity the check's severity token; {@code null} only in a document written before the
 *     field existed
 * @param denials the egress denials of the check's requests; empty when there were none or the
 *     document predates the field
 */
public record StateCheckDto(
        String ref,
        String verdict,
        List<StateFindingDto> findings,
        long durationMillis,
        @Nullable String reason,
        @Nullable String details,
        @Nullable String runUrl,
        @Nullable String severity,
        List<StateDenialDto> denials) {

    public StateCheckDto {
        denials = StateDenialMapper.absentAsEmpty(denials);
    }
}
