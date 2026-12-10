package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts;
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts;
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult;
import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.OpenTask;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.RemoveStaleClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.RepairIndexResult;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState;
import java.util.List;
import org.jspecify.annotations.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.NullMarked;

/**
 * Test-only translation layer bridging the abstract {@code TrackerContract}
 * suite's arbitrary fixture {@link TaskRef} strings (e.g. {@code
 * fixture:ready-a}, freely chosen inside the suite itself, not by this
 * class — see task 4.16) to the GitHub adapter's canonical id format
 * ({@code github:owner/repo#N}, enforced by {@link GithubTaskId#parse}).
 * Wraps a REAL {@link Tracker} (production {@code GithubTracker}, pointed
 * at a WireMock server) and:
 *
 * <ul>
 *   <li>assigns each never-seen fixture ref a synthetic canonical GitHub ref
 *       (issue numbers 1, 2, 3, ... in first-seen order) and remembers the
 *       mapping both ways;
 *   <li>seeds the {@link FixtureIssueRegistry} backing {@link
 *       FixtureGithubTransformer} via {@link FixtureSeeder}, so the label/
 *       comment state matches whatever {@link TrackerTaskState}/{@link
 *       AbortFacts}/{@link HumanReply} the contract suite requested;
 *   <li>translates every {@link TaskRef} the wrapped adapter returns back to
 *       the ORIGINAL fixture ref before handing results to the contract
 *       suite, so {@code result.ref() == ref} assertions against the
 *       suite's own fixture object hold.
 * </ul>
 *
 * <p>This class never ships: it lives entirely under {@code src/test} and
 * exists solely to let the real, unmodified production {@code
 * GithubTracker}/{@code GithubFeedQuery}/{@code GithubTaskFetcher}/etc. run
 * against WireMock while satisfying a contract suite written against an
 * adapter-agnostic {@link TaskRef} shape (task 4.16 design rationale).
 *
 * <p>{@code ClaimResult.Held.otherInstance()} is a plain instance-id string,
 * never a {@link TaskRef} — no translation applies to it. {@link HumanReply}
 * carries no ref field either.
 */
// Null-marked explicitly (JSpecify): this test tree carries no package-info, so without the
// class-level marker every Tracker override here reads as unannotated against its null-marked
// supertype (precedent: ManualRunRunner).
@NullMarked
final class GithubTrackerFixtureAdapter implements Tracker {

    private final Tracker delegate;
    private final FixtureIssueRegistry registry;
    private final FixtureSeeder seeder;
    private final String apiUrl;
    private final String owner;
    private final String repo;
    private final Map<TaskRef, TaskRef> fixtureToCanonical = new ConcurrentHashMap<>();
    private final Map<TaskRef, TaskRef> canonicalToFixture = new ConcurrentHashMap<>();
    private final ContractClaimTenures tenures;

    GithubTrackerFixtureAdapter(
            Tracker realTracker, ContractClaimTenures tenures, FixtureIssueRegistry registry, String apiUrl, String owner,
            String repo, String instanceId) {
        this.delegate = realTracker;
        this.tenures = tenures;
        this.registry = registry;
        this.seeder = new FixtureSeeder(registry, instanceId);
        this.apiUrl = apiUrl;
        this.owner = owner;
        this.repo = repo;
    }

    /** Resolves (assigning if new) the synthetic canonical ref for a fixture ref. */
    TaskRef canonicalRefFor(TaskRef fixtureRef) {
        return fixtureToCanonical.computeIfAbsent(fixtureRef, ref -> {
            int issueNumber = registry.nextIssueNumber();
            TaskRef canonical = new TaskRef(
                    GithubTaskId.build(apiUrl, owner, repo, issueNumber).canonicalId());
            canonicalToFixture.put(canonical, ref);
            return canonical;
        });
    }

