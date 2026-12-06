package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.gitobjects.ObjectId;

/**
 * The attempt range of a check round (design D2 as amended 2026-12-04 of
 * harden-verification-integrity): the task base, read from {@code task.json} at the attempt commit,
 * and the attempt commit, the round cell's closed round's snapshot. What the attempt changed is the
 * difference between their trees. Both are typed object ids, and only the attempt-changes reader
 * builds one: no caller passes a base in, so a resume has no second route to it (crash-consistency
 * items 11 and 14).
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 *
 * @param base the commit the task branch was created from; never null
 * @param attempt the attempt commit under verification; never null
 */
public record AttemptRange(ObjectId base, ObjectId attempt) {}
