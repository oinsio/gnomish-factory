package com.github.oinsio.gnomish.domain.pipeline;

import java.util.List;

/**
 * The sandbox declarations a stage carries in its Mechanism section
 * ({@code .claude/rules/stage-description.md} §5, "workspace requirements"): the
 * named {@code needs} the stage places on its environment (e.g. {@code docker-inside}),
 * reconciled against the bound adapter's capability passport; an unmet need refuses
 * the stage fail-closed (FR14 of add-sandbox-core). Carried here as inert data in
 * declaration order — nothing is reconciled in the domain model.
 *
 * <p>A repo never weakens isolation: it never names a binding or requests host
 * execution — adapter binding and any weakening live only in factory installation
 * config (FR14). A binding request in a manifest is refused at the adapter's
 * structural tier before this record is ever built, so no "requested binding" field
 * exists here by construction. The former {@code requiresFresh} knob is gone: every
 * attempt gets a box of its own (design D11 of harden-verification-integrity), and
 * the loader refuses the key (FR10 of that change).
 *
 * <p>Implements FR12, FR14 of add-sandbox-core; FR10 of harden-verification-integrity.
 *
 * @param needs the stage's named environment requirements, in declaration order
 *     (FR12); possibly empty; immutable
 */
public record Sandbox(List<String> needs) {

    public Sandbox {
        needs = List.copyOf(needs);
    }

    /**
     * The empty declaration — no needs — carried by every stage that declares no
     * {@code sandbox} block, so the Mechanism always has a non-null {@link Sandbox}
     * and callers never null-check.
     *
     * @return a shared empty declaration
     */
    public static Sandbox none() {
        return new Sandbox(List.of());
    }
}
