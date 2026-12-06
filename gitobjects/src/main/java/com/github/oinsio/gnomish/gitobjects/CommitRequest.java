package com.github.oinsio.gnomish.gitobjects;

import java.util.List;
import java.util.Optional;

/**
 * A single atomic request to build a commit and move two refs to it: {@code ref} and the ref named
 * {@code alongside}, in one ref transaction. {@code parent}'s tree is the starting point the {@code
 * edits} are applied over, unless {@code tree} names another one — a tree the caller already built,
 * such as a merge's result ({@link #onTree}; design D21 of harden-verification-integrity). Both
 * refs carry their compare-and-swap precondition, which git enforces in the transaction: present
 * means "the ref must currently point here", empty means "the ref must not yet exist" (a branch's
 * creation, its register's first write). A concurrently moved ref fails the write rather than being
 * force-overwritten (design D19, FR25).
 *
 * <p>There is no form that moves {@code ref} alone: every commit this module writes moves a task
 * branch with its factory register, each under its own expected value (design D23 of
 * harden-verification-integrity).
 *
 * <p>Implements FR25 of add-sandbox-core; FR17, FR19 of harden-verification-integrity.
 */
public record CommitRequest(
        String ref,
        Optional<ObjectId> expectedTip,
        ObjectId parent,
        List<TreeEdit> edits,
        CommitMetadata metadata,
        Alongside alongside,
        Optional<ObjectId> tree) {

    /**
     * The second ref the commit moves, in the same transaction as {@link #ref()}.
     *
     * @param ref the ref's full name; never blank
     * @param expected where the ref must point now, or empty when it must not exist yet
     */
    public record Alongside(String ref, Optional<ObjectId> expected) {

        @SuppressWarnings({"ConstantValue", "ConstantConditions", "OptionalAssignedToNull"}) // defensive, as below
        public Alongside {
            if (ref == null || ref.isBlank()) {
                throw new IllegalArgumentException("the ref moved alongside must not be blank");
            }
            if (expected == null) {
                throw new IllegalArgumentException("the expected value alongside must be an Optional, not null");
            }
        }
    }

    @SuppressWarnings({"ConstantValue", "ConstantConditions", "OptionalAssignedToNull"}) // defensive: guards
    // construction paths NullAway cannot see (e.g. Groovy specs), where a null argument would
    // otherwise reach here unchecked
    public CommitRequest {
        if (ref == null || ref.isBlank()) {
            throw new IllegalArgumentException("commit ref must not be blank");
        }
        if (expectedTip == null) {
            throw new IllegalArgumentException("expectedTip must be an Optional, not null");
        }
        if (parent == null) {
            throw new IllegalArgumentException("commit parent must not be null");
        }
        if (metadata == null) {
            throw new IllegalArgumentException("commit metadata must not be null");
        }
        if (alongside == null) {
            throw new IllegalArgumentException("alongside must name a ref, not null");
        }
        if (alongside.ref().equals(ref)) {
            throw new IllegalArgumentException("the ref moved alongside must differ from " + ref);
        }
        if (tree == null) {
            throw new IllegalArgumentException("tree must be an Optional, not null");
        }
        edits = List.copyOf(edits);
    }

    /** A request whose commit starts from {@code parent}'s tree, moving {@code alongside} with {@code ref}. */
    public CommitRequest(
            String ref,
            Optional<ObjectId> expectedTip,
            ObjectId parent,
            List<TreeEdit> edits,
            CommitMetadata metadata,
            Alongside alongside) {
        this(ref, expectedTip, parent, edits, metadata, alongside, Optional.empty());
    }

    /**
     * This request, its commit built on {@code start} — a tree already in the object store — rather
     * than on {@code parent}'s; the edits, if any, apply over it. {@code parent} stays the only
     * parent and both compare-and-swaps are unchanged.
     *
     * @param start the tree the commit starts from
     * @return the request starting from {@code start}
     */
    public CommitRequest onTree(ObjectId start) {
        return new CommitRequest(ref, expectedTip, parent, edits, metadata, alongside, Optional.of(start));
    }
}
