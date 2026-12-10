package com.github.oinsio.gnomish.adapter.tracker.github

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import com.github.oinsio.gnomish.githubapi.LoopbackWireMock
import com.github.tomakehurst.wiremock.WireMockServer
import groovy.transform.PackageScope
import io.github.resilience4j.core.IntervalFunction
import io.github.resilience4j.retry.RetryConfig
import java.net.http.HttpResponse
import java.time.Instant
import java.time.InstantSource
import java.util.concurrent.atomic.AtomicLong

/**
 * The GitHub stand-in: one repository's issues held by a {@link FixtureIssueRegistry}, served by a
 * WireMock server through {@link FixtureGithubTransformer}, so every answer reflects every write any
 * caller made before it — and the REAL production {@link GithubTracker} wired against it, every
 * collaborator unmodified. Several trackers built by {@link #tracker} share the one repository, as
 * several factory instances share one GitHub repository, each with its own HTTP client and cache.
 *
 * <p>The one owner of that wiring: {@code GithubContractTracker} (this module's port-contract
 * suite) builds its tracker here, and so does {@code ConditionRecordRaceSpec} in {@code :bootstrap},
 * which races two recorders over two trackers of one repository (task 8.5 of
 * add-subscription-limit-gate, design D10, NFR-R2).
 *
 * <p>The trackers' "now" moves one second per read, from a fixed instant, so successive writes carry
 * distinct stamps the way a live tracker's do, without real time (FR18, FR20 of
 * supervise-daemon-loops-and-embed-dashboard).
 */
class GithubIssueStandIn {

    static final String OWNER = 'acme'
    static final String REPO = 'widgets'
    /**
     * The configured {@code tracker.github.designators.base} rule (FR3 of add-base-ref-resolution).
     * The optional {@code -<n>} suffix lets one issue present the same candidate value twice —
     * GitHub refuses a duplicate label name — so the "equal duplicates collapse" property has a
     * fixture a real issue could hold.
     */
    static final String DESIGNATOR_RULE = 'base(?:-[0-9]+)?:(.+)'

    private static final Instant CLOCK_BASE = Instant.parse('2026-07-20T12:00:00Z')

    final WireMockServer wireMock
    @PackageScope
    final FixtureIssueRegistry registry = new FixtureIssueRegistry()
    private final AtomicLong ticks = new AtomicLong()
    private final InstantSource ticking = {
        -> CLOCK_BASE.plusSeconds(ticks.incrementAndGet())
    } as InstantSource

    GithubIssueStandIn() {
        wireMock = new WireMockServer(LoopbackWireMock.options()
                .extensions(new FixtureGithubTransformer(registry)))
        wireMock.start()
    }

    /**
     * A real {@link GithubTracker} over this repository, with its own HTTP client and cache.
     *
     * @param instanceId the instance its markers name
     * @param holderInstanceId the instance its heartbeat names as the claim holder
     * @param epochs the tenure record its markers are stamped with; {@link ClaimEpochSource#NONE}
     *     for a caller that keeps none
     */
    GithubTracker tracker(String instanceId, String holderInstanceId = instanceId,
            ClaimEpochSource epochs = ClaimEpochSource.NONE) {
        def labels = FixtureSeeder.LABELS
        def httpClient = new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())), 'stand-in-token', fastRetryConfig())
        def cache = new GithubConditionalRequestCache(httpClient)
        def labelOps = new GithubLabelOps(httpClient)
        def markers = new GithubMarkerWriter(new GithubCommentUpsert(httpClient), epochs, instanceId, ticking)
        new GithubTracker(
                new GithubFeedQuery(cache, OWNER, REPO, labels),
                new GithubTaskFetcher(cache, labels, GithubDesignatorRules.from([designators: [base: DESIGNATOR_RULE]])),
                new GithubClaimLease(httpClient, labelOps, new GithubIssueReader(cache), labels, ticking),
                new GithubStateWrites(httpClient, labelOps, markers,
                FixtureSeeder.WORKING_LABEL, FixtureSeeder.NEEDS_HUMAN_LABEL,
                FixtureSeeder.DELIVERED_LABEL, FixtureSeeder.READY_LABEL),
                new GithubCorrespondence(markers),
                new GithubDecisions(httpClient, markers, ticking),
                new GithubHeartbeat(httpClient, holderInstanceId, ticking),
                new GithubOpenQuery(cache, OWNER, REPO, labels),
                new GithubStaleClaimRemoval(httpClient, labelOps, markers,
                FixtureSeeder.WORKING_LABEL, FixtureSeeder.READY_LABEL, ticking),
                new GithubIndexRepair(httpClient, labelOps, markers, labels, ticking),
                new GithubConditions(new GithubIssues(cache, new GithubRepoRef(OWNER, REPO)), labelOps, labels))
    }

    /** A new open issue of the repository, as a task the trackers address by its canonical id. */
    TaskRef openIssue() {
        def issue = registry.issueFor(registry.nextIssueNumber())
        new TaskRef(GithubTaskId.build(wireMock.baseUrl(), OWNER, REPO, issue.number()).canonicalId())
    }

    void stop() {
        wireMock.stop()
    }

    private static RetryConfig fastRetryConfig() {
        RetryConfig.custom()
                .maxAttempts(2)
                .intervalFunction(IntervalFunction.of(10))
                // Matches everything rather than naming the adapter's package-private
                // GithubHttpUncheckedIOException -- harmless here since the only exception this
                // predicate ever actually sees is a real transport failure.
                .retryOnException({ true })
                .retryOnResult({ HttpResponse<?> r -> r.statusCode() >= 500 })
                .build()
    }
}
