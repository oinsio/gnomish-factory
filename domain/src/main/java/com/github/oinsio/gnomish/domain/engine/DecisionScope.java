package com.github.oinsio.gnomish.domain.engine;

import java.util.Optional;

/**
 * How far a decision reaches into later rounds' briefings (glossary "Decision scope"; design D8 of
 * add-decision-arbiter, as amended 2026-12-07): a {@link #TASK} decision into every later round of
 * the task, a {@link #STAGE} decision only into the rounds, checks and consults of the stage it was
 * made in. {@link #DEFAULT} is {@link #TASK}: a record with no scope, or a scope token this build
 * does not know, reads as task, so a decision is shown too widely before it is lost.
 *
 * <p>The producer of an arbiter's scope is the stage's {@code decisions.scope} key, read when the
 * consult is issued; a human's decision is always {@link #TASK}.
 *
 * <p>Each constant has one wire token, the word a manifest and a branch document spell ({@link
 * #wire()}), and {@link #fromWire(String)} is its one reader, so the token set lives in one place
 * and the round trip is pinned by a spec over every constant.
 *
 * <p>Implements FR1, FR9 of add-decision-arbiter.
 */
public enum DecisionScope {
    TASK("task"),
    STAGE("stage");

    /** The scope of a section that declares none, and of a record that carries none. */
    public static final DecisionScope DEFAULT = TASK;

    private final String wire;

    DecisionScope(String wire) {
        this.wire = wire;
    }

    /** The token a manifest and a branch document spell this scope with. */
    public String wire() {
        return wire;
    }

    /**
     * The scope {@code token} names, compared exactly (no case folding).
     *
     * @param token a manifest's or a branch document's {@code scope} value; never null
     * @return the scope, or empty when the token names none
     */
    public static Optional<DecisionScope> fromWire(String token) {
        for (DecisionScope scope : values()) {
            if (scope.wire.equals(token)) {
                return Optional.of(scope);
            }
        }
        return Optional.empty();
    }
}
