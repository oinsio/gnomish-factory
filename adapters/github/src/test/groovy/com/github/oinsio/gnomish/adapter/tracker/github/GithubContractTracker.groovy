package com.github.oinsio.gnomish.adapter.tracker.github

import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock

/**
 * The REAL production {@link GithubTracker}, every collaborator unmodified, wired by {@link
 * GithubIssueStandIn} against a WireMock server whose answers reflect one shared {@link
 * FixtureIssueRegistry}, behind the {@link GithubTrackerFixtureAdapter} that translates the contract
 * suite's fixture refs. Owned here, apart from {@code GithubTrackerContractSpec}, so the spec binds
 * the contract's seams and this class owns the out-of-band edits a human makes in the tracker UI.
 *
 * <p>The dynamic transformer is what makes the 12-way concurrent {@code claim} race correct: every
 * racing caller's claim-comment POST and verify-read GET goes through the SAME registry, whose
 * comment ids are minted from one shared, atomically-incrementing sequence — mirroring GitHub's
 * own per-repository comment-id total order that {@link GithubClaimLease} relies on.
 *
 * <p>The lease suite always models the adapter under test AS the claim holder {@code instance-a}:
 * a beat is performed BY the holder, and GitHub's {@code heartbeat} rewrites the claim comment with
 * the BEATING instance's id, which {@code fetchTask} reads back as the holder. So {@link
 * GithubHeartbeat} is wired with {@link #HOLDER_INSTANCE_ID}; the other collaborators keep the
 * neutral {@link #INSTANCE_ID}, whose markers no property asserts by author.
 *
 * <p>Implements FR4, NFR-R1 of add-tracker-port; FR1, FR4, FR5, FR8, NFR-R2, M1 of
 * add-claim-heartbeat.
 */
class GithubContractTracker {

    static final String OWNER = GithubIssueStandIn.OWNER
    static final String REPO = GithubIssueStandIn.REPO
    static final String INSTANCE_ID = 'gnomish-factory-contract'
    static final String HOLDER_INSTANCE_ID = 'instance-a'
    /** The configured condition label (FR16 of add-subscription-limit-gate). */
    static final String CONDITION_LABEL = FixtureSeeder.CONDITION_LABEL
    /** The configured {@code tracker.github.designators.base} rule, the stand-in's. */
    static final String DESIGNATOR_RULE = GithubIssueStandIn.DESIGNATOR_RULE

    final WireMockServer wireMock
    final GithubTrackerFixtureAdapter adapter
    private final GithubIssueStandIn standIn = new GithubIssueStandIn()
    private final FixtureIssueRegistry registry = standIn.registry

    GithubContractTracker() {
        wireMock = standIn.wireMock
        def tenures = new ContractClaimTenures()
        adapter = new GithubTrackerFixtureAdapter(standIn.tracker(INSTANCE_ID, HOLDER_INSTANCE_ID, tenures), tenures, registry,
                wireMock.baseUrl(), OWNER, REPO, INSTANCE_ID)
    }

    void stop() {
        wireMock.stop()
    }

    /**
     * Puts the working label back on {@code ref}'s issue and takes every other state label off,
     * touching no comment — the out-of-band edit that leaves a boundary marker under a working label.
     */
    void rewindIndexToWorking(TaskRef ref) {
        def issue = registry.issueFor(GithubTaskId.parse(adapter.canonicalRefFor(ref).id()).issueNumber())
        [
            FixtureSeeder.READY_LABEL,
            FixtureSeeder.NEEDS_HUMAN_LABEL,
            FixtureSeeder.DELIVERED_LABEL
        ].each { issue.removeLabel(it) }
        issue.addLabel(FixtureSeeder.WORKING_LABEL)
    }

    /** The fixture issue behind the condition task {@code ref}, as a human sees it in GitHub. */
    FixtureIssue conditionIssue(ConditionRef ref) {
        registry.issueFor(GithubTaskId.parse(ref.id()).issueNumber())
    }

    /**
     * The canonical id of an issue of the configured repository that the fixture never served and
     * never will: its number is drawn from the repository's own sequence, so no later create takes
     * it, and an update of it is answered {@code 404}, as GitHub answers for an issue that does not
     * exist. Touches no issue.
     */
    ConditionRef unknownConditionRef() {
        new ConditionRef(GithubTaskId.build(wireMock.baseUrl(), OWNER, REPO, registry.nextIssueNumber()).canonicalId())
    }

    /** Every fixture issue of the repository, open or closed, in issue-number order. */
    Collection<FixtureIssue> allIssues() {
        registry.allIssues()
    }

    /**
     * Runs {@code action} and returns the requests it made for one issue or for its comments — the
     * reads of one task (tracker-port, "Listing conditions costs no read per task", "The held fact
     * costs no extra read"). A {@code 304} answer counts: the request was made. The request journal
     * is reset first, so only the action's own requests are counted.
     */
    int taskReadsDuring(Closure<?> action) {
        wireMock.resetRequests()
        action.call()
        wireMock.findAll(WireMock.getRequestedFor(
                        WireMock.urlPathMatching("/repos/${OWNER}/${REPO}/issues/[0-9]+(/comments)?"))).size()
    }
}
