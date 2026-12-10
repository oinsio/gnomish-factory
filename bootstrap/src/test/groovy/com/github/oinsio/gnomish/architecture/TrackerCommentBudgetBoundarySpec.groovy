package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * NFR-R3, design D16 of add-decision-arbiter, the two single-owner rows "The tracker budget
 * backstop" and "The tracker comment fit": the comment budget has two owners, and the fixtures that
 * claim through a tracker they assemble by hand are named, the shape {@link ClaimlessGitBoundarySpec}
 * gives the tenure record.
 *
 * <ul>
 *   <li><b>The budget's readers.</b> {@code TrackerCommentLimit.BUDGET_CHARS} is read in production
 *       only by the fit ({@code TrackerCommentFit}), the backstop ({@code CommentBudgetTracker}) and
 *       the abort cause's own fit ({@code AbortCauseBudget}). A fourth reader is a fourth fitting
 *       rule — the round list's own budget, which the fit replaced, was one.
 *   <li><b>The backstop's construction.</b> {@code new CommentBudgetTracker(} is spelled in
 *       production only by {@code TrackerWiring}, the funnel a claiming command resolves its tracker
 *       through, so every writer of a real run is behind it.
 *   <li><b>The fixture path.</b> A test that hands a run a claiming tracker it built itself ({@code
 *       new EpochRecordingTracker(} over a fake) skips {@code TrackerWiring}, and with it the
 *       backstop: whatever such a fixture asserts about a tracker text, production would have cut
 *       first. The files that do so are listed with their reasons; a new one fails here, and goes
 *       through {@code TrackerWiring} (as {@code TakeCommandFixture} does) or joins the list with its
 *       reason.
 * </ul>
 *
 * <p>Every list is asserted exactly: a listed file that stops spelling its token fails as surely as
 * an unlisted file that starts.
 */
class TrackerCommentBudgetBoundarySpec extends Specification {

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/'

    private static final String BUDGET = 'TrackerCommentLimit.BUDGET_CHARS'
    private static final String BACKSTOP = 'new CommentBudgetTracker('
    private static final String HAND_BUILT = 'new EpochRecordingTracker('

    /** The production readers of the budget: the two owners and the abort cause's own fit. */
    private static final List<String> BUDGET_READERS = [
        APP + 'app/CommentBudgetTracker.java',
        APP + 'app/take/AbortCauseBudget.java',
        APP + 'status/TrackerCommentFit.java',
    ]

    /**
     * The test and fixture sources that build a claiming tracker by hand, each for a reason that
     * makes the backstop irrelevant to what it asserts:
     *
     * <ul>
     *   <li>{@code EpochRecordingTrackerSpec}, {@code EpochRecordingTrackerTenureSpec} — the
     *       decorator is their subject;
     *   <li>{@code TakeDispositionSpec}, {@code TakeResumeDivergenceSpec}, {@code UnsettledExitWorld}
     *       — they drive {@code TakeDisposition} directly over a mocked or in-memory tracker, with the
     *       recording decorator production wraps, to pin the tenure stamped on the branch; their
     *       tracker texts are a few lines, far under the budget;
     *   <li>{@code SplitTenureRecordSpec} — compiles assemblies that spell the decorator as text,
     *       its subject the tenure books;
     *   <li>{@code OwnershipFixture} — only claims, through the decorator, to fill a sweep's book;
     *       it writes no text;
     *   <li>{@code TrackerWiringOwnerBoundarySpec} and this spec — gates spelling the token they
     *       scan for.
     * </ul>
     */
    private static final List<String> HAND_BUILT_CLAIMING_TRACKERS = [
        'application/src/test/groovy/com/github/oinsio/gnomish/app/lease/EpochRecordingTrackerConditionSpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/lease/EpochRecordingTrackerSpec.groovy',
        'application/src/test/groovy/com/github/oinsio/gnomish/app/lease/EpochRecordingTrackerTenureSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/TakeDispositionSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/TakeResumeDivergenceSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/app/UnsettledExitWorld.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/SplitTenureRecordSpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/TrackerCommentBudgetBoundarySpec.groovy',
        'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/TrackerWiringOwnerBoundarySpec.groovy',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/sandboxlifecycle/OwnershipFixture.groovy',
    ]

    // NFR-R3, D16: the fit owner's row — the budget is read by the two owners and the abort cause.
    def "D16: only the fit, the backstop and the abort cause's fit read the comment budget"() {
        expect:
        spelling(productionSources(), BUDGET) == BUDGET_READERS
    }

    // NFR-R3, D16: the backstop owner's row — wired once, at the funnel.
    def "D16: only the tracker wiring builds the comment budget backstop"() {
        expect:
        spelling(productionSources(), BACKSTOP) == [
            APP + 'app/TrackerWiring.java'
        ]
    }

    // NFR-R3, D16: the fixture path — a run handed a hand-built claiming tracker skips the backstop.
    def "D16: the fixtures that hand a run a claiming tracker of their own are exactly the listed ones"() {
        given:
        def sources = RepoSourceTree.testSources {
            it.startsWith('application/src/test/') || it.startsWith('bootstrap/src/test/')
        } + RepoSourceTree.productionSources {
            it.startsWith('test-fixtures/src/main/')
        }

        expect: 'the scan reached both trees and the fixture module'
        [
            'application/src/test/',
            'bootstrap/src/test/',
            'test-fixtures/src/main/'
        ].every { tree ->
            sources.any { RepoSourceTree.relative(it).startsWith(tree) }
        }

        and:
        spelling(sources, HAND_BUILT) == HAND_BUILT_CLAIMING_TRACKERS.sort()
    }

    def "the detector reads code, not comments"() {
        expect:
        RepoSourceTree.stripComments('    // new CommentBudgetTracker( here\n').contains(BACKSTOP) == false
        RepoSourceTree.stripComments('    return new CommentBudgetTracker(adapter);\n').contains(BACKSTOP)
    }

    /** Every production source of every module, the shared fixture module's included. */
    private static List<File> productionSources() {
        RepoSourceTree.productionSources()
    }

    private static List<String> spelling(List<File> sources, String token) {
        sources.findAll { RepoSourceTree.code(it).contains(token) }
        .collect { RepoSourceTree.relative(it) }
        .sort()
    }
}
