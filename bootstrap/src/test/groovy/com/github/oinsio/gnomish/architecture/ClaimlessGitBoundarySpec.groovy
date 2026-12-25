package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR5, M3 of fix-claim-epoch-fence: the tenure record has one owner, and a git layer built without
 * one stays in the commands that never claim.
 *
 * <p>The defect this gate exists for had a green build: the epoch-recording decorator was applied
 * in a Spring bean and the writers' book came from another, so every end-to-end fixture — which
 * assembles the commands by hand, bypassing both beans — stamped nothing and recorded nothing. No
 * spec could see the fence firing on every legitimate reclaim, because in specs no epoch ever
 * existed. A convention ("fixtures should build through the composition root") is what the seven
 * fixtures already violated; this is the whole-tree scan that says so out loud, the same shape and
 * placement {@link BaseHeadDefaultBoundarySpec} uses — {@code :bootstrap} is the one module that
 * sees every layer at once.
 *
 * <p>Two rules, from design D4 of the change:
 *
 * <ul>
 *   <li><b>Rule 1, production and fixture sources.</b> A claimless git layer ({@code
 *       ClaimEpochSource.NONE}) belongs only to the plain-{@code run} wiring and the claimless
 *       fixture, and a tenure record ({@code new ClaimEpochBook()}) is built only where the
 *       process's one book is built.
 *   <li><b>Rule 2, test sources.</b> {@code ClaimEpochSource.NONE} belongs only to specs that
 *       never claim, and no file may hold both a {@code TaskGit} bundle and a book of its own —
 *       the two-book assembly whose halves cannot agree.
 * </ul>
 *
 * <p>The allowlists are paths, not patterns: a file that stops being exempt is deleted from the
 * list, and a new claiming assembly is outside it by default. Each rule asserts the scan really
 * reached every file it allows, so a renamed or moved exemption fails loudly instead of widening
 * the gate silently.
 */
class ClaimlessGitBoundarySpec extends Specification {

    /** The three trees rule 1 governs: production wiring plus the shared fixture module. */
    private static final List<String> OWNED_MAIN_TREES = [
        'application/src/main/',
        'bootstrap/src/main/',
        'test-fixtures/src/main/',
    ]

    /** The two trees rule 2 governs; each adapter's own test tree is outside it (single components, never claims). */
    private static final List<String> OWNED_TEST_TREES = [
        'application/src/test/',
        'bootstrap/src/test/',
    ]

    /**
     * The claimless fixtures: the only production sources that still choose a tenureless git
     * layer. {@code TaskSeedFixture} and {@code SeededCloneFixture} build single git components
     * directly ({@code GitTaskRepository}, {@code GitAttemptPersistence}) with {@code
     * ClaimEpochSource.NONE} for adapters/git and application usage/status specs — outside the
     * owned test trees, single components, never claims — never a {@code TaskGit} bundle.
     *
     * <p>The plain-{@code run} wiring left this list when it stopped choosing: {@code
     * ContainerRunSupportFactory} and {@code ManualRunRunner} each take a {@code ClaimEpochSource}
     * parameter now, so the caller supplies the tenure and the type carries the constraint the
     * exemption used to. Their rows were kept by a reach check that asked only whether the path
     * still existed, which is the staleness this gate's own javadoc promises to catch.
     *
     * <p>Two rows hand the empty tenure to a tracker adapter rather than a git layer, since the
     * plugin SPI carries the tenure on one context (design D21 of
     * supervise-daemon-loops-and-embed-dashboard): {@code TrackerWiring.resolveReadOnly} builds the
     * reader {@code board} and {@code dashboard} use, which never claims (the claiming funnel,
     * {@code resolveTracker}, hands the bundle's book); and {@code FixedTrackerAdapterContext}
     * defaults the tenure to empty for the single-adapter specs of the adapter test trees, which
     * never claim through a bundle. Before D21 both spelled no token only because the tenureless
     * {@code create} overload picked the empty source inside the adapter.
     *
     * <p>{@code TaskGitFixture} left this list with F74 of tighten-spec-contract (design D12): its
     * writers can no longer be handed the empty source, since the git writers are built only by
     * {@code GitTaskBackend.taskGit} over the bundle's own book. Its claimless form is a bundle
     * whose book nothing fills, which stamps nothing for the same reason the empty source did.
     */
    private static final List<String> CLAIMLESS_PRODUCTION = [
        'application/src/main/java/com/github/oinsio/gnomish/app/TrackerWiring.java',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/adapter/git/SeededCloneFixture.groovy',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/adapter/git/TaskSeedFixture.groovy',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/FixedTrackerAdapterContext.groovy',
    ]

