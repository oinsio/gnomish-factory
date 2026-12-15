package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.program.ProgramCheckBinding;
import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding;
import com.github.oinsio.gnomish.app.port.check.BoundCheck;
import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;

/**
 * The check half of a {@link RegistryEntry} that binds each request in an environment of its own: a
 * check request and an arbiter consult (design D3 of add-decision-arbiter), always together. A law's
 * program binds both through its {@link ProgramCheckBinding}, in a fresh box per request (task 5.3 of
 * migrate-verify-to-executor-contract); the agent through its {@link AgentCheckBinding}, in a fresh
 * box per request or on the host (design D12 of extract-agent-round-runner). It keeps nothing it
 * bound.
 *
 * <p>Implements FR1, FR13 of migrate-verify-to-executor-contract; FR14 of extract-agent-round-runner;
 * FR7 of add-decision-arbiter.
 */
final class BoxedCheck {

    private final RequestBinding request;
    private final ConsultBinding consult;

    private BoxedCheck(RequestBinding request, ConsultBinding consult) {
        this.request = request;
        this.consult = consult;
    }

    /** A law's program's check half, over its fresh boxes; never null. */
    static BoxedCheck program(ProgramCheckBinding checks) {
        return new BoxedCheck(checks::bind, checks::consulted);
    }

    /** The agent's check half, which binds a check request and a consult alike; never null. */
    static BoxedCheck agent(AgentCheckBinding checks) {
        return new BoxedCheck((ref, workspace) -> checks.bind(workspace), checks::bind);
    }

    /** One check request, bound in its own environment; never null. */
    BoundCheck bound(CheckRef ref, Workspace workspace) {
        return request.bind(ref, workspace);
    }

    /** One arbiter consult, bound in its own environment; never null. */
    BoundCheck consulted(Workspace workspace) {
        return consult.bind(workspace);
    }

    /** How one check request is bound. */
    @FunctionalInterface
    private interface RequestBinding {
        BoundCheck bind(CheckRef ref, Workspace workspace);
    }

    /** How one arbiter consult is bound. */
    @FunctionalInterface
    private interface ConsultBinding {
        BoundCheck bind(Workspace workspace);
    }
}
