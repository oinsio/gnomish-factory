package com.github.oinsio.gnomish.adapter.git;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The one staging of a working copy for a factory commit (design D22 of add-signal-transitions, as
 * amended): everything git would stage, and the state directory whatever an ignore rule says.
 *
 * <p>{@code git add -A} skips an untracked path an ignore rule covers and says nothing. A round's
 * answer file is new in every round, so a rule over the state directory, whether the project's, the
 * round's own edit or the operator's global one, would keep it out of the round's snapshot, and a
 * resume would read the round as an ordinary pass. Ignore rules therefore never apply under {@link
 * FactoryOwnedPaths#STATE_DIR}; elsewhere they apply as git applies them.
 *
 * <p>{@link #hasLeftovers} and {@link #dropUntracked} have the same reach as {@link #stage}. A leftover
 * the staging would take and the question about leftovers did not see would stay in the worktree of an
 * interrupted round, and the boundary of the round run again would refuse it.
 *
 * <p>A box runs the same steps from {@link #STAGE_SCRIPT} and {@link #LEFTOVERS_SCRIPT}, whose first
 * positional argument is {@link FactoryOwnedPaths#STATE_DIR}.
 *
 * <p>Implements FR5, NFR-R1 of add-signal-transitions.
 */
final class RoundStaging {

    /** {@link #stage} as a POSIX shell command; it succeeds in a working copy with no state directory. */
    static final String STAGE_SCRIPT = "git add -A && { [ ! -d \"$1\" ] || git add -f -- \"$1\"; }";

    /** What {@link #hasLeftovers} reads, as a POSIX shell command: it prints nothing when nothing is left over. */
    static final String LEFTOVERS_SCRIPT = "git status --porcelain; git status --porcelain --ignored -- \"$1\"";

    private final GitRunner runner;
    private final Path worktree;

    /**
     * @param runner the git subprocess runner
     * @param worktree the working copy's root
     */
    RoundStaging(GitRunner runner, Path worktree) {
        this.runner = runner;
        this.worktree = worktree;
    }

    /**
     * A git command that failed.
     *
     * @param command the command, e.g. {@code git add -A}
     * @param result git's answer
     */
    record Refused(String command, GitCommandResult result) {}

    /** Stages the working copy; empty when it is staged whole, otherwise the command that failed. */
    Optional<Refused> stage() {
        Optional<Refused> all = run("add", "-A");
        // A directory git tracks and the disk lacks is staged as deleted by the first command, and the
        //     second would fail on a path that matches nothing.
        if (all.isPresent() || !Files.isDirectory(worktree.resolve(FactoryOwnedPaths.STATE_DIR))) {
            return all;
        }
        return run("add", "-f", "--", FactoryOwnedPaths.STATE_DIR);
    }

    /** Whether the working copy holds a change against {@code HEAD}, one an ignore rule hides under the state directory included. */
    boolean hasLeftovers() {
        return !runner.run(worktree, "status", "--porcelain").stdout().isBlank()
                || !runner.run(worktree, "status", "--porcelain", "--ignored", "--", FactoryOwnedPaths.STATE_DIR)
                        .stdout()
                        .isBlank();
    }

    /**
     * Deletes the untracked files {@link #stage} would add; an ignored file outside the state directory
     * stays. Empty when they are gone, otherwise the command that failed.
     */
    Optional<Refused> dropUntracked() {
        return run("clean", "-fd").or(() -> run("clean", "-fdx", "--", FactoryOwnedPaths.STATE_DIR));
    }

    private Optional<Refused> run(String... args) {
        GitCommandResult result = runner.run(worktree, args);
        return result.exitCode() == 0
                ? Optional.empty()
                : Optional.of(new Refused("git " + String.join(" ", args), result));
    }
}
