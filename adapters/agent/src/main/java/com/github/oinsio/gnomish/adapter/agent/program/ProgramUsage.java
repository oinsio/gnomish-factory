package com.github.oinsio.gnomish.adapter.agent.program;

import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.ModelUsage;
import com.github.oinsio.gnomish.domain.engine.TokenUsage;
import com.github.oinsio.gnomish.domain.engine.ToolUsage;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.domain.engine.UsageProvenance;
import com.github.oinsio.gnomish.executorcontract.Usage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A contract result's usage as the engine records it (FR15, FR22, NFR-O1 of
 * define-executor-contract): the executor's own provenance word — a program that reports usage of
 * no model is {@code REPORTED} with an empty map, never {@code ABSENT} — each model's four token
 * counts with the cost beside them as reported (absent stays absent, never a zero), the wall time,
 * and each tool's call count and total time. An {@code ABSENT} usage carries no model, whatever the
 * file listed beside the word. Pure.
 *
 * <p>A request issued more than once is recorded as one usage: each try's usage mapped alike, then
 * summed by the usage fold's owner ({@link UsageFold#sameRequest}), oldest try first, so this class
 * holds no arithmetic of its own (design D14 of add-decision-arbiter, as amended 2026-12-07).
 *
 * <p>Implements FR15, FR22, NFR-O1 of define-executor-contract; FR12 of add-decision-arbiter.
 */
final class ProgramUsage {

    private ProgramUsage() {}

    /**
     * The engine's usage carrier of one request: {@code usage}, the last try's, summed after the
     * earlier tries' through {@link UsageFold#sameRequest}.
     *
     * @param usage the last try's contract usage; never null
     * @param earlierUsage the earlier tries' contract usage, oldest first; empty for a request issued
     *     once; never null
     * @return the carrier; never null
     */
    static ExecutorUsage toEngine(Usage usage, List<Usage> earlierUsage) {
        var tries = new ArrayList<Usage>(earlierUsage);
        tries.add(usage);
        ExecutorUsage sum = mapped(tries.getFirst());
        for (Usage next : tries.subList(1, tries.size())) {
            sum = UsageFold.sameRequest(sum, mapped(next));
        }
        return sum;
    }

    private static ExecutorUsage mapped(Usage usage) {
        UsageProvenance provenance =
                switch (usage.provenance()) {
                    case REPORTED -> UsageProvenance.REPORTED;
                    case ABSENT -> UsageProvenance.ABSENT;
                };
        Map<String, ModelUsage> byModel = new LinkedHashMap<>();
        if (provenance == UsageProvenance.REPORTED) {
            usage.models()
                    .forEach((model, counts) -> byModel.put(
                            model,
                            new ModelUsage(
                                    new TokenUsage(
                                            counts.input(),
                                            counts.output(),
                                            counts.cacheCreation(),
                                            counts.cacheRead()),
                                    counts.costUsd())));
        }
        List<ToolUsage> tools = new ArrayList<>();
        for (var tool : usage.tools()) {
            long millis = tool.totalMillis() == null ? 0 : tool.totalMillis();
            tools.add(new ToolUsage(
                    tool.name(),
                    Math.toIntExact(Math.min(tool.calls(), Integer.MAX_VALUE)),
                    Duration.ofMillis(millis)));
        }
        Duration wall = usage.wallMillis() == null ? null : Duration.ofMillis(usage.wallMillis());
        return new ExecutorUsage(wall, tools, byModel, provenance);
    }
}