    /**
     * The task reference naming the condition issue {@code ref} (FR15 of add-subscription-limit-gate):
     * its canonical id, registered as its own fixture ref, so a call through this adapter reaches
     * that issue instead of a newly numbered one.
     */
    TaskRef taskRefOf(ConditionRef ref) {
        TaskRef canonical = new TaskRef(ref.id());
        fixtureToCanonical.putIfAbsent(canonical, canonical);
        canonicalToFixture.putIfAbsent(canonical, canonical);
        return canonical;
    }

    private TaskRef toFixture(TaskRef canonicalRef) {
        TaskRef fixture = canonicalToFixture.get(canonicalRef);
        return fixture == null ? canonicalRef : fixture;
    }

    private int issueNumberOf(TaskRef canonicalRef) {
        return GithubTaskId.parse(canonicalRef.id()).issueNumber();
    }

    /** Resolves (assigning if new) the fixture issue backing {@code ref}'s canonical id. */
    private FixtureIssue issueFor(TaskRef ref) {
        return registry.issueFor(issueNumberOf(canonicalRefFor(ref)));
    }

    // --- Tracker delegation with ref translation ---

    @Override
    public List<ReadyTask> listReady(int limit) {
        return delegate.listReady(limit).stream()
                .map(rt -> new ReadyTask(
                        toFixture(rt.ref()),
                        rt.abortFacts(),
                        rt.returned(),
                        rt.finished(),
                        rt.title(),
                        rt.claim(),
                        rt.heldBy()))
                .toList();
    }

    @Override
    public TrackerTask fetchTask(TaskRef ref) {
        TrackerTask result = delegate.fetchTask(canonicalRefFor(ref));
        // The snapshot's own 'id' field must also translate back to the fixture ref: the
        // TrackerFetchContract suite asserts result.snapshot().id() == ref.id() against its
        // OWN fixture ref, and the real GithubTaskFetcher fills TaskSnapshot.id() from the
        // canonical ref it was called with (see GithubTaskFetcher.fetchTask), not the
        // fixture ref this wrapper hides underneath it.
        var snapshot = new TaskSnapshot(ref.id(), result.snapshot().title(), result.snapshot().body());
        return new TrackerTask(
                ref,
                snapshot,
                result.state(),
                result.abortFacts(),
                result.finished(),
                result.designators(),
                result.tenureBoundary());
    }

    @Override
    public List<HumanReply> collectDecisions(TaskRef ref) {
        return delegate.collectDecisions(canonicalRefFor(ref));
    }

    @Override
    public ClaimResult claim(TaskRef ref, String callerInstanceId) {
        TaskRef canonical = canonicalRefFor(ref);
        ClaimResult result = delegate.claim(canonical, callerInstanceId);
        if (result instanceof ClaimResult.Acquired(var epoch)) {
            tenures.issued(canonical.id(), epoch);
        }
        return result;
    }

    @Override
    public void release(TaskRef ref) {
        TaskRef canonical = canonicalRefFor(ref);
        var held = tenures.epochFor(canonical.id());
        delegate.release(canonical);
        tenures.ended(canonical.id(), held);
    }

    @Override
    public void park(TaskRef ref, ParkReason reason, String report) {
        delegate.park(canonicalRefFor(ref), reason, report);
    }

    @Override
    public void finish(TaskRef ref, String summary) {
        delegate.finish(canonicalRefFor(ref), summary);
    }

    @Override
    public void declineFinished(TaskRef ref, String message) {
        delegate.declineFinished(canonicalRefFor(ref), message);
    }

    @Override
    public void recordAbort(TaskRef ref, AbortRecord record) {
        delegate.recordAbort(canonicalRefFor(ref), record);
    }

    @Override
    public void acknowledgeDecision(TaskRef ref, String decisionText) {
        delegate.acknowledgeDecision(canonicalRefFor(ref), decisionText);
    }

    @Override
    public void postNote(TaskRef ref, String text) {
        delegate.postNote(canonicalRefFor(ref), text);
    }

