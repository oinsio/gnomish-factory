package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.NullMarked;

/**
 * The tenure record the GitHub contract tracker writes under, kept the way production keeps it: the
 * claiming commands wrap the tracker in {@code EpochRecordingTracker} over a {@code ClaimEpochBook}
 * whose epochs the adapter's {@link GithubMarkerWriter} stamps every ordinary write with
 * ({@code TrackerWiring}). {@code :adapters:github} cannot reach {@code :application}, so
 * {@link GithubTrackerFixtureAdapter} records here at the same three points the decorator does: a
 * claim that answers {@code Acquired} begins a tenure, a release or a beat that finds the claim gone
 * ends the one read before the call. Without it the contract ran the adapter claimless, so a held
 * marker's identity fell back to its note's digest and a second tenure's marker updated the first
 * tenure's comment in place — a configuration production never runs a {@code markHeld} in.
 *
 * <p>Implements FR9, FR16 of add-subscription-limit-gate.
 */
@NullMarked
final class ContractClaimTenures implements ClaimEpochSource {

    private final Map<String, ClaimEpoch> tenures = new ConcurrentHashMap<>();

    @Override
    public Optional<ClaimEpoch> epochFor(String taskId) {
        return Optional.ofNullable(tenures.get(taskId));
    }

    void issued(String taskId, ClaimEpoch epoch) {
        tenures.put(taskId, epoch);
    }

    void ended(String taskId, Optional<ClaimEpoch> epoch) {
        epoch.ifPresent(held -> tenures.remove(taskId, held));
    }
}
