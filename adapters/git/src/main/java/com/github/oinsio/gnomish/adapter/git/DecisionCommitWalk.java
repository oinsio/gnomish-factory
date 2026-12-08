package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.MalformedStateFileException;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.port.git.RecordedDecision;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The one reader of a decision commit (design D9, D12 step 5 of add-decision-arbiter): the last
 * decision a task's registered commit records, its number, and the commit that appended it. The
 * decisions are read at the register's envelope revision through the one task base read ({@link
 * TaskBase}); the commit is found on the task's own first-parent history, {@code <baseCommit>..<register>},
 * among the commits that touch {@code task.json}, newest first: the decision list only grows, so the
 * oldest commit before the first one that records fewer than {@code n} decisions is the one that
 * appended record {@code n}. A commit whose tree carries no {@code task.json} — the {@code Completed}
 * cleanup commit — records none, so a delivered branch has no decision commit to name: such a branch
 * owes no note and is never asked.
 *
 * <p>The live consult reads it right after its decision commit, and the pickup of an {@code Answered}
 * tip reads it again: both name the same commit through this one parse, never through a second route
 * such as the tip of the moment, which a salvage, an admission or a pending commit may have moved
 * ({@code crash-consistency.md} items 13, 14).
 *
 * <p>Implements FR8, NFR-R1 of add-decision-arbiter.
 */
@UntrustedParser
final class DecisionCommitWalk {

    private static final String TASK_JSON_PATH = EnvelopePaths.TASK_JSON_PATH;

    private final GitRunner runner;

    /** @param runner the git subprocess seam; never null */
    DecisionCommitWalk(GitRunner runner) {
        this.runner = runner;
    }

    /**
     * Reads the last decision {@code taskId} records, with its number and its decision commit.
     *
     * @param repo the factory clone, or a worktree of it; the ref store is shared
     * @param taskId the tracker's original taskId, naming the register
     * @return the decision, or empty when the task has no register or records no decision
     * @throws MalformedStateFileException when the history holds no commit that records the decision
     */
    Optional<RecordedDecision> last(Path repo, String taskId) {
        Optional<RegisteredCommit> registered = new FactoryRegisterRead(runner).registered(repo, taskId);
        if (registered.isEmpty()) {
            return Optional.empty();
        }
        TaskBase base = TaskBase.read(runner, repo, registered.get());
        List<Decision> decisions = base.decisions();
        if (decisions.isEmpty()) {
            return Optional.empty();
        }
        int number = decisions.size();
        String range = base.commit() + ".." + registered.get().id();
        return Optional.of(new RecordedDecision(decisions.getLast(), number, appending(repo, range, number)));
    }

    /** The commit of {@code range} that appended record {@code number}. */
    private String appending(Path repo, String range, int number) {
        String found = null;
        for (String commit : taskTouchingCommits(repo, range)) {
            if (decisionsAt(repo, commit) < number) {
                break;
            }
            found = commit;
        }
        if (found == null) {
            throw new MalformedStateFileException(
                    EnvelopePaths.TASK_FILE, "no commit of " + range + " records decision #" + number);
        }
        return found;
    }

    private List<String> taskTouchingCommits(Path repo, String range) {
        GitCommandResult log = GitReadGate.answered(
                range, "log", runner.run(repo, "log", "--first-parent", "--format=%H", range, "--", TASK_JSON_PATH));
        if (log.exitCode() != 0) {
            throw new MalformedStateFileException(
                    EnvelopePaths.TASK_FILE,
                    "the commits of " + range + " could not be listed (git exited " + log.exitCode() + ")");
        }
        // @UntrustedParser warrant (design D11 of type-untrusted-text): --format=%H prints object ids,
        //     one per line, and each is used only as a revision argument to the read below.
        return log.stdout().forParsing().lines().toList();
    }

    /**
     * How many decisions {@code task.json} records at {@code commit}; none where the commit carries no
     * {@code task.json} — the {@code Completed} cleanup commit, which ends the walk: a delivered branch
     * owes no advisory note.
     */
    private int decisionsAt(Path repo, String commit) {
        GitCommandResult show =
                GitReadGate.answered(commit, "show", runner.run(repo, "show", commit + ":" + TASK_JSON_PATH));
        if (show.exitCode() != 0) {
            return 0;
        }
        return TaskJsonMapper.readDto(show.stdout()).decisions().size();
    }
}