    /**
     * Where the process's one tenure record is built: the Spring bean, and the fixtures' stand-ins for
     * it — the bundle's, and the sweep ownership's (task 3.2 of harden-verification-integrity), which
     * builds no git layer and fills its book through the claim writer.
     */
    private static final List<String> BOOK_OWNERS = [
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ManualRunConfiguration.java',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/TaskGitFixture.groovy',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/sandboxlifecycle/OwnershipFixture.groovy',
    ]

    /**
     * The specs that legitimately drive a claimless git layer — every one of them dispositioned by
     * name in task 6.1 of fix-claim-epoch-fence, under design D3's rule: a spec that claims (drives
     * {@code take}, {@code serve}, or a tracker-backed resume) moves onto the bundle's tenure
     * record; a spec that never claims is listed here with the reason it never does.
     *
     * <p>Four reasons, and no others (the claimless branch readers of the kill-point worlds and
     * the mid-round push spec left with F74 of tighten-spec-contract: they build through
     * {@code TaskGitFixture} or {@code GitTaskBackend.taskGit} now and spell no empty source):
     *
     * <ul>
     *   <li><b>The read-only commands.</b> {@code status} and {@code usage} read a branch and write
     *       nothing; their specs seed one through a claimless writer on purpose, which is the
     *       distinction {@code TaskGitFixture.realClaimless()} exists to make. Only the specs that
     *       spell the token themselves are listed: {@code UsageCommandSpec} asks the fixture for
     *       the claimless variant by name and never names the source, so it needs no exemption.
     *   <li><b>Unit specs of the lease components.</b> {@code ClaimEpochBookSpec}, {@code
     *       ZombieFenceSpec} and {@code RevocationHandlerSpec} construct a source or a book as
     *       their SUBJECT, not as part of an assembly; so do the serve shutdown's specs ({@code
     *       ServeShutdownSpecBase}, {@code ServeShutdownWiringSpec}), whose empty book pins the
     *       shutdown's own rule that a beating slot is written under the epoch its beat captured
     *       (design D16 of harden-verification-integrity, task 3.5).
     *   <li><b>The plain-{@code run} and {@code run --resume} paths.</b> {@code gnomish run} claims
     *       nothing, so the container and git-mode runner specs and the run-mode resume specs
     *       drive writers that hold no tenure — the same shape the production {@code run} wiring
     *       has. The sandbox lifecycle E2E specs left this list with task 2.2 of
     *       harden-verification-integrity: a {@code tracked} box is refused without its tenure's
     *       epoch (design D14 as amended), so they drive a book that holds one, as a claimed
     *       task's does; {@code SandboxTransientFilesE2ESpec} brings up a
     *       {@code manual}-owned task environment the way {@code run} does, and so does
     *       {@code CredentialDeliverySpecBase} (of {@code ProgramCredentialDeliverySpec}), whose subject is a box's child environments,
     *       and {@code VerificationBoxWorld}, whose subject is the run's verification box (design D11
     *       of harden-verification-integrity, task 4.2), and {@code GuardRecordStreamWorld} (of
     *       {@code GuardRecordStreamContainerE2ESpec}), whose subject is the guard's record stream
     *       of a {@code manual}-owned round on a real daemon (design D3, D5 of
     *       fix-egress-denial-channel, task 9.1). {@code RoundTokenIdentitySpec} belongs here too: it
     *       drives the container-mode round adapters (round source, snapshot, persistence, resume
     *       re-verification) as a {@code run} wires them, and asserts the round's identity, not a
     *       claim's; so does {@code StateCommitStoppedBoxE2ESpec}, over the same persistence on a
     *       real daemon, which asserts the round's record (design D19 of
     *       harden-verification-integrity, task 4.2a), and {@code PendingCommitResumeSpec}, over the same adapters and a pending
     *       commit (design D21 of migrate-verify-to-executor-contract), and {@code AnswerReadIdentitySpec}, over the
     *       same adapters and a snapshot's answer file, which asserts the round's outcome (FR21, NFR-R5
     *       of extract-agent-round-runner). {@code ContainerContinuationMedium} too: the container medium of the identity
     *       specs of make-checkpoint-gate-durable (task 5.3) parks through the same round adapters
     *       and continues through {@code run --resume}, and asserts the continuation commit, not a
     *       claim. {@code KeptGuardDenialsStepSpec} too: it drives the container support's
     *       kept-box settlement as a {@code run} resume does, and asserts the denials commit and the
     *       box's removal, not a claim (design D16 of fix-egress-denial-channel), and so does
     *       {@code KeptGuardDenialsKillPointSpec}, the same settlement killed after each step of
     *       that decision's table and resumed by a fresh support (NFR-R4, task 8.4). {@code
     *       LifecycleEventWrites} too: it makes every lifecycle write through the real adapter of
     *       each medium and reads the subject and the anchor word, not a claim (FR1, FR2, task 2.5
     *       of fix-untruthful-operator-reports). {@code ContainerTerminalReconcileSpec} too: it drives
     *       the container run's terminal boundary over a clone whose refs cannot be read, and asserts
     *       the skipped reconcile, not a claim (FR12 of fix-torn-pair-read). {@code ContainerRecordedTaskSpec}
     *       too: it reads a task back as {@code run --resume} does, and asserts which commit the two
     *       documents come from (FR8 of the same change).
     *   <li><b>The board-reader discriminator.</b> {@code BoardReaderSplitFactory} builds no git
     *       layer and hands out no tenure: it only compares the context it receives with the empty
     *       source, the one fact that tells the embedded dashboard's reader from the claiming
     *       daemon (design D11 of supervise-daemon-loops-and-embed-dashboard), so the serve specs
     *       can break the page without touching the daemon's tracker. {@code
     *       ServeDashboardInstanceIdSpec} tells the two apart the same way, to record the id each
     *       was created under (design D14 as amended of harden-verification-integrity).
     * </ul>
     */
    private static final List<String> CLAIMLESS_SPECS = [
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/AnswerReadIdentitySpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/BoardReaderSplitFactory.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ServeDashboardInstanceIdSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerContinuationMedium.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerGitModeRunnerSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerModeResumeE2ESpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerRecordedTaskSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerResumeSpecBase.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerRunSupportSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerRunTerminationSweepSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerTerminalDriveSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ContainerTerminalReconcileSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/KeptGuardDenialsStepSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/KeptGuardDenialsKillPointSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/GitKillResumeSalvageCompletionSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ManualRunRunnerSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/PendingCommitResumeSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/RoundTokenIdentitySpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/StateCommitStoppedBoxE2ESpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/RoundFlowSpecBase.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/SandboxTransientFilesE2ESpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/CredentialDeliverySpecBase.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/VerificationBoxWorld.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/GuardRecordStreamWorld.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/adapter/git/LifecycleEventWrites.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/StatusCommandSpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/StatusInterruptedHonestySpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/StatusUsageReadOnlySpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/ZombieFenceSpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/lease/ClaimEpochBookSpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/take/RevocationHandlerSpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/serve/ServeShutdownSpecBase.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/ServeShutdownWiringSpec.groovy',
    ]

