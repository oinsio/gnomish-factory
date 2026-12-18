package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one walk of a task's {@code state.json} history (design D20 of model-task-run-aggregate,
 * "What a kept guard is merged against"): the commits of a revision range on its
 * <em>first-parent line</em> that touch {@code .gnomish-task/state.json}, oldest first — {@code git
 * log --first-parent --reverse <range> -- state.json} — and the state file at each. Extracted from
 * {@link UsageHistoryWalker}, its first consumer, when the identities a kept guard is merged
 * against became its second ({@link TaskStateHistory#of}); one walk with two consumers, no pair
 * ({@code manual-sync-pairs.md}, preference 1).
 *
 * <p>The walk answers what it found and logs nothing of its own: each consumer says in its own
 * words what a listing that failed or an unreadable commit costs it — the usage report becomes
 * empty or skips a row, the merge of a kept guard falls back to the identities the tip records.
 *
 * <p>Implements FR14 of add-git-workflow; FR16 of harden-task-branch-contract; FR17 of
 * model-task-run-aggregate.
 */
@UntrustedParser
final class TaskStateWalk {

    private static final Logger log = LoggerFactory.getLogger(TaskStateWalk.class);

    private static final String STATE_JSON_PATH = EnvelopePaths.STATE_JSON_PATH;

    private final GitRunner runner;

    TaskStateWalk(GitRunner runner) {
        this.runner = runner;
    }

    /** What the listing of a range answered. */
    sealed interface Listing {

        /** The state-touching commits of the range, oldest first. */
        record Listed(List<String> commits) implements Listing {}

        /** {@code git log} exited non-zero: no commit list. */
        record Failed(int exitCode, UntrustedText stderr) implements Listing {}
    }

    /** What one commit's {@code state.json} read answered. */
    sealed interface StateAt {

        /** The commit carries a readable state file. */
        record Present(StateJsonDto state) implements StateAt {}

        /** The commit carries none: the cleanup commit (FR15 of add-git-workflow) reads this way. */
        record Absent() implements StateAt {}

        /** The commit carries a state file that cannot be read (FR16 of harden-task-branch-contract). */
        record Unreadable(RuntimeException failure) implements StateAt {}
    }

    /**
     * Every commit of {@code range} on its first-parent line that touches {@code state.json}, oldest
     * first ({@code --reverse}). The final {@code Completed} cleanup commit appears here (git log
     * reports deletions of a pathspec too), and {@link #stateAt} answers {@link StateAt.Absent} for
     * it.
     */
    Listing commits(Path cloneDir, String range) {
        // GitReadGate.answered: an interrupted `git log` would otherwise hand back a prefix of the
        // commit list — a history silently missing its newest rounds.
        GitCommandResult listed = GitReadGate.answered(
                range,
                "log",
                runner.run(
                        cloneDir, "log", "--first-parent", "--reverse", "--format=%H", range, "--", STATE_JSON_PATH));
        if (listed.exitCode() != 0) {
            return new Listing.Failed(listed.exitCode(), listed.stderr());
        }
        // @UntrustedParser warrant (design D11): --format=%H prints object ids,
        //     one per line, and each is used only as a revision argument to the reads below.
        return new Listing.Listed(listed.stdout()
                .forParsing()
                .lines()
                .filter(TaskStateWalk::isNonBlank)
                .toList());
    }

    /**
     * {@code @DoNotMutate}, provably equivalent: a blank "commit hash" that slipped past this filter
     * fails {@link #stateAt}'s {@code git show} and contributes no state either way
     * ({@code UsageHistoryWalkerEdgeCasesSpec}'s blank-line feature documents it).
     */
    @DoNotMutate
    private static boolean isNonBlank(String line) {
        return !line.isBlank();
    }

    /** Reads {@code state.json} at {@code commit}. */
    StateAt stateAt(Path cloneDir, String commit) {
        // GitReadGate.answered: an interrupted `git show` would otherwise read as the absent-state
        // case, silently dropping this commit's rounds.
        GitCommandResult show =
                GitReadGate.answered(commit, "show", runner.run(cloneDir, "show", commit + ":" + STATE_JSON_PATH));
        if (show.exitCode() != 0) {
            return new StateAt.Absent();
        }
        try {
            return new StateAt.Present(StateJsonMapper.readDto(show.stdout()));
        } catch (RuntimeException failure) {
            return new StateAt.Unreadable(failure);
        }
    }

    /**
     * The readable state files of the task's own history ({@link TaskHistory#revisions()}: the
     * first-parent line from its base commit to its registered commit), oldest first; empty when no
     * register names a commit of the task or the history cannot be listed. A commit whose state file
     * cannot be read contributes nothing, and a later commit that still lists its rounds still
     * reports them.
     *
     * @throws BranchStateFileMissingException when the register's envelope revision carries no
     *     envelope to read the base from
     * @throws com.github.oinsio.gnomish.adapter.git.state.MalformedStateFileException when that
     *     envelope cannot be read
     */
    static Optional<List<StateJsonDto>> statesOfTask(GitRunner runner, Path cloneDir, String taskId) {
        Optional<RegisteredCommit> registered = new FactoryRegisterRead(runner).registered(cloneDir, taskId);
        if (registered.isEmpty()) {
            // throwable-not-subject: the absence is the classification; nothing was thrown.
            log.debug("no factory register names a commit of task {}, so it has no history to walk", taskId);
            return Optional.empty();
        }
        String range = TaskHistory.of(runner, cloneDir, registered.get()).revisions();
        var walk = new TaskStateWalk(runner);
        return switch (walk.commits(cloneDir, range)) {
            case Listing.Failed(int exitCode, UntrustedText stderr) -> {
                // throwable-not-subject: git reported a status, not a thrown fault.
                log.debug(
                        "could not list the state-touching commits of {} (git exited {}): {}",
                        range,
                        exitCode,
                        stderr.forLog());
                yield Optional.empty();
            }
            case Listing.Listed(List<String> commits) -> Optional.of(readable(walk, cloneDir, commits));
        };
    }

    private static List<StateJsonDto> readable(TaskStateWalk walk, Path cloneDir, List<String> commits) {
        List<StateJsonDto> states = new ArrayList<>();
        for (String commit : commits) {
            switch (walk.stateAt(cloneDir, commit)) {
                case StateAt.Present(StateJsonDto state) -> states.add(state);
                case StateAt.Absent() -> {
                    // The cleanup commit deletes state.json: nothing to read, nothing lost.
                }
                case StateAt.Unreadable(RuntimeException failure) ->
                    log.debug(
                            "skipping commit {} of the task's history: its {} could not be read",
                            commit,
                            STATE_JSON_PATH,
                            failure);
            }
        }
        return states;
    }
}
