package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The two ids that one {@code git show-ref <tip ref> <register ref>} printed (design D1 of
 * fix-torn-pair-read). Git makes one pass over the ref store for that command, so the two ids are
 * the values the store held at one moment. {@link FactoryRegisterRead#idsAt} is the one caller.
 *
 * <p>{@code show-ref} matches a name against the end of every ref name, so it also prints a ref
 * such as {@code refs/keep/refs/heads/gnomish/x}. Such a line is skipped, because an id counts only
 * for a ref whose name equals the name asked for.
 *
 * <p>A register that was not printed is not yet an absent one: git also skips a ref it cannot
 * resolve, without a message. {@link FactoryRegisterRead#idsAt} asks for its presence. Git exits 1
 * when neither ref exists and 128 when it could not read, and both are a tip that did not resolve. A
 * line that git cannot have printed whole means that the answer is not whole, so nothing is taken
 * from it.
 *
 * <p>Implements FR1, FR2, NFR-S1 of fix-torn-pair-read.
 *
 * @param tip the id the tip ref holds
 * @param register the id the register holds, or empty when git printed none
 */
@UntrustedParser
record ShownPair(String tip, Optional<String> register) {

    static final String COMMAND = "show-ref";

    /**
     * @param tipRef the full name of the tip ref that was asked for
     * @param registerRef the full name of the register that was asked for
     * @param result the invocation's outcome
     * @return the two ids of one state of the ref store
     * @throws BranchTipUnavailableException if the invocation did not run to its own exit, exited
     *     non-zero, printed a line that is not a full object id and a matching ref name, or did not
     *     print the tip ref
     */
    static ShownPair of(String tipRef, String registerRef, GitCommandResult result) {
        GitCommandResult shown = GitReadGate.answered(tipRef, COMMAND, result);
        if (shown.exitCode() != 0) {
            throw unread(tipRef, shown);
        }
        Map<String, String> ids = new HashMap<>();
        // @UntrustedParser warrant (design D11 of type-untrusted-text): an id leaves only after it
        //     passed the fixed shape of a full object id, and only for a ref whose name equals a
        //     name the factory asked for. It travels as a revision argument and an equality subject.
        for (String line : shown.stdout().forParsing().lines().toList()) {
            List<String> fields = List.of(line.split(" ", 2));
            String name = fields.getLast();
            if (!VerifiedTip.isObjectId(fields.getFirst()) || !(matches(name, tipRef) || matches(name, registerRef))) {
                throw unread(tipRef, shown);
            }
            ids.put(name, fields.getFirst());
        }
        String tip = ids.get(tipRef);
        if (tip == null) {
            throw unread(tipRef, shown);
        }
        return new ShownPair(tip, Optional.ofNullable(ids.get(registerRef)));
    }

    /**
     * This pair, required to carry its register.
     *
     * @param registerRef the full name of the register, which git reported as existing
     * @throws BranchTipUnavailableException if git did not print the register
     */
    ShownPair withRegister(String registerRef) {
        if (register.isEmpty()) {
            throw new BranchTipUnavailableException(
                    registerRef, COMMAND, 0, "the register exists and was not printed beside its branch");
        }
        return this;
    }

    /** Whether git prints a ref called {@code name} for the pattern {@code asked}. */
    private static boolean matches(String name, String asked) {
        return ("/" + name).endsWith("/" + asked);
    }

    private static BranchTipUnavailableException unread(String tipRef, GitCommandResult shown) {
        return new BranchTipUnavailableException(
                tipRef, COMMAND, shown.exitCode(), shown.stderr().forLog());
    }
}
