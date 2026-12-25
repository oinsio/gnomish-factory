package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.run.BoxSelection;
import java.util.Objects;

/**
 * The validated command line of {@code gnomish boxes} and {@code gnomish boxes rm} (design D21 of
 * model-task-run-aggregate): a listing or a removal, the one selection both act on, and whether the
 * removal is a dry run and the answer a JSON document. It holds no directory: the command works in
 * no project.
 *
 * <p>Implements FR18, FR19, FR22 of model-task-run-aggregate.
 *
 * @param remove whether the command is {@code boxes rm}; a listing otherwise
 * @param selection the scope, the age and the inclusion of running boxes; never null
 * @param dryRun whether a removal only reports what it would remove; always false for a listing
 * @param json whether the answer is the JSON document
 */
record BoxesArguments(boolean remove, BoxSelection selection, boolean dryRun, boolean json) {

    BoxesArguments {
        Objects.requireNonNull(selection, "selection");
    }
}
