package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.run.BoxScope;
import com.github.oinsio.gnomish.app.port.run.BoxSelection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.ApplicationArguments;

/**
 * Parses {@code gnomish boxes} and {@code gnomish boxes rm} into {@link BoxesArguments} (design D21
 * of model-task-run-aggregate). The listing takes {@code --task}, {@code --project}, {@code
 * --older-than} and {@code --json}, and with no scope lists the whole host. The removal takes those,
 * {@code --all}, {@code --include-running} and {@code --dry-run}, and needs exactly one scope, which
 * {@link BoxScope#of} decides. An unknown option, an unknown verb, no scope and two scopes that do
 * not narrow each other are usage errors, raised before the runtime is asked anything.
 *
 * <p>Implements FR18, FR19, FR22, UX5 of model-task-run-aggregate.
 */
final class BoxesArgumentsParser {

    private static final String TOKEN = "boxes";
    private static final String REMOVE = "rm";
    private static final String TASK = "task";
    private static final String PROJECT = "project";
    private static final String ALL = "all";
    private static final String OLDER_THAN = "older-than";
    private static final String INCLUDE_RUNNING = "include-running";
    private static final String DRY_RUN = "dry-run";
    private static final String JSON = "json";

    private static final List<String> LIST_ACCEPTED = List.of(TASK, PROJECT, OLDER_THAN, JSON);
    private static final List<String> REMOVE_ACCEPTED =
            List.of(TASK, PROJECT, ALL, OLDER_THAN, INCLUDE_RUNNING, DRY_RUN, JSON);

    /** An age: a whole number and a unit, seconds, minutes, hours or days. */
    private static final Pattern AGE = Pattern.compile("(\\d{1,9})([smhd])");

    /**
     * @param args the raw application arguments, including the leading {@code boxes} token
     * @return the validated command line
     * @throws UsageException for an unknown verb or option, a malformed age, no scope or two scopes
     */
    BoxesArguments parse(ApplicationArguments args) {
        boolean remove = verb(args);
        ArgumentsParsingSupport.rejectUnknownOptions(
                args, remove ? TOKEN + " " + REMOVE : TOKEN, remove ? REMOVE_ACCEPTED : LIST_ACCEPTED, Map.of());
        String task = ArgumentsParsingSupport.singleValue(args, TASK);
        String project = ArgumentsParsingSupport.singleValue(args, PROJECT);
        Duration olderThan = age(ArgumentsParsingSupport.singleValue(args, OLDER_THAN));
        boolean json = SwitchFlag.isOn(args, JSON);
        if (!remove) {
            BoxScope scope =
                    task == null && project == null ? BoxScope.of(null, null, true) : scope(task, project, false);
            return new BoxesArguments(false, new BoxSelection(scope, olderThan, false), false, json);
        }
        BoxScope scope = scope(task, project, SwitchFlag.isOn(args, ALL));
        return new BoxesArguments(
                true,
                new BoxSelection(scope, olderThan, SwitchFlag.isOn(args, INCLUDE_RUNNING)),
                SwitchFlag.isOn(args, DRY_RUN),
                json);
    }

    /** Whether the verb is {@code rm}; no verb is the listing, and any other is a usage error. */
    private static boolean verb(ApplicationArguments args) {
        List<String> positionals = ArgumentsParsingSupport.allPositionalsAfterSubcommand(args, TOKEN);
        if (positionals.isEmpty()) {
            return false;
        }
        if (positionals.size() == 1 && REMOVE.equals(positionals.getFirst())) {
            return true;
        }
        throw new UsageException("'" + String.join(" ", positionals) + "' is not a form of 'gnomish boxes':"
                + " accepted forms are 'gnomish boxes' and 'gnomish boxes rm'");
    }

    private static BoxScope scope(@Nullable String task, @Nullable String project, boolean all) {
        try {
            return BoxScope.of(task, project, all);
        } catch (IllegalArgumentException e) {
            throw new UsageException(e.getMessage() + " (e.g. gnomish boxes rm --project=<id>)");
        }
    }

    private static @Nullable Duration age(@Nullable String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = AGE.matcher(value);
        if (!matcher.matches()) {
            throw new UsageException(
                    "--older-than takes a whole number and a unit, s, m, h or d (e.g. --older-than=7d), got '" + value
                            + "'");
        }
        long amount = Long.parseLong(matcher.group(1));
        return switch (matcher.group(2)) {
            case "s" -> Duration.ofSeconds(amount);
            case "m" -> Duration.ofMinutes(amount);
            case "h" -> Duration.ofHours(amount);
            default -> Duration.ofDays(amount);
        };
    }
}