    /**
     * This gate's own sources: the rule, the spec that seeds it, and this file necessarily spell
     * every token, as the strings they scan for. Every whole-tree scan has to exempt itself;
     * naming the files rather than filtering by package keeps the exemption as narrow as the rest
     * of the allowlists.
     */
    private static final List<String> THIS_GATE = [
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/ClaimlessGitBoundarySpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/ClaimlessGitDetectorSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/ClaimlessGitRule.groovy',
    ]

    private static final String CLAIMLESS_SOURCE = ClaimlessGitRule.CLAIMLESS_SOURCE
    private static final String FRESH_BOOK = ClaimlessGitRule.FRESH_BOOK

    // FR5, M3: a claimless git layer outside the claimless commands is an assembly that claims and
    //     stamps nothing — the shape every end-to-end fixture had, and the reason the read-side
    //     fence could fire in production while every spec stayed green.
    // Scenario: lifecycle/task-branch-contract / A claimless git layer stays in the claimless commands
    def "FR5, M3: production and fixture sources build a claimless git layer only where nothing claims"() {
        given: 'every production and fixture source of the owned trees, comments stripped'
        def sources = RepoSourceTree.productionSources { path ->
            OWNED_MAIN_TREES.any { path.startsWith(it) }
        }

        and: 'the files each rule allows, and the files that break them'
        def reachedClaimless = ClaimlessGitRule.allowlistedSpelling(sources, CLAIMLESS_PRODUCTION, CLAIMLESS_SOURCE)
        def reachedOwners = ClaimlessGitRule.allowlistedSpelling(sources, BOOK_OWNERS, FRESH_BOOK)
        def claimlessOffenders = ClaimlessGitRule.offenders(sources, CLAIMLESS_SOURCE, CLAIMLESS_PRODUCTION)
        def bookOffenders = ClaimlessGitRule.offenders(sources, FRESH_BOOK, BOOK_OWNERS)

        expect: 'the scan really reached every allowlisted file'
        reachedClaimless == CLAIMLESS_PRODUCTION.toSet()
        reachedOwners == BOOK_OWNERS.toSet()

        and: 'no other production source builds a claimless git layer'
        claimlessOffenders.isEmpty()

        and: 'no other production source mints a tenure record of its own'
        bookOffenders.isEmpty()
    }

