package com.github.oinsio.gnomish.app.conformance;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.oinsio.gnomish.app.describe.ProgramBounds;
import com.github.oinsio.gnomish.executorcontract.ChangeKind;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.Policy;
import com.github.oinsio.gnomish.executorcontract.ProtectedChange;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.RoleInputs;
import com.github.oinsio.gnomish.executorcontract.Workspace;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * What the conformance kit asks of a candidate in one role (FR12 of define-executor-contract); {@link
 * CaseJudgement} judges what it answered.
 *
 * <p>The {@code verdict} request carries one protected change (design D3 of
 * harden-verification-integrity), as every factory {@code verdict} request may, so the kit's wire
 * check judges that field against the request schema and a candidate is seen to read a request that
 * carries it.
 *
 * <p>Implements FR12 of define-executor-contract; FR4 of harden-verification-integrity; FR17 of
 * add-signal-transitions.
 */
@NullMarked
final class CaseRequest {

    /** The options a {@code decision} request offers. */
    static final List<String> OPTIONS = List.of("first option", "second option");

    /** The protected change a {@code verdict} request carries. */
    static final ProtectedChange PROTECTED_CHANGE =
            new ProtectedChange("config/thresholds.yaml", "config/**", ChangeKind.MODIFIED);

    private CaseRequest() {}

    /**
     * The request the kit sends in {@code role} for {@code kase}; the signal case's alone offers a
     * signal (design D23 of add-signal-transitions).
     *
     * @param kase the case the request belongs to; never null
     * @param role the role asked; never null
     * @param workspace the case's working copy; never null
     * @param settings the settings the request carries; never null
     * @return the request; never null
     */
    static ExecutorRequest of(KitCase kase, Role role, Workspace workspace, ObjectNode settings) {
        RoleInputs inputs =
                switch (role) {
                    case TRANSFORM ->
                        RoleInputs.transform(
                                "Make the change the conformance case asks for.",
                                kase == KitCase.SIGNAL ? List.of(SignalCase.OFFERED) : List.of());
                    case VERDICT ->
                        RoleInputs.verdict("The working copy is left as the case found it.", List.of(PROTECTED_CHANGE));
                    case DECISION -> RoleInputs.decision("Which option does the conformance case choose?", OPTIONS);
                    case EFFECT -> RoleInputs.none();
                };
        Policy policy = role == Role.TRANSFORM ? new Policy.WorkspaceWrite() : new Policy.ReadOnly();
        return new ExecutorRequest(
                role, workspace, policy, inputs, settings, ProgramBounds.DEFAULTS.hints(), List.of(), null);
    }
}
