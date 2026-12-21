package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result;
import com.github.oinsio.gnomish.app.port.run.InventoriedBox;
import com.github.oinsio.gnomish.boxes.json.BoxWords;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Renders the box inventory and a removal's report for the operator (design D21 of
 * model-task-run-aggregate): one row per box, with its project identity, task key, mode, role,
 * condition, age and the objects that exist, and for a removal what became of each box and the
 * objects it left. A value the runtime did not give is a dash. A selection that matched no box says
 * so.
 *
 * <p>Implements FR18, FR19, FR21, UX5 of model-task-run-aggregate.
 */
final class BoxesTextRenderer {

    private static final String NONE = "-";
    private static final List<String> HEADER =
            List.of("PROJECT", "TASK", "MODE", "ROLE", "CONDITION", "AGE", "OBJECTS");

    /** The listing: a header and one row per box, or one line when no box is selected. */
    String inventory(List<InventoriedBox> boxes) {
        if (boxes.isEmpty()) {
            return "no box of the factory matches on this host";
        }
        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADER);
        boxes.forEach(box -> rows.add(row(box)));
        return table(rows);
    }

    /** A removal's report, or its dry run's: one line per box, then the count of each result. */
    String report(BoxRemovalReport report, boolean dryRun) {
        if (report.entries().isEmpty()) {
            return "no box of the factory matches on this host; nothing was removed";
        }
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("RESULT", "PROJECT", "TASK", "ROLE", "OBJECTS"));
        for (BoxRemovalReport.Entry entry : report.entries()) {
            InventoriedBox box = entry.box();
            rows.add(List.of(
                    phrase(entry.result()),
                    orDash(box.projectId()),
                    orDash(box.taskKey()),
                    box.role(),
                    entry.result() == Result.LEFT
                            ? "left: " + String.join(",", entry.left())
                            : String.join(",", box.objects())));
        }
        Map<Result, Long> counts = report.entries().stream()
                .collect(Collectors.groupingBy(BoxRemovalReport.Entry::result, Collectors.counting()));
        List<String> summary = new ArrayList<>();
        for (Result result : Result.values()) {
            Long count = counts.get(result);
            if (count != null) {
                summary.add(count + " " + phrase(result));
            }
        }
        return table(rows)
                + ConsoleIO.LINE_END
                + (dryRun ? "dry run, nothing was removed: " : "")
                + String.join(", ", summary);
    }

    private static List<String> row(InventoriedBox box) {
        return List.of(
                orDash(box.projectId()),
                orDash(box.taskKey()),
                orDash(box.mode()),
                box.role(),
                BoxWords.word(box.condition()),
                age(box.age()),
                String.join(",", box.objects()));
    }

    private static String phrase(Result result) {
        return switch (result) {
            case REMOVED -> "removed";
            case WOULD_REMOVE -> "would remove";
            case SKIPPED_RUNNING -> "skipped, running";
            case LEFT -> "left objects";
        };
    }

    /** An age in its two largest units: {@code 3d 4h}, {@code 5h 2m}, {@code 7m 3s}, {@code 9s}. */
    static String age(@Nullable Duration age) {
        if (age == null) {
            return NONE;
        }
        long days = age.toDays();
        if (days > 0) {
            return days + "d " + age.toHoursPart() + "h";
        }
        long hours = age.toHours();
        if (hours > 0) {
            return hours + "h " + age.toMinutesPart() + "m";
        }
        long minutes = age.toMinutes();
        return minutes > 0 ? minutes + "m " + age.toSecondsPart() + "s" : age.toSeconds() + "s";
    }

    private static String orDash(@Nullable String value) {
        return value == null || value.isEmpty() ? NONE : value;
    }

    /** Left-aligned columns two spaces apart; the last column is not padded. */
    private static String table(List<List<String>> rows) {
        int columns = rows.getFirst().size();
        int[] widths = new int[columns];
        for (List<String> row : rows) {
            for (int i = 0; i < columns; i++) {
                widths[i] = Math.max(widths[i], row.get(i).length());
            }
        }
        Function<List<String>, String> line = row -> {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < columns - 1; i++) {
                text.append(row.get(i)).append(" ".repeat(widths[i] - row.get(i).length() + 2));
            }
            return text.append(row.get(columns - 1)).toString();
        };
        return rows.stream().map(line).collect(Collectors.joining(ConsoleIO.LINE_END));
    }
}
