package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * Where {@code HEAD} of a task's worktree stands, as {@link HostBranchProbe#headPosition()} read it.
 * There are three answers and never two (design D11 of fix-torn-pair-read): a question git did not
 * answer says nothing about the branch, so it is never taken for a worktree off its branch, which
 * would blame the gnome for it.
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 */
sealed interface HeadPosition {

    /** {@code HEAD} names the task branch. */
    record OnBranch() implements HeadPosition {}

    /** {@code HEAD} names another ref, or is detached and names none. */
    record OffBranch() implements HeadPosition {}

    /** Git did not say. {@code reason} names the command, how it ended and git's own words. */
    record Unread(UntrustedText reason) implements HeadPosition {}
}