    // FR5, M3: a spec that claims must observe stamped commits and recorded epochs exactly as
    //     production does, so it builds through the owner; only a spec that never claims may hold
    //     a claimless layer, and no spec may hold a second book beside its bundle's.
    // Scenario: lifecycle/task-branch-contract / A claimless git layer stays in the claimless commands
    def "FR5, M3: test sources build through the owner unless they never claim"() {
        given: 'every test source of the owned trees, comments stripped'
        def sources = ownedTestSources()

        and: 'the files the rule allows, and the files that break it'
        def reachedClaimless = ClaimlessGitRule.allowlistedSpelling(sources, CLAIMLESS_SPECS, CLAIMLESS_SOURCE)
        def claimlessOffenders = ClaimlessGitRule.offenders(sources, CLAIMLESS_SOURCE, CLAIMLESS_SPECS)

        expect: 'the scan really reached every allowlisted file'
        reachedClaimless == CLAIMLESS_SPECS.toSet()

        and: 'no other spec builds a claimless git layer'
        claimlessOffenders.isEmpty()
    }

    // FR5, M3: two books in one file is the assembly whose halves cannot agree — the writers stamp
    //     from one record while the tracker fills the other, which is exactly how a fixture can
    //     look wired and still observe neither a stamp nor a live epoch.
    def "FR5, M3: no spec holds a tenure record beside the bundle it also builds"() {
        given: 'every test source of the owned trees, comments stripped'
        def sources = ownedTestSources()

        and: 'the files holding both a TaskGit bundle and a book of their own'
        def twoBookOffenders = twoBookFiles(sources)

        expect: 'none'
        twoBookOffenders.isEmpty()
    }

    /** Every test source rule 2 governs, minus this gate's own file. */
    private static List<File> ownedTestSources() {
        RepoSourceTree.testSources { path ->
            OWNED_TEST_TREES.any {
                path.startsWith(it)
            } && !THIS_GATE.contains(path)
        }
    }

    /** Every file that builds a bundle through the fixture AND mints a second tenure record beside it. */
    private static List<String> twoBookFiles(List<File> sources) {
        sources.findAll { file ->
            ClaimlessGitRule.spells(file, FRESH_BOOK) &&
            ClaimlessGitRule.spells(file, ClaimlessGitRule.BUNDLE_CONSTRUCTION)
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()
    }
}
