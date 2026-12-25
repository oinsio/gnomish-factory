package com.github.oinsio.gnomish.adapter.git.state;

/**
 * A refusal of a {@code .gnomish-task/} state file that can say what is wrong without naming the
 * file. Every such refusal's own message still starts with the file name, for a log; {@link
 * com.github.oinsio.gnomish.adapter.git.BranchTipFactsReader} folds the {@link #detail() detail}
 * alone into an unreadable-envelope fact, because the branch shape classifier is the one place that
 * names the file in a diagnosis (UX2 of model-task-run-aggregate).
 *
 * <p>Implemented by {@link MalformedStateFileException}, a content rule the bound document breaks,
 * and {@link UnparsedStateFileException}, a document that does not parse or does not bind.
 *
 * <p>Implements UX2 of model-task-run-aggregate.
 */
public interface StateFileFault {

    /**
     * What is wrong with the file, without its name, and without any byte of the document beyond
     * the sanitized value a rule names.
     *
     * @return the fault the refusal was built with; never null
     */
    String detail();
}
