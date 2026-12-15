package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.CheckResult;
import com.github.oinsio.gnomish.domain.engine.Verdict;
import com.github.oinsio.gnomish.domain.pipeline.Severity;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The one check-result shape {@code state.json} uses, both ways: a domain {@link CheckResult} to
 * its {@link StateCheckDto} and back, the verdict flattened onto the record by an exhaustive switch
 * and the check's {@link Severity} written as its wire token, so a resumed run reads back whether
 * each recorded result gated the stage (FR6 of harden-verification-integrity). A document written
 * before the severity existed has no {@code severity} field: it reads as {@link Severity#DEFAULT},
 * the severity every check had then. An unknown token is refused, as an unknown verdict is.
 *
 * <p>Split out of {@link StateJsonMapper} when the check result gained its severity, as {@link
 * StateStopMapper} and {@link StatePendingPollMapper} were, to keep that file within the project's
 * file-size invariant.
 *
 * <p>The check's denials go both ways through {@link StateDenialMapper}, the one denial shape of
 * the state file (FR15 of fix-egress-denial-channel).
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR7 of migrate-verify-to-executor-contract; FR6 of
 * harden-verification-integrity; FR15, NFR-R2 of fix-egress-denial-channel.
 *
 * <p>An {@link UntrustedExit} (design D2 of type-untrusted-text): a check's label and a
 * cannot-verify's reason and details are written verbatim into {@code state.json}; the read side
 * mints them back as branch-document text.
 */
@UntrustedExit
final class StateCheckMapper {

    private StateCheckMapper() {}

    static StateCheckDto toDto(CheckResult check) {
        long durationMillis = check.duration().toMillis();
        String label = check.checkRef().label().raw();
        String severity = check.severity().wire();
        List<StateDenialDto> denials = StateDenialMapper.toDtos(check.denials());
        return switch (check.verdict()) {
            case Verdict.Pass pass ->
                new StateCheckDto(
                        label,
                        "pass",
                        StateFindingMapper.toDtos(pass.findings()),
                        durationMillis,
                        null,
                        null,
                        pass.runUrl(),
                        severity,
                        denials);
            case Verdict.Fail fail ->
                new StateCheckDto(
                        label,
                        "fail",
                        StateFindingMapper.toDtos(fail.findings()),
                        durationMillis,
                        null,
                        null,
                        null,
                        severity,
                        denials);
            case Verdict.CannotVerify cannotVerify ->
                new StateCheckDto(
                        label,
                        "cannotVerify",
                        List.of(),
                        durationMillis,
                        cannotVerify.reason().raw(),
                        cannotVerify.details().raw(),
                        null,
                        severity,
                        denials);
        };
    }

    static CheckResult fromDto(StateCheckDto dto) {
        // The wire format carries only the check's label, never its zero-based
        // list index; index 0 is a placeholder (see StateJsonMapper's class note).
        CheckRef ref = new CheckRef(0, UntrustedText.branchDocument(dto.ref()));
        Verdict verdict =
                switch (dto.verdict()) {
                    case "pass" -> new Verdict.Pass(dto.runUrl(), StateFindingMapper.fromDtos(dto.findings()));
                    case "fail" -> new Verdict.Fail(StateFindingMapper.fromDtos(dto.findings()));
                    case "cannotVerify" ->
                        // The branch-document re-mint (design D3): what this reader lifts out of
                        // the state file was written by some instance, so it comes back as the
                        // branch's text rather than as whatever medium originally produced it.
                        new Verdict.CannotVerify(
                                UntrustedText.branchDocument(Objects.requireNonNull(dto.reason(), "reason")),
                                UntrustedText.branchDocument(Objects.requireNonNull(dto.details(), "details")));
                    default -> throw new IllegalArgumentException("Unknown Verdict: " + dto.verdict());
                };
        return new CheckResult(
                ref,
                verdict,
                Duration.ofMillis(dto.durationMillis()),
                severityOf(dto.severity()),
                StateDenialMapper.fromDtos(dto.denials()));
    }

    /** The severity a recorded token names; an absent token is a pre-severity record's default. */
    private static Severity severityOf(@Nullable String token) {
        if (token == null) {
            return Severity.DEFAULT;
        }
        return Severity.fromWire(token).orElseThrow(() -> new IllegalArgumentException("Unknown Severity: " + token));
    }
}
