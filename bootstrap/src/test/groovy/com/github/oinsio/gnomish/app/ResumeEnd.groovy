package com.github.oinsio.gnomish.app

/**
 * What one {@code run --resume} of a {@link ContinuationMedium} ended on, and what it told the
 * operator on stdout.
 */
final class ResumeEnd {

    /** The stop or the abort the resume ended with, or {@code null} when it completed the task. */
    final RuntimeException stop
    final String printed

    ResumeEnd(RuntimeException stop, String printed) {
        this.stop = stop
        this.printed = printed
    }
}
