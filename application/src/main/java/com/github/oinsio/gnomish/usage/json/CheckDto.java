package com.github.oinsio.gnomish.usage.json;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code gnomish usage --json} mini-contract's per-check shape carried under a row's {@code
 * checks} array — mirrors {@code state.json}'s {@code StateCheckDto} field-for-field (design D5),
 * as a distinct class in this package.
 *
 * <p>Implements FR14, NFR-C1 of add-git-workflow; FR7 of migrate-verify-to-executor-contract; FR6 of
 * harden-verification-integrity.
 *
 * @param ref the label of the check that ran
 * @param verdict the lowerCamel verdict discriminator ({@code pass}/{@code fail}/{@code
 *     cannotVerify})
 * @param findings the check's structured findings: a {@code fail}'s, or a {@code pass}'s results
 *     below the threshold (possibly empty; design D5 as amended of
 *     migrate-verify-to-executor-contract); empty for {@code cannotVerify}
 * @param durationMillis the wall time the check took, in milliseconds
 * @param reason the {@code cannotVerify} short cause, or {@code null} otherwise
 * @param details the {@code cannotVerify} free-text detail, or {@code null} otherwise
 * @param runUrl the passing external check's platform run URL, or {@code null} when the verdict
 *     carries none (NFR-O2 of add-sandbox-core)
 * @param severity the check's severity token, {@code "blocking"} or {@code "advisory"} (FR6 of
 *     harden-verification-integrity)
 */
public record CheckDto(
        String ref,
        String verdict,
        List<FindingDto> findings,
        long durationMillis,
        @Nullable String reason,
        @Nullable String details,
        @Nullable String runUrl,
        String severity) {}
