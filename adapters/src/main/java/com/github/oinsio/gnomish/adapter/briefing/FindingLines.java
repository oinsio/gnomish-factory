package com.github.oinsio.gnomish.adapter.briefing;

import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How a briefing prints findings, the one place for both kinds it carries: those of a check the prior
 * attempt failed ({@link #ofCheck}) and those a stage gave with the signal that sent the task here
 * ({@link #ofSignal}, FR12 of add-signal-transitions). They print differently because their readers do.
 * A failed check is met again in the same working copy, where its message is enough. A signal's
 * findings come from another stage, so the place and the details are told too.
 *
 * <p>A finding's text is a program's or an agent's. The caller fences it where its section fences data.
 *
 * <p>Implements FR14 of add-agent-executor; FR12 of add-signal-transitions.
 */
final class FindingLines {

    private FindingLines() {}

    /** The message of each finding on a line of its own under the check's, each line started here. */
    static String ofCheck(List<Finding> findings) {
        var out = new StringBuilder();
        for (Finding finding : findings) {
            out.append("\n    * ").append(finding.message());
        }
        return out.toString();
    }

    /**
     * Each result as a list item, in the order written: the level and the message, then the location and
     * the details when it has them. A text of several lines keeps its later lines indented, so they read
     * as part of the finding. The fingerprint is not printed: it recognises a finding and tells an agent
     * nothing.
     */
    static String ofSignal(List<VerdictAnswer.Result> results) {
        var out = new StringBuilder();
        for (VerdictAnswer.Result result : results) {
            Finding finding = result.finding();
            line(out, "- " + result.level().wire(), finding.message());
            line(out, "  location", finding.location());
            line(out, "  details", finding.details());
        }
        return out.toString();
    }

    private static void line(StringBuilder out, String label, @Nullable String text) {
        if (text != null && !text.isBlank()) {
            out.append(label).append(": ").append(text.replace("\n", "\n    ")).append('\n');
        }
    }
}
