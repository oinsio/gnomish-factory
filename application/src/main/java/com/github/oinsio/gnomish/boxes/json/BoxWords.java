package com.github.oinsio.gnomish.boxes.json;

import com.github.oinsio.gnomish.app.port.run.BoxCondition;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result;
import java.util.Arrays;
import java.util.Optional;

/**
 * The words the two box contracts spell a condition and a removal's result in (design D21 of
 * model-task-run-aggregate): {@code running}, {@code stopped} and {@code remnant}; {@code removed},
 * {@code wouldRemove}, {@code skippedRunning} and {@code left}. The one table of each, read both ways,
 * so the inventory's listing, its JSON documents and a script reading them spell a value alike.
 *
 * <p>Implements FR18, FR22 of model-task-run-aggregate.
 */
public final class BoxWords {

    private BoxWords() {}

    /** The word of {@code condition}. */
    public static String word(BoxCondition condition) {
        return switch (condition) {
            case RUNNING -> "running";
            case STOPPED -> "stopped";
            case REMNANT -> "remnant";
        };
    }

    /** The word of {@code result}. */
    public static String word(Result result) {
        return switch (result) {
            case REMOVED -> "removed";
            case WOULD_REMOVE -> "wouldRemove";
            case SKIPPED_RUNNING -> "skippedRunning";
            case LEFT -> "left";
        };
    }

    /** The condition {@code word} spells, or empty for a word no condition has (a later version's). */
    public static Optional<BoxCondition> condition(String word) {
        return Arrays.stream(BoxCondition.values())
                .filter(c -> word(c).equals(word))
                .findFirst();
    }

    /** The result {@code word} spells, or empty for a word no result has (a later version's). */
    public static Optional<Result> result(String word) {
        return Arrays.stream(Result.values()).filter(r -> word(r).equals(word)).findFirst();
    }
}
