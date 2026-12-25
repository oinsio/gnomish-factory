package com.github.oinsio.gnomish.adapter.git;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * One {@code git update-ref --stdin} transaction as a value: the refs it moves, each to its new
 * commit, the first under a compare-and-swap against the tip it was read at (design D13 of
 * tighten-spec-contract, amended 2026-10-13). {@code prepare} locks every ref and checks every
 * precondition before {@code commit} writes any, so the refs land together or none does — the
 * transaction is one durable step, with no kill window between its refs.
 *
 * <p>Built by {@link FactoryRegister} alone, the one owner of a task branch's and its register's
 * moves in the factory clone; run by the git runner's typed entry, {@link GitRunner#run(java.nio.file.Path,
 * RefTransaction)}, which hands {@link #script()} to the process's standard input.
 *
 * <p>A transaction may also verify refs it does not move ({@link Verification}, design D4 of
 * fix-torn-pair-read). The verifications are a list of their own, because a verification has no new
 * commit to carry. A transaction of verifications alone is refused: it writes nothing, so it would
 * be a read of the refs, and the pair has one reader, {@link FactoryRegisterRead}.
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR5 of fix-torn-pair-read.
 *
 * @param updates the ref moves, in order; never empty
 * @param verifications the refs that must hold still for the moves to land, in order; may be empty
 */
record RefTransaction(List<Update> updates, List<Verification> verifications) {

    /** The argv of every transaction: the script travels on standard input, never in argv. */
    static final List<String> ARGV = List.of("update-ref", "--stdin");

    /** One full ref name: under {@code refs/}, with no space, control character or DEL in it. */
    private static final Pattern FULL_REF = Pattern.compile("refs/[^\\x00-\\x20\\x7f]+");

    /**
     * One ref move.
     *
     * @param ref the full ref name
     * @param newCommit the commit the ref names afterwards; all zeros deletes the ref
     * @param expectedTip the commit the ref must name now, or {@code null} for no precondition
     */
    record Update(String ref, String newCommit, @Nullable String expectedTip) {

        /**
         * Refuses any value that is not one full ref name or one full object id: the script is
         * line-oriented and space-separated, so a value carrying a separator would write a command
         * of its own. The values are not quoted in the message — they may be git's output.
         */
        Update {
            requireFullRef(ref, "update");
            requireObjectId(newCommit, "new commit", "update");
            if (expectedTip != null) {
                requireObjectId(expectedTip, "expected tip", "update");
            }
        }

        /** Deletes {@code ref} if it still names {@code expectedTip}: update-ref reads an all-zero new value as a deletion. */
        static Update deletion(String ref, String expectedTip) {
            return new Update(ref, zeroId(expectedTip), expectedTip);
        }
    }

    /**
     * One ref the transaction requires to stand as named and does not move. A ref is verified to
     * name a commit or to be absent, and each has its own type, so no caller writes an all-zero id.
     * Values are refused as in {@link Update}, for the same reason.
     */
    sealed interface Verification {

        /** The full ref name. */
        String ref();

        /** The id git's {@code verify} compares the ref with; all zeros mean that it must be absent. */
        String expectedId();

        /**
         * The ref must name {@code commit} now.
         *
         * @param ref the full ref name
         * @param commit the commit; never all zeros, which git would read as absence
         */
        record Names(String ref, String commit) implements Verification {

            public Names {
                requireFullRef(ref, "verification");
                requireObjectId(commit, "commit", "verification");
                if (commit.equals(zeroId(commit))) {
                    throw new IllegalArgumentException(
                            "the commit of a ref-transaction verification is all zeros, which means absence");
                }
            }

            @Override
            public String expectedId() {
                return commit;
            }
        }

        /**
         * The ref must not exist now.
         *
         * @param ref the full ref name
         * @param objectId any object id of the same repository, such as the commit an update of this
         *     transaction writes: git refuses a zero id that is not as long as the repository's
         *     ids, and only an id of that repository tells the length
         */
        record Absent(String ref, String objectId) implements Verification {

            public Absent {
                requireFullRef(ref, "verification");
                requireObjectId(objectId, "object id", "verification");
            }

            @Override
            public String expectedId() {
                return zeroId(objectId);
            }
        }
    }

    RefTransaction {
        if (updates.isEmpty()) {
            throw new IllegalArgumentException("a ref transaction moves at least one ref");
        }
        updates = List.copyOf(updates);
        verifications = List.copyOf(verifications);
    }

    /** A transaction that only moves refs. */
    RefTransaction(List<Update> updates) {
        this(updates, List.of());
    }

    /** The creation of {@code ref} at {@code newCommit}: update-ref reads an all-zero expected value as "must not exist". */
    static Update creation(String ref, String newCommit) {
        return new Update(ref, newCommit, zeroId(newCommit));
    }

    /** The move of {@code ref} from the commit it was read at, or its creation when it was read as absent. */
    static Update move(Optional<String> held, String ref, String newCommit) {
        return held.map(tip -> new Update(ref, newCommit, tip)).orElseGet(() -> creation(ref, newCommit));
    }

    /**
     * The transaction's standard input: {@code start}, one {@code verify} per verification, one
     * {@code update} per moved ref, then the two-phase close.
     */
    byte[] script() {
        StringBuilder script = new StringBuilder("start\n");
        for (Verification verification : verifications) {
            script.append("verify ")
                    .append(verification.ref())
                    .append(' ')
                    .append(verification.expectedId())
                    .append('\n');
        }
        for (Update update : updates) {
            script.append("update ").append(update.ref()).append(' ').append(update.newCommit());
            if (update.expectedTip() != null) {
                script.append(' ').append(update.expectedTip());
            }
            script.append('\n');
        }
        return script.append("prepare\ncommit\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    /** The all-zero id as long as {@code objectId}, so it fits the repository's object format. */
    private static String zeroId(String objectId) {
        return "0".repeat(objectId.length());
    }

    private static void requireFullRef(String ref, String entry) {
        if (!FULL_REF.matcher(ref).matches()) {
            throw new IllegalArgumentException(
                    "the ref of a ref-transaction " + entry + " is not one full ref name under refs/");
        }
    }

    private static void requireObjectId(String id, String part, String entry) {
        if (!VerifiedTip.isObjectId(id)) {
            throw new IllegalArgumentException(
                    "the " + part + " of a ref-transaction " + entry + " is not one full object id");
        }
    }
}
