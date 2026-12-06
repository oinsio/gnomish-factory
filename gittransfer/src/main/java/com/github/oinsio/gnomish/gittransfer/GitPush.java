package com.github.oinsio.gnomish.gittransfer;

import java.util.ArrayList;
import java.util.List;

/**
 * The factory's one push to {@code origin}, as a {@link GitTransfer} value — the only construction
 * site of a push argv in the factory (design D13 of tighten-spec-contract): {@link #closing}, the
 * task branch and the task's {@link RegisterRef} in one {@code git push --atomic}, so origin's branch
 * and register land together or not at all. One durable step, no window between them
 * (crash-consistency item 9). Every push of a task is this value (design D25 of
 * harden-verification-integrity): every factory closing commit — STARTED, a round's state commit, an
 * outcome, an approval, a decision, a salvage, the cleanup — every catch-up of one, and every
 * mid-round push, which sends the register at the closing commit it already names: a no-op for that
 * ref at origin when the last closing push landed, the missing half when it did not. There is no
 * branch-only form, so no push can leave origin's register behind a closing commit origin's branch
 * contains.
 *
 * <p>It opens with the factory's invocation policy ({@link GitInvocation#configPairs()}), so a
 * clone's {@code core.hooksPath} runs no {@code pre-push} hook (FR4, design D2 of
 * own-git-invocation-policy). It names each ref in full on both sides of its refspec ({@code refs/heads/<b>:refs/heads/<b>}),
 * so nothing rides on git's refspec inference or on {@code push.default}; it does not force, so
 * a register or a branch that is not a fast-forward is a refused push and {@code --atomic} moves
 * neither ref. It neither follows tags nor recurses into submodules, whatever the operator's {@code
 * push.followTags} or {@code submodule.recurse} say, and {@code --end-of-options} precedes the
 * remote. The environment is origin's fetch environment ({@link TransferSource.Origin}): inherited
 * per-process configuration stripped, the protocol allowlist set, the operator's configuration kept
 * — it is how the operator authenticates.
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR4 of own-git-invocation-policy; FR21 of
 * harden-verification-integrity.
 */
public final class GitPush {

    private GitPush() {}

    /**
     * The closing push of {@code branch} together with {@code register}, atomically. Each ref is
     * pushed from the clone's own ref of the same name, so origin receives exactly what the clone
     * records.
     *
     * @param branch the task branch name, e.g. {@code gnomish/T-1}; never blank
     * @param register the task's register; never null
     * @return the transfer value
     */
    public static GitTransfer closing(String branch, RegisterRef register) {
        List<String> argv = start();
        argv.add(same("refs/heads/" + requireBranch(branch)));
        argv.add(same(register.name()));
        return new GitTransfer(argv, GitTransfer.environment(TransferSource.ORIGIN));
    }

    /** The invocation policy's pairs, then the subcommand and its flags. */
    private static List<String> start() {
        List<String> argv = new ArrayList<>(GitInvocation.configPairs());
        argv.add("push");
        argv.add("--atomic");
        argv.add("--no-follow-tags");
        argv.add("--no-recurse-submodules");
        argv.add(GitTransfer.END_OF_OPTIONS);
        argv.add("origin");
        return argv;
    }

    /** {@code ref:ref}, through the refspec value, which refuses an empty or option-like one. */
    private static String same(String ref) {
        return new Refspec(ref + ":" + ref).value();
    }

    private static String requireBranch(String branch) {
        if (branch.isBlank() || branch.contains(":")) {
            throw new IllegalArgumentException("a pushed branch is one non-blank name with no ':': " + branch);
        }
        return branch;
    }
}
