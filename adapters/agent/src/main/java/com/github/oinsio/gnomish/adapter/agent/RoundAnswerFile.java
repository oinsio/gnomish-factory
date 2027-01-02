package com.github.oinsio.gnomish.adapter.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.nio.charset.StandardCharsets;

/**
 * The one writer of a round's answer file from the factory's side (design D13 of
 * add-subscription-limit-gate, the single-owner row "The round's answer file, from the factory's
 * side"): an answer document is put at the round's answer path through the environment's own channel,
 * so a box round's snapshot carries it exactly as it carries a file the gnome wrote, and the
 * interrupted-verification resume raises from it the question the live round raised.
 *
 * <p>Two callers, each with a document it already holds: the round's one close in {@code
 * ProgramStageExecutor}, for a completed result whose answer reads as a decision request or a signal, before
 * the round closes verifiable; and an agent round's schema-enforced reply ({@code RoundJudgement}),
 * written before it is read back through the one answer read. A write the environment refuses throws
 * to the caller, which discards the round: a round never closes verifiable without its question or its signal.
 * {@code RoundAnswerOwnerSpec} in {@code :bootstrap} keeps it the only factory-side writer.
 *
 * <p>Implements FR17, NFR-R3 of add-subscription-limit-gate.
 */
public final class RoundAnswerFile {

    private RoundAnswerFile() {}

    /**
     * Puts {@code document} at {@code path} in {@code environment}, as its JSON text in UTF-8.
     *
     * @param environment the open round's materialized environment; never null
     * @param path the round's answer path, as the environment's channel resolves it; never null
     * @param document the answer document; never null
     * @throws RuntimeException whatever the environment's write throws
     */
    public static void put(TaskExecutionEnvironment environment, String path, JsonNode document) {
        environment.putFile(path, document.toString().getBytes(StandardCharsets.UTF_8));
    }
}
