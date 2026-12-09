package com.github.oinsio.gnomish.adapter.tracker.github

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * GithubHeldFact (FR9, FR16 of add-subscription-limit-gate): the held fact of a parsed thread is the
 * newest held marker's condition while no claim followed it, and "a claim followed" is judged by the
 * claim's epoch — its comment id — so a claim the reaper deleted after it still counts, through the
 * epoch its tenure's writes were stamped with or its removal was scoped by; the held marker's own
 * tenure never clears it.
 *
 * <p>Implements FR9, FR16 of add-subscription-limit-gate.
 */
class GithubHeldFactSpec extends Specification {

    private static final ConditionIdentity KEY = new ConditionIdentity(new ConditionKey('claude', 'default'), ModelScope.ALL)
    private static final ConditionIdentity OTHER =
    new ConditionIdentity(new ConditionKey('claude', 'default'), new ModelScope(['fable']))
    private static final Instant AT = Instant.parse('2026-12-09T10:00:00Z')

    /** The held comment of every thread below: id 200, written in the tenure of claim 100. */
    private static final long HELD_ID = 200

    private static GithubClaimComment.Candidate comment(long id, GithubMarkerKind kind, Map fields = [:]) {
        def epoch = fields.epoch == null ? null : new ClaimEpoch(fields.epoch as long)
        def intent = fields.intent ?: (fields.scope == null ? null : kind.wireValue() + '@' + fields.scope)
        def identity = intent == null ? null : new GithubCommentIdentity('acme/widgets#50', intent as String)
        new GithubClaimComment.Candidate(id, AT, new ParsedMarker(kind, 'gnomish-factory-a1', AT, 1,
                UntrustedText.tracker(''), null, identity, epoch, fields.held as ConditionIdentity))
    }

    private static GithubClaimComment.Candidate held(long id = HELD_ID, ConditionIdentity key = KEY) {
        comment(id, GithubMarkerKind.HELD, [epoch: 100, scope: '100', held: key])
    }

    def "a thread with no held marker has no held fact"() {
        expect:
        GithubHeldFact.of([]) == null
        GithubHeldFact.of([
            comment(100, GithubMarkerKind.CLAIM)
        ]) == null
    }

    // FR9: the held fact survives everything its own tenure writes after it
    // Scenario: tracker/github-tracker / The removal of the marking claim keeps the held fact
    def "the held marker's condition is the fact while nothing after it names a later tenure (#label)"() {
        expect:
        GithubHeldFact.of([
            comment(100, GithubMarkerKind.CLAIM),
            held()
        ] + after) == KEY

        where:
        label | after
        'nothing after' | []
        'own removal' | [
            comment(300, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '100'])
        ]
        'own abort' | [
            comment(300, GithubMarkerKind.ABORT, [epoch: 100, scope: '100'])
        ]
        'claimless note' | [
            comment(300, GithubMarkerKind.NOTE, [scope: 'ffff1234'])
        ]
        'removal scoped by no epoch' | [
            comment(300, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '1x'])
        ]
        'removal with no identity' | [
            comment(300, GithubMarkerKind.STALE_CLAIM_REMOVED)
        ]
        'identity of another kind' | [
            comment(300, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '100'])
        ]
        'a scope equal to the held id' | [
            comment(300, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '200'])
        ]
    }

    // FR9: a later claim clears the fact, whether its comment is still there or the reaper took it
    // Scenario: tracker/github-tracker / A later claim clears the held fact after its comment is removed
    def "a claim after the held marker clears the fact (#label)"() {
        expect:
        GithubHeldFact.of([held()] + after) == null

        where:
        label | after
        'claim present' | [
            comment(300, GithubMarkerKind.CLAIM)
        ]
        'claim reaped' | [
            comment(250, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '100']),
            comment(400, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '300'])
        ]
        'claim gone, its park stamped' | [
            comment(400, GithubMarkerKind.PARK, [epoch: 300, scope: '300'])
        ]
    }

    def "the newest held marker is the one judged"() {
        expect:
        GithubHeldFact.of([
            held(),
            comment(300, GithubMarkerKind.CLAIM),
            held(400, OTHER)
        ]) == OTHER
        GithubHeldFact.of([held(), held(300, OTHER)]) == OTHER
    }

    def "a removal scope too long to be an epoch is no tenure"() {
        expect:
        GithubHeldFact.of([
            held(),
            comment(300, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '9' * 19])
        ]) == KEY
    }

    // The removal's scope is read back exactly as the writer composed it
    def "the scope of a removal reads back as the writer composed it, none from another kind's identity, and a claim it names clears the fact"() {
        given:
        def removal = comment(400, GithubMarkerKind.STALE_CLAIM_REMOVED, [scope: '300'])

        expect:
        GithubMarkerWriter.scopeOf(removal.marker()) == '300'
        GithubMarkerWriter.scopeOf(comment(400, GithubMarkerKind.STALE_CLAIM_REMOVED).marker()) == null
        GithubMarkerWriter.scopeOf(comment(400, GithubMarkerKind.STALE_CLAIM_REMOVED, [intent: 'abort@300']).marker()) == null
        GithubHeldFact.of([held(), removal]) == null
    }
}
