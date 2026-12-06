package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.util.function.BiFunction

/**
 * The request boxes of a {@link SandboxCheckEnvironmentSource} built in a spec: one function for
 * both roles, where the role a request is built under is not the spec's subject, or none at all.
 */
final class RequestBoxesFixture {

    private RequestBoxesFixture() {}

    /** A {@code program} and a {@code judge} request both build their box with {@code boxes}. */
    static SandboxCheckEnvironmentSource.RequestBoxes both(BiFunction<String, List<String>, TaskExecutionEnvironment> boxes) {
        new SandboxCheckEnvironmentSource.RequestBoxes(boxes, boxes)
    }

    /** No request box is expected: asking for one fails the spec. */
    static SandboxCheckEnvironmentSource.RequestBoxes none() {
        both({ String commit, List<String> grant ->
            throw new IllegalStateException('no request box expected')
        } as BiFunction<String, List<String>, TaskExecutionEnvironment>)
    }
}
