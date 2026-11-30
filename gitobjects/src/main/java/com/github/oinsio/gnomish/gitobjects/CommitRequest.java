package com.github.oinsio.gnomish.gitobjects;

import java.util.List;
import java.util.Optional;

/**
 * A single atomic request to build a commit and advance a ref to it. {@code parent}'s tree is the
 * starting point the {@code edits} are applied over, unless {@code tree} names another one — a tree
 * the caller already built, such as a merge's result ({@link #onTree}; design D21 of
 * harden-verification-integrity); {@code expectedTip} is the compare-and-swap
 * precondition git enforces on {@code update-ref}: present means "the ref must currently point
 * here", empty means "the ref must not yet exist" (branch creation). A concurrently moved tip fails
 * the write rather than being force-overwritten (design D19, FR25).
 *
 * <p>Implements FR25 of add-sandbox-core; FR17 of harden-verification-integrity.
 */
public record CommitRequest(
        String ref,
        Optional<ObjectId> expectedTip,
        ObjectId parent,
        List<TreeEdit> edits,
        CommitMetadata metadata,
        Optional<String> alongside,
        Optional<ObjectId> tree) {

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
            throw new IllegalArgumentException("alongside must be an Optional, not null");
        }
        if (tree == null) {
            throw new IllegalArgumentException("tree must be an Optional, not null");
        }
        edits = List.copyOf(edits);
    }

    /** A request whose commit starts from {@code parent}'s tree, moving {@code alongside} too when present. */
    public CommitRequest(
            String ref,
            Optional<ObjectId> expectedTip,
            ObjectId parent,
            List<TreeEdit> edits,
            CommitMetadata metadata,
            Optional<String> alongside) {
        this(ref, expectedTip, parent, edits, metadata, alongside, Optional.empty());
    }

    /** A request that moves {@code ref} alone. */
    public CommitRequest(
            String ref,
            Optional<ObjectId> expectedTip,
            ObjectId parent,
            List<TreeEdit> edits,
            CommitMetadata metadata) {
        this(ref, expectedTip, parent, edits, metadata, Optional.empty(), Optional.empty());
    }

    /**
     * This request, with {@code other} set to the new commit in the same ref transaction as
     * {@link #ref()}.
     *
     * @param other the second ref's full name; never blank
     * @return the request moving both refs together
     */
    public CommitRequest alongside(String other) {
        if (other.isBlank()) {
            throw new IllegalArgumentException("the ref moved alongside must not be blank");
        }
        return new CommitRequest(ref, expectedTip, parent, edits, metadata, Optional.of(other), tree);
    }

    /**
     * This request, its commit built on {@code start} — a tree already in the object store — rather
     * than on {@code parent}'s; the edits, if any, apply over it. {@code parent} stays the only
     * parent and the compare-and-swap is unchanged.
     *
     * @param start the tree the commit starts from
     * @return the request starting from {@code start}
     */
    public CommitRequest onTree(ObjectId start) {
        return new CommitRequest(ref, expectedTip, parent, edits, metadata, alongside, Optional.of(start));
    }
}