    @Override
    public void recordProgress(TaskRef ref) {
        delegate.recordProgress(canonicalRefFor(ref));
    }

    @Override
    public List<OpenTask> listOpen() {
        // Like listReady, each returned entry's canonical ref translates back to the fixture ref the
        // contract suite seeded; the opaque ClaimVersion and the state carry through unchanged.
        return delegate.listOpen().stream()
                .map(open -> new OpenTask(
                        toFixture(open.ref()), open.state(), open.claimVersion(), open.title(), open.facts()))
                .toList();
    }

    @Override
    public HeartbeatResult heartbeat(TaskRef ref, String progressPayload) {
        // HeartbeatResult (Beaten/ClaimGone) carries no TaskRef, so only the input ref is translated.
        TaskRef canonical = canonicalRefFor(ref);
        var beaten = tenures.epochFor(canonical.id());
        HeartbeatResult result = delegate.heartbeat(canonical, progressPayload);
        if (result instanceof HeartbeatResult.ClaimGone) {
            tenures.ended(canonical.id(), beaten);
        }
        return result;
    }

    @Override
    public RemoveStaleClaimResult removeStaleClaim(TaskRef ref, ClaimFacts observedClaim) {
        // RemoveStaleClaimResult (Removed/Mismatch) carries no TaskRef, so only the input ref is translated.
        return delegate.removeStaleClaim(canonicalRefFor(ref), observedClaim);
    }

    @Override
    public RepairIndexResult repairIndex(TaskRef ref, TrackerFacts observedFacts) {
        // RepairIndexResult carries no TaskRef either, so only the input ref is translated.
        return delegate.repairIndex(canonicalRefFor(ref), observedFacts);
    }

    // --- Fixture seeding, delegated to FixtureSeeder for the wire-shape details ---

    /**
     * Seeds a fixture task carrying {@code snapshot} at {@code state} with {@code
     * abortFacts}, per {@code TrackerContract.seedTask}. The snapshot's title and body
     * are written onto the live fixture issue so the real {@code GithubTaskFetcher}
     * reads them back verbatim through {@code fetchTask} (FR11).
     */
    void seedTask(TaskRef ref, TaskSnapshot snapshot, TrackerTaskState state, AbortFacts abortFacts) {
        FixtureIssue issue = issueFor(ref);
        // The fixture issue IS the tracker here, so the snapshot's bytes go back onto it
        // verbatim — a rendering would make the real fetcher read something else back.
        issue.title(snapshot.title().raw());
        issue.body(snapshot.body().raw());
        seeder.seedTask(issue, state, abortFacts);
    }

    /** Seeds a pending human reply comment, per {@code TrackerContract.seedReply}. */
    void seedReply(TaskRef ref, HumanReply reply) {
        seeder.seedReply(issueFor(ref), reply);
    }

    /**
     * Seeds a {@code Working(holder)} fixture issue WITH a live claim comment, per {@code
     * TrackerLeaseContract.seedWorkingWithClaim}, so {@code listOpen}/{@code heartbeat}/{@code
     * removeStaleClaim} resolve a non-null claim version through the real adapter.
     */
    void seedWorkingWithClaim(TaskRef ref, String holder) {
        seeder.seedWorkingWithClaim(issueFor(ref), holder);
    }

    /**
     * Seeds {@code ref}'s fixture issue with the working label and NO claim comment — the state the
     * claim sequence freezes between its label write and the comment it never posted, per {@code
     * TrackerShapeFactsContract.seedWorkingWithoutClaim} (FR19 of harden-task-branch-contract).
     */
    void seedWorkingWithoutClaim(TaskRef ref) {
        issueFor(ref).addLabel(FixtureSeeder.WORKING_LABEL);
    }

