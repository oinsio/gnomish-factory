package com.github.oinsio.gnomish.gittransfer;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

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
 * own-git-invocation-policy). It sends one full object id to each ref, named in full ({@code
 * <tip id>:refs/heads/<b>}), so the two values are those of one reading, whatever moves the clone's
 * refs before git sends them (design D3 of fix-torn-pair-read), and nothing rides on git's refspec
 * inference or on {@code push.default}. It does not force, so
 * a register or a branch that is not a fast-forward is a refused push and {@code --atomic} moves
 * neither ref. It neither follows tags nor recurses into submodules, whatever the operator's {@code
 * push.followTags} or {@code submodule.recurse} say, and {@code --end-of-options} precedes the
 * remote. The environment is origin's fetch environment ({@link TransferSource.Origin}): inherited
 * per-process configuration stripped, the protocol allowlist set, the operator's configuration kept
 * — it is how the operator authenticates.
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR4 of own-git-invocation-policy; FR21 of
 * harden-verification-integrity; FR4, NFR-S1 of fix-torn-pair-read.
 */
public final class GitPush {

    private static final String HEADS = "refs/heads/";

    /** One full object id: 40 (SHA-1) or 64 (SHA-256) lowercase hexadecimal characters. */
    private static final Pattern OBJECT_ID = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");

    /** The id git writes for "no object". It has the shape of an id and names nothing to push. */
    private static final Pattern NO_OBJECT = Pattern.compile("0+");

    private GitPush() {}

    /**
     * The branch half of a closing push: the id stands beside the ref that receives it, so the ids
     * of the two halves cannot change places inside one argument list.
     *
     * @param name the task branch name, e.g. {@code gnomish/T-1}; never blank
     * @param tipId the full object id origin's branch receives
     */
    public record Branch(String name, String tipId) {

        public Branch {
            requireObjectId(HEADS + requireBranch(name), tipId);
        }
    }

    /**
     * The register half of a closing push.
     *
     * @param ref the task's register
     * @param closingId the full object id of the closing commit origin's register receives
     */
    public record Register(RegisterRef ref, String closingId) {

        public Register {
            requireObjectId(ref.name(), closingId);
        }
    }

    /**
     * The closing push of one reading of the pair, atomically: origin's branch receives the tip id
     * and origin's register receives the closing commit's id.
     *
     * @param branch the task branch and the tip id read for it
     * @param register the task's register and the id read for it
     * @return the transfer value
     */
    public static GitTransfer closing(Branch branch, Register register) {
        List<String> argv = start();
        argv.add(new Refspec(branch.tipId() + ":" + HEADS + branch.name()).value());
        argv.add(new Refspec(register.closingId() + ":" + register.ref().name()).value());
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

    private static String requireBranch(String branch) {
        if (branch.isBlank() || branch.contains(":")) {
            throw new IllegalArgumentException("a pushed branch is one non-blank name with no ':': " + branch);
        }
        return branch;
    }

    /**
     * Refuses a value that is not one full object id. An empty source would delete origin's ref. The
     * message does not repeat the value, because the value was read from git's output.
     */
    private static void requireObjectId(String ref, String id) {
        if (!OBJECT_ID.matcher(id).matches() || NO_OBJECT.matcher(id).matches()) {
            throw new IllegalArgumentException("a push sends one full object id to " + ref);
        }
    }
}
