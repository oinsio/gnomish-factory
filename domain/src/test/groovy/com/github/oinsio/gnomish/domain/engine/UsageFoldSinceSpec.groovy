package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import java.time.Instant
import spock.lang.Specification

/**
 * FR5, NFR-R2 of fix-untruthful-operator-reports (design D2): {@link UsageFold#since} is the
 * difference of two snapshots of one task, the inverse of the fold, and refuses a later snapshot
 * that does not extend the earlier one.
 */
class UsageFoldSinceSpec extends Specification {

    static final TokenUsage A = new TokenUsage(1, 2, 3, 4)
    static final TokenUsage B = new TokenUsage(10, 20, 30, 40)
    static final TokenUsage ZERO = new TokenUsage(0, 0, 0, 0)

    static RoundToken token(int n) {
        RoundToken.of(String.format('%040x', n + 1))
    }

    static AttemptRecord round(int n, List<ParticipantUsage> usage) {
        AttemptRecords.identified(AttemptRecords.TASK_ID, AttemptRecords.STAGE, token(n), n,
                AttemptRecord.Result.PASSED, Instant.EPOCH, [], usage, [], Stop.none())
    }

    static ParticipantUsage transform(Map<String, ModelUsage> byModel) {
        Participants.transform('claude', new ExecutorUsage(null, [], byModel))
    }

    static ModelUsage priced(TokenUsage tokens, String cost) {
        new ModelUsage(tokens, new BigDecimal(cost))
    }

    static UsageSnapshot snapshot(Map byRole, String priced, Map unpriced, boolean complete, int rounds) {
        new UsageSnapshot(byRole, new UsageCost(new BigDecimal(priced), unpriced, complete), rounds, null)
    }

    def "FR5: a snapshot less itself is empty, through its own token, whether its cost is complete or not"() {
        expect:
        UsageFold.since(s, s) == new UsageSnapshot([:], new UsageCost(BigDecimal.ZERO.setScale(2), [:], true), 0, s.through())

        where:
        s << [
            UsageFold.fold(UsageSnapshot.EMPTY, round(0, [
                transform(['m': priced(A, '0.25')])
            ])),
            UsageFold.fold(
            UsageFold.fold(UsageSnapshot.EMPTY, round(0, [
                transform(['m': priced(A, '0.25')])
            ])),
            round(1, [
                Participants.verdict('claude', 0, Unpriced.of(['j': B]))
            ]))
        ]
    }

    def "FR5: the empty snapshot less itself is the empty snapshot, and anything since the empty one is itself"() {
        given:
        def folded = UsageFold.fold(UsageSnapshot.EMPTY, round(0, [
            transform(['m': priced(A, '0.25')])
        ]))

        expect:
        UsageFold.since(UsageSnapshot.EMPTY, UsageSnapshot.EMPTY) == UsageSnapshot.EMPTY
        UsageFold.since(UsageSnapshot.EMPTY, folded) == folded
    }

    def "FR5, NFR-R2: a round folded onto a snapshot is exactly what the later snapshot holds beyond it"() {
        given: 'a task that spent on two roles and two models before the pickup'
        def before = UsageFold.foldAll([
            round(0, [
                transform(['a': priced(A, '0.25'), 'b': priced(B, '0.50')])
            ]),
            round(1, [
                Participants.verdict('claude', 0, ['j': priced(A, '0.25')])
            ])
        ])
        def pickup = round(2, [
            transform(['a': priced(B, '0.50'), 'c': priced(A, '0.25')]),
            Participants.verdict('claude', 0, ['j': priced(A, '0.25')])
        ])

        expect: 'the model the round did not report is dropped, the new one kept, the shared ones less the past'
        UsageFold.since(before, UsageFold.fold(before, pickup)) == UsageFold.fold(UsageSnapshot.EMPTY, pickup)
    }