    /**
     * Writes {@code values} onto {@code ref}'s fixture issue as labels the contract spec's
     * configured designator rule matches, per {@code
     * TrackerDesignatorContract.seedDesignatorCandidates} (FR3 of add-base-ref-resolution) — so the
     * REAL {@link GithubDesignatorRules} extraction and the port's shared classification are what
     * produce the shape the property then asserts.
     *
     * <p>The first value takes the plain {@code <kind>:} prefix and each later one an indexed
     * {@code <kind>-<n>:} prefix, both matched by the spec's rule. A GitHub issue cannot carry the
     * same label twice — {@link FixtureIssue#addLabel} enforces that faithfully — so distinct
     * prefixes are the only way a real issue can present the same candidate value twice, which is
     * exactly the "equal duplicates collapse" row's fixture.
     */
    void seedDesignatorCandidates(TaskRef ref, String kind, List<String> values) {
        FixtureIssue issue = issueFor(ref);
        for (int i = 0; i < values.size(); i++) {
            issue.addLabel("%s%s:%s".formatted(kind, i == 0 ? "" : "-" + i, values.get(i)));
        }
    }

    /**
     * Simulates a human moving a parked issue back to {@code Ready} directly in the
     * tracker UI, per {@code TrackerReturnedFactContract.returnToReady}: swaps the
     * needs-human label for the ready label, exactly as a human's own edit would,
     * without touching any comment — the park report and prior claim markers stay in
     * the issue's history for an adapter's returned-fact derivation to observe. A human may also
     * pull a claimed issue back (the tenure-boundary contract, FR1 of
     * fix-terminal-receipt-convergence): the working label goes the same way, and the claim
     * comment stays in the thread, as it would after a UI relabel.
     */
    void returnToReady(TaskRef ref) {
        relabelToReady(ref, FixtureSeeder.NEEDS_HUMAN_LABEL);
        issueFor(ref).removeLabel(FixtureSeeder.WORKING_LABEL);
    }

    /**
     * Simulates a human moving a finished (Delivered) issue back to {@code Ready} directly in the
     * tracker UI, per {@code TrackerFinishContract.reopenFinished}: swaps the delivered label for the
     * ready label, exactly as a human's own edit would, without touching any comment — the finish
     * report stays in the issue's history for an adapter's finished-fact derivation to observe.
     */
    void reopenFinished(TaskRef ref) {
        relabelToReady(ref, FixtureSeeder.DELIVERED_LABEL);
    }

    /**
     * Swaps {@code fromLabel} for the ready label on {@code ref}'s fixture issue, exactly as a human's
     * own tracker-UI edit would — the shared mechanic behind {@link #returnToReady} (needs-human
     * &rarr; ready) and {@link #reopenFinished} (delivered &rarr; ready). Touches no comment, so the
     * issue's marker history survives for an adapter's returned/finished-fact derivation to observe.
     */
    private void relabelToReady(TaskRef ref, String fromLabel) {
        FixtureIssue issue = issueFor(ref);
        issue.removeLabel(fromLabel);
        issue.addLabel(FixtureSeeder.READY_LABEL);
    }

    /**
     * Reads back every comment body posted on {@code ref}'s fixture issue, in posting order, per
     * {@code TrackerFinishContract.postedTexts}. Raw rendered bodies (structural markers included):
     * good enough for a substring check against a posted decline explanation.
     */
    List<String> postedTexts(TaskRef ref) {
        return issueFor(ref).comments().stream().map(FixtureIssue.FixtureComment::body).toList();
    }

    @Override
    public List<ConditionTask> listConditions() {
        return delegate.listConditions();
    }

    @Override
    public ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        return delegate.recordCondition(open, record, text);
    }

    @Override
    public void closeCondition(ConditionRef ref) {
        delegate.closeCondition(ref);
    }

    @Override
    public void callHumanOnCondition(ConditionRef ref) {
        delegate.callHumanOnCondition(ref);
    }

    @Override
    public void markHeld(TaskRef ref, ConditionIdentity condition, String note) {
        delegate.markHeld(canonicalRefFor(ref), condition, note);
    }
}
