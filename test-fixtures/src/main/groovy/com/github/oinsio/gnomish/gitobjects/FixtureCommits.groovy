package com.github.oinsio.gnomish.gitobjects

import java.util.concurrent.atomic.AtomicLong

/**
 * A {@link CommitRequest} for a fixture that builds history on a ref which is no task branch — a
 * base, a law commit, a substitute: every request moves a second ref with it (design D23 of
 * harden-verification-integrity), so the fixture's goes to a companion ref of its own under
 * {@code refs/gnomish-fixture/}, created fresh by every request and read by nothing. A spec whose
 * subject is a task branch and its register builds the request with the register instead.
 */
final class FixtureCommits {

    private static final AtomicLong NEXT = new AtomicLong()

    private FixtureCommits() {}

    static CommitRequest request(
            String ref, Optional<ObjectId> expectedTip, ObjectId parent, List<TreeEdit> edits, CommitMetadata metadata) {
        new CommitRequest(ref, expectedTip, parent, edits, metadata, companion())
    }

    /** A companion ref no other request names, which must not exist yet. */
    static CommitRequest.Alongside companion() {
        new CommitRequest.Alongside('refs/gnomish-fixture/companion-' + NEXT.incrementAndGet() + '-'
                + UUID.randomUUID(), Optional.empty())
    }
}
