package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.git.AttemptChanges;
import com.github.oinsio.gnomish.app.port.git.AttemptChangesSource;
import com.github.oinsio.gnomish.app.port.git.ProtectedAttemptChanges;
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors;
import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.executorcontract.Describe;
import com.github.oinsio.gnomish.executorcontract.EnforcementLevel;
import com.github.oinsio.gnomish.executorcontract.Executor;
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.FailureClass;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.SarifRun;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.pendingkey.PendingKey;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The {@code diff-scope} built-in verdict executor (FR3, NFR-R2 of harden-verification-integrity;
 * design D2 as amended 2026-12-04): what the current attempt changed against the task base, read
 * from the run's one {@link AttemptChangesSource} over the factory clone's objects — never the box,
 * never the working copy, and never a range of its own — judged by {@link DiffScopeFindings}. It
 * opens no environment and does not narrow the working copy, so it judges a host run as it judges a
 * box run.
 *
 * <p>A run with no range (the in-place run) or a range the source cannot read answers {@code failed}
 * with class {@code infrastructure} naming why: an unknown list is never judged as an empty one (D2
 * item 5). Settings the schema refuses are {@code failed/infrastructure} too; the load seam refuses
 * them first ({@link DiffScopeSettings#validate}).
 *
 * <p>The describe declares role {@code verdict} alone, the settings schema of {@link
 * DiffScopeSettings}, no credential, no egress and no poll; the run mediates no model, so its usage
 * is a known zero.
 *
 * <p>Implements FR3, NFR-R2, NFR-O1, UX1, M1 of harden-verification-integrity.
 */
public final class DiffScopeExecutor implements Executor {

    /** The built-in's name in the executor registry. */
    public static final String NAME = BuiltInExecutors.DIFF_SCOPE;

    private final ProtectedAttemptChanges changes;
    private final DiffScopeFindings findings;

    /**
     * @param changes the run's one source of what the current attempt changed, with the law's matcher
     *     over its protected globs; never null
     * @param allowsProtected whether the judged check's stage declares {@code allows-protected}
     */
    public DiffScopeExecutor(ProtectedAttemptChanges changes, boolean allowsProtected) {
        this.changes = changes;
        this.findings = new DiffScopeFindings(changes, allowsProtected);
    }

    @Override
    public Describe describe() {
        return describeAnswer();
    }

    /**
     * The describe answer, the same for every binding: what the executor registry entry carries
     * before any check is bound.
     *
     * @return a fresh answer; never null
     */
    public static Describe describeAnswer() {
        return new Describe(
                Describe.SPOKEN_PROTOCOL_VERSION,
                UntrustedText.factory(BuiltInExecutors.VERSION),
                List.of(Role.VERDICT),
                List.of(),
                DiffScopeSettings.schema(),
                List.of(),
                List.of(),
                null,
                List.of(),
                EnforcementLevel.PROMPT_ONLY,
                true,
                false);
    }

    @Override
    public ExecutorResult start(ExecutorRequest request) {
        if (request.role() != Role.VERDICT) {
            return failed(
                    InfrastructureReason.REFUSED,
                    UntrustedText.factory(NAME + " answers verdict runs only, and was asked for a "
                            + request.role().wire() + " run"),
                    null);
        }
        Map<String, Object> settings = ExecutorContractJson.settingsValues(request.settings());
        if (!DiffScopeSettings.accepted(settings)) {
            return failed(
                    InfrastructureReason.NO_RESULT,
                    UntrustedText.factory(NAME + " settings break its settings schema"),
                    null);
        }
        return switch (changes.current()) {
            case AttemptChanges.NoRange ignored ->
                failed(
                        InfrastructureReason.NO_RESULT,
                        UntrustedText.factory(NAME + " has no attempt range to judge: this run has no attempt"
                                + " commit and no task base"),
                        null);
            case AttemptChanges.Unreadable unreadable ->
                failed(
                        InfrastructureReason.NO_RESULT,
                        UntrustedText.factory(NAME + " cannot read the attempt range"),
                        unreadable.reason());
            case AttemptChanges.Listed listed -> answered(listed, settings);
        };
    }

    @Override
    public ExecutorResult poll(ExecutorRequest request, PendingKey key) {
        return failed(
                InfrastructureReason.REFUSED,
                UntrustedText.factory(NAME + " is never pending, so there is nothing to poll"),
                null);
    }

    private ExecutorResult answered(AttemptChanges.Listed listed, Map<String, Object> settings) {
        var verdict = new Answer.Verdict(List.of(
                new SarifRun(UntrustedText.factory(NAME), findings.of(listed, DiffScopeSettings.cap(settings)), null)));
        return new ExecutorResult(
                Status.COMPLETED,
                null,
                null,
                null,
                ExecutorContractJson.answerTree(verdict),
                Usage.knownZero(),
                List.of());
    }

    /**
     * A run that produced no answer: {@code failed/infrastructure} with the reason the arm names
     * (design D13 of add-decision-arbiter): {@code refused} for a wrong role or a poll, a request a
     * repeat would meet again; {@code no-result} when no change list could be judged.
     */
    private static ExecutorResult failed(
            InfrastructureReason why, UntrustedText reason, @Nullable UntrustedText details) {
        return new ExecutorResult(
                Status.FAILED,
                FailureClass.INFRASTRUCTURE,
                null,
                reason,
                null,
                Usage.knownZero(),
                List.of(),
                null,
                null,
                details,
                why,
                null);
    }
}
