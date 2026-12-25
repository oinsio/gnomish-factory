package com.github.oinsio.gnomish.baseref;

import java.util.Optional;

/**
 * The one owner of the rule that {@code HEAD} names what a clone has checked out, and never a branch or
 * a tag.
 *
 * <p>{@code HEAD} passes every lexical rule of {@link RefNameSyntax}, so the grammar alone lets it
 * through as the name of a base. Origin holds no base of that name that anyone may trust: a ref called
 * {@code refs/heads/HEAD} or {@code refs/tags/HEAD} is chosen by whoever pushed it, and a fetch of such a
 * branch writes through the symbolic ref {@code refs/remotes/origin/HEAD} and moves the tracking ref of
 * the default branch. git draws the same line: {@code strbuf_check_branch_ref} refuses {@code HEAD} as
 * a branch name.
 *
 * <p>The rule is not part of {@link RefNameSyntax}, because a manual run without {@code --base} records
 * the word as its base ({@link BaseRefResolver#LOCAL_HEAD_REF}), and its pin has to pass the grammar.
 * Every place that is about to take a name for a base on origin asks this rule as well.
 *
 * <p>Implements FR12 of fix-torn-pair-read (design D11).
 */
public final class CheckoutName {

    private CheckoutName() {}

    /**
     * Whether {@code name} is the word that names a clone's checkout.
     *
     * @param name the name of a base; never null
     * @return true for exactly {@code HEAD}
     */
    public static boolean matches(String name) {
        return name.equals(BaseRefResolver.LOCAL_HEAD_REF);
    }

    /**
     * Why {@code name} cannot be a branch or a tag, for an entry that reports the violated rule.
     *
     * @param name the name of a base; never null
     * @return the violation, phrased for a load error or a report, or empty for every other name
     */
    public static Optional<String> violation(String name) {
        return matches(name)
                ? Optional.of("must not be '" + BaseRefResolver.LOCAL_HEAD_REF
                        + "', which names the checkout of a clone and never a branch or a tag; git itself refuses it"
                        + " as a branch name")
                : Optional.empty();
    }
}
