package com.github.oinsio.gnomish.adapter.git

import java.nio.file.Path

/**
 * The git commands an operator-facing line prints, read back out of the line's own text and run as
 * the operator would run them. A spec that retyped the command would prove its own copy and not the
 * line. Each command stands in its own pair of brackets, as every such line prints it.
 *
 * <p>Supports FR10 of fix-torn-pair-read (design D9).
 */
final class PrintedGitCommands {

    private PrintedGitCommands() {}

    /** The git commands {@code text} prints, in the text's order. */
    static List<String> of(String text) {
        (text =~ /\((git [^)]*)\)/).collect { it[1] as String }
    }

    /** Runs {@code command}, one of {@link #of}, in {@code clone}; the caller asserts the result. */
    static GitCommandResult run(Path clone, String command) {
        def words = command.split(' ').toList()
        assert words.first() == 'git'
        new GitProcessRunner().run(clone, *words.drop(1))
    }
}
