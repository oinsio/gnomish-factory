package com.github.oinsio.gnomish.board

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.condition.ProviderConditionView
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.take.FeedSelection
import com.github.oinsio.gnomish.board.json.BoardJsonMapper
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR9, NFR-S1 of add-subscription-limit-gate, design D7, D17, D20 (single-owner row "The skip of a held
 * task"): the claim filter ({@link FeedSelection}) and the board's {@link EligibilityPolicy} ask one
 * held-task predicate over one folded view (an in-memory tracker; a law running {@code claude} and
 * declaring {@code acme}; account {@code team-a} for {@code claude}). A held task is skipped exactly
 * when the condition its held fact names is open and in force; otherwise it is returned work.
 */
class HeldTaskEligibilitySpec extends Specification {

    private static final Instant NOW = ConditionFixtures.NOW
    private static final int WIP_LIMIT = 1
    private static final ModelScope OPUS = new ModelScope(['opus'])

    private final VirtualClock clock = new VirtualClock(NOW)
    private final InMemoryTracker tracker = new InMemoryTracker()

    private static ConditionIdentity identity(String executor, String account, ModelScope scope) {
        new ConditionIdentity(new ConditionKey(executor, account), scope)
    }

    private static ReadyTask task(String id, ConditionIdentity heldBy) {
        new ReadyTask(new TaskRef(id), AbortFacts.none(), false, false, UntrustedText.tracker('title'),
                new ClaimFacts.None(), heldBy)
    }

    private void record(Map condition) {
        def ref = tracker.recordCondition(null, ConditionFixtures.record(condition), ConditionFixtures.TEXT)
        if (condition.calledHuman) {
            tracker.callHumanOnCondition(ref)
        }
        if (condition.closed) {
            tracker.closeCondition(ref)
        }
    }

    private ProviderConditionView view() {
        ProviderConditions conditions = FeedProviderConditions.over(tracker, ConditionFixtures.law(), [claude: 'team-a'], clock)
        conditions.read()
    }

    def "FR9, NFR-S1: the feed's selection and the board judge a held task by one predicate (#row)"() {
        given:
        recorded.each { record(it) }
        def held = task('github:o/r#1', heldBy)
        def fresh = task('github:o/r#2', null)
        def conditions = view()

        when: 'the feed grades the listing with its front at the WIP limit, and the board resolves the row'
        def candidates = new FeedSelection(Duration.ofMinutes(2), Duration.ofHours(1), WIP_LIMIT, new Random(0))
                .candidates([held, fresh], conditions, NOW, WIP_LIMIT)
        def reason = EligibilityPolicy.resolve(held,
                new EligibilityInputs(Duration.ofMinutes(2), Duration.ofHours(1), WIP_LIMIT, WIP_LIMIT, conditions), NOW)

        then: 'a held task is skipped by both; any other is returned work, a candidate outside the WIP limit'
        candidates*.ref() == (skipped ? [] : [held.ref()])
        reason == (skipped ? new EligibilityReason.Held(heldBy, resetsAt) : null)

        where:
        row | heldBy | recorded || skipped | resetsAt
        'held by an all-model condition in force' | identity('claude', 'team-a', ModelScope.ALL) | [[scope: ModelScope.ALL]] || true | NOW.plusSeconds(3600)
        'held by a family condition in force' | identity('claude', 'team-a', OPUS) | [[scope: OPUS]] || true | NOW.plusSeconds(3600)
        'held by a condition with no reset instant' | identity('claude', 'team-a', OPUS) | [[scope: OPUS, resetsAt: null]] || true | null
        'D17 risk note: a key with no open condition' | identity('claude', 'team-a', ModelScope.ALL) | [] || false | null
        'its condition was closed' | identity('claude', 'team-a', OPUS) | [[scope: OPUS, closed: true]] || false | null
        'its condition\'s time has come' | identity('claude', 'team-a', OPUS) | [
            [scope: OPUS, resetsAt: NOW.minus(ProviderConditions.MARGIN)]
        ] || false | null
        'D20: another limit of the key is in force, not its own' | identity('claude', 'team-a', OPUS) | [[scope: ModelScope.ALL]] || false | null
        'D20: a family limit is in force, the held one is not' | identity('claude', 'team-a', ModelScope.ALL) | [[scope: OPUS]] || false | null
        'D7: a condition of another account' | identity('claude', 'team-b', ModelScope.ALL) | [
            [account: 'team-b', scope: ModelScope.ALL]
        ] || false | null
        'an executor this factory\'s law does not declare' | identity('ghost', 'default', ModelScope.ALL) | [
            [executor: 'ghost', account: 'default', scope: ModelScope.ALL]
        ] || false | null
    }

    // FR9 of add-subscription-limit-gate: the board's Ready row of a held task names the condition and
    //     its reset instant, and the summary counts it held, never eligible now
    // Scenario: observability/tracker-board / A held task is annotated with its condition
    def "FR9: the board marks a held row with its condition and reset instant and leaves it out of eligible now"() {
        given: 'a condition in force for the opus family of claude under team-a, until T'
        record([scope: OPUS])
        def heldBy = identity('claude', 'team-a', OPUS)
        def resetsAt = NOW.plusSeconds(3600)

        when: 'the board is built over a held task and a fresh task, with room in the front'
        def model = BoardModel.build([
            task('github:o/r#1', heldBy),
            task('github:o/r#2', null)
        ], [], false, NOW,
        new EligibilityInputs(Duration.ofMinutes(2), Duration.ofHours(1), 0, WIP_LIMIT, view()))
        def heldRow = model.readyRows()[0]

        then: 'the held row names executor, account, model scope and T; the fresh row is eligible'
        heldRow.eligibilityReason() == new EligibilityReason.Held(heldBy, resetsAt)
        BoardLabels.eligibilityAnnotation(heldRow.eligibilityReason()) ==
                "held by claude under account team-a (opus) until ${resetsAt}".toString()
        model.readyRows()[1].eligibilityReason() == null

        and: 'the summary counts the held row under held, not eligible now'
        model.summary() == new ReadySummary(2, 1, 0, 0, 0, 1)
    }

    // FR9 of add-subscription-limit-gate, D6: a called human holds until closed, whatever reset it names
    // Scenario: observability/tracker-board / A held task whose condition called a human has no deadline
    def "FR9, D6: a task held by a condition that called a human is held until a human closes it, with no deadline"() {
        given: 'a condition of the opus family that has called a human and still names a reset instant'
        record([scope: OPUS, strikes: 3, calledHuman: true])
        def heldBy = identity('claude', 'team-a', OPUS)
        when:
        def model = BoardModel.build([task('github:o/r#1', heldBy)], [], false, NOW,
        new EligibilityInputs(Duration.ofMinutes(2), Duration.ofHours(1), 0, WIP_LIMIT, view()))
        def heldRow = model.readyRows()[0]
        then:
        heldRow.eligibilityReason() == new EligibilityReason.Held(heldBy, null)
        BoardLabels.eligibilityAnnotation(heldRow.eligibilityReason()) ==
                'held by claude under account team-a (opus) until a human closes its condition task'
        new BoardJsonMapper().toDto(model).ready().rows()[0].eligibility().deadline() == null
    }

    // FR9 of add-subscription-limit-gate: a held fact whose condition is not in force for this factory
    //     leaves no held annotation; the row is returned work, eligible with the front at the WIP limit
    // Scenario: observability/tracker-board / A task held by a condition no longer in force is eligible
    def "FR9: the board shows a task whose condition is #row as an eligible returned row"() {
        given:
        record(condition)
        def heldBy = identity('claude', account, OPUS)

        when: 'the board is built with the front at the WIP limit'
        def model = BoardModel.build([
            task('github:o/r#1', heldBy),
            task('github:o/r#2', null)
        ], [], false, NOW,
        new EligibilityInputs(Duration.ofMinutes(2), Duration.ofHours(1), WIP_LIMIT, WIP_LIMIT, view()))
        def heldRow = model.readyRows()[0]

        then: 'no held annotation, marked returned, and outside the WIP limit the fresh row meets'
        heldRow.eligibilityReason() == null
        BoardLabels.eligibilityAnnotation(heldRow.eligibilityReason()) == null
        heldRow.returned()
        model.readyRows()[1].eligibilityReason() == new EligibilityReason.WipHeld()
        model.summary() == new ReadySummary(2, 1, 0, 0, 1, 0)

        where:
        row | account | condition
        'closed' | 'team-a' | [scope: OPUS, closed: true]
        'of another account' | 'team-b' | [account: 'team-b', scope: OPUS]
    }

    def "FR9: a task with no held fact is not held by a condition, even one covering every model; a fresh one is WIP-held"() {
        given:
        record([scope: ModelScope.ALL])
        def conditions = view()
        def fresh = task('github:o/r#2', null)

        expect: 'the board names the WIP limit for a fresh task with the front full, as the feed drops it'
        EligibilityPolicy.resolve(fresh,
                new EligibilityInputs(Duration.ofMinutes(2), Duration.ofHours(1), WIP_LIMIT, WIP_LIMIT, conditions), NOW) ==
                new EligibilityReason.WipHeld()
        new FeedSelection(Duration.ofMinutes(2), Duration.ofHours(1), WIP_LIMIT, new Random(0))
                .candidates([fresh], conditions, NOW, WIP_LIMIT).isEmpty()
    }

    def "FR9: a held task inside its abort backoff is reported in backoff first, as the feed filters backoff first"() {
        given:
        record([scope: ModelScope.ALL])
        def heldBy = identity('claude', 'team-a', ModelScope.ALL)
        def backedOff = new ReadyTask(new TaskRef('github:o/r#1'), new AbortFacts(1, NOW.minusSeconds(10)), false, false,
                UntrustedText.tracker('title'), new ClaimFacts.None(), heldBy)

        expect:
        EligibilityPolicy.resolve(backedOff,
                new EligibilityInputs(Duration.ofMinutes(2), Duration.ofHours(1), 0, WIP_LIMIT, view()), NOW) instanceof
                EligibilityReason.InBackoff
    }
}
