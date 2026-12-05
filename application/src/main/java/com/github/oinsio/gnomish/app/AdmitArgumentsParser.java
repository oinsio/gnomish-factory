package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.project.RegisteredClone;
import java.util.List;
import java.util.Map;
import org.springframework.boot.ApplicationArguments;

/**
 * Parses {@code gnomish admit --dir <clone> <task>} into an {@link AdmitArguments}: {@code --dir}
 * (required; resolved by the configuration loader) and the positional task id, which is required
 * too. Mirrors {@link StatusArgumentsParser}: the unknown-option refusal first, then the positional.
 *
 * <p>Implements FR22 of harden-verification-integrity; FR7, FR8, UX2 of fix-operator-blockers (the
 * directory and unknown-option checks, through {@link ArgumentsParsingSupport}).
 */
final class AdmitArgumentsParser {

    private static final String ADMIT_TOKEN = "admit";

    /** Every option {@code admit} accepts (FR8 of fix-operator-blockers). */
    private static final List<String> ACCEPTED = List.of("dir");

    /** UX2 of fix-operator-blockers: {@code --task} is the positional task id mistyped as a flag. */
    private static final Map<String, String> POSITIONAL_HINTS = Map.of("task", "the task id is positional");

    /**
     * Parses the command line.
     *
     * @param args the raw application arguments, including the leading {@code admit} token
     * @param clone the registered clone the configuration loader resolved from {@code --dir}
     * @return the validated flags
     * @throws UsageException if an option is unknown or the task id is missing
     */
    AdmitArguments parse(ApplicationArguments args, RegisteredClone clone) {
        ArgumentsParsingSupport.rejectUnknownOptions(args, ADMIT_TOKEN, ACCEPTED, POSITIONAL_HINTS);
        String task = ArgumentsParsingSupport.firstPositionalAfterSubcommand(args, ADMIT_TOKEN);
        if (task == null) {
            throw new UsageException("the task id is required (e.g. gnomish admit --dir=/path/to/clone <task>)");
        }
        return new AdmitArguments(clone.clonePath(), task);
    }
}