    def "NFR-R2: an incomplete cost stays incomplete, its unpriced tokens less the earlier ones"() {
        given:
        def before = UsageFold.fold(UsageSnapshot.EMPTY,
                round(0, [
                    transform(['a': priced(A, '0.25')]),
                    Participants.verdict('claude', 0, Unpriced.of(['j': A]))
                ]))
        def pickup = round(1, [
            transform(['a': priced(A, '0.25')]),
            Participants.verdict('claude', 0, Unpriced.of(['j': B]))
        ])

        when:
        def since = UsageFold.since(before, UsageFold.fold(before, pickup))

        then:
        since == UsageFold.fold(UsageSnapshot.EMPTY, pickup)
        !since.cost().complete()
        since.cost().unpricedTokens() == [(ExecutorRole.VERDICT): ['j': B]]

        and: 'a pickup that only adds priced rounds to an already incomplete cost is still incomplete'
        !UsageFold.since(before, UsageFold.fold(before, round(1, [
            transform(['a': priced(A, '0.25')])
        ]))).cost().complete()
    }

    def "NFR-R2: a later snapshot that #shape is refused"() {
        given:
        def before = snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 2)

        when:
        UsageFold.since(before, after)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'UsageFold.since: the later snapshot does not extend the earlier: ' + reason

        where:
        shape | after || reason
        'has fewer rounds' | snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 1) || 'it has 1 rounds, fewer than 2'
        'has a smaller priced sum' | snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.49', [(ExecutorRole.VERDICT): ['j': B]], false, 3) || 'its priced sum is smaller'
        'regains completeness' | snapshot([(ExecutorRole.TRANSFORM): ['m': B], (ExecutorRole.VERDICT): ['j': B]], '0.50', [:], true, 3) || 'its cost regained completeness'
        'drops a model' | snapshot([(ExecutorRole.TRANSFORM): ['n': B]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 3) || "its tokens of TRANSFORM name no model 'm'"
        'drops a role' | snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [(ExecutorRole.DECISION): ['j': B]], false, 3) || "its unpriced tokens of VERDICT name no model 'j'"
        'has fewer input tokens' | snapshot([(ExecutorRole.TRANSFORM): ['m': new TokenUsage(9, 20, 30, 40)]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 3) || "its tokens of TRANSFORM 'm' are smaller"
        'has fewer output tokens' | snapshot([(ExecutorRole.TRANSFORM): ['m': new TokenUsage(10, 19, 30, 40)]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 3) || "its tokens of TRANSFORM 'm' are smaller"
        'has fewer cache-creation tokens' | snapshot([(ExecutorRole.TRANSFORM): ['m': new TokenUsage(10, 20, 29, 40)]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 3) || "its tokens of TRANSFORM 'm' are smaller"
        'has fewer cache-read tokens' | snapshot([(ExecutorRole.TRANSFORM): ['m': new TokenUsage(10, 20, 30, 39)]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 3) || "its tokens of TRANSFORM 'm' are smaller"
        'has fewer unpriced tokens' | snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [(ExecutorRole.VERDICT): ['j': A]], false, 3) || "its unpriced tokens of VERDICT 'j' are smaller"
        'adds tokens without a round' | snapshot([(ExecutorRole.TRANSFORM): ['m': B, 'n': A]], '0.50', [(ExecutorRole.VERDICT): ['j': B]], false, 2) || 'it holds usage beyond the earlier snapshot without a round'
        'adds unpriced tokens without a round' | snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [(ExecutorRole.VERDICT): ['j': B, 'k': A]], false, 2) || 'it holds usage beyond the earlier snapshot without a round'
        'adds cost without a round' | snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.75', [(ExecutorRole.VERDICT): ['j': B]], false, 2) || 'it holds usage beyond the earlier snapshot without a round'
    }

    def "NFR-R2: a later snapshot equal in every count but one more round is a round that spent nothing"() {
        given:
        def before = snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [:], true, 2)

        expect:
        UsageFold.since(before, snapshot([(ExecutorRole.TRANSFORM): ['m': B]], '0.50', [:], true, 3)) ==
        snapshot([:], '0.00', [:], true, 1)
        UsageFold.since(snapshot([(ExecutorRole.TRANSFORM): ['m': ZERO]], '0', [:], true, 0),
        snapshot([(ExecutorRole.TRANSFORM): ['m': ZERO]], '0', [:], true, 0)).byRole() == [:]
    }
}
