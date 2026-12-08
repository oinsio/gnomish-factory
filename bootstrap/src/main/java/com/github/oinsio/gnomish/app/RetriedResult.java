package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.Usage;
import java.util.List;
import java.util.Objects;

/**
 * What the retry owner returns for one request (design D14 of add-decision-arbiter, as amended
 * 2026-12-07): the last try's result, the denials of every earlier try put before its own, and the
 * usage of each earlier try, in order and unsummed. The consumer hands the list to the mapping of a
 * contract result, where the usage fold's owner sums it ({@code UsageFold.sameRequest}); a request
 * issued once carries an empty list.
 *
 * <p>Implements FR12 of add-decision-arbiter.
 *
 * @param result the last try's result; never null
 * @param earlierUsage the usage of each earlier try, oldest first; never null, empty when issued once
 */
record RetriedResult(ExecutorResult result, List<Usage> earlierUsage) {

    /** Refuses a missing member and copies the list. */
    RetriedResult {
        Objects.requireNonNull(result, "result");
        earlierUsage = List.copyOf(earlierUsage);
    }
}
