package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The held marker on the wire (FR9, FR16, NFR-P1 of add-subscription-limit-gate): {@code markHeld}
 * posts one structural comment of the held kind whose human text is the note, scoped and stamped by
 * the caller's tenure, and moves no label; the ready query names the condition of a task whose
 * newest held marker no claim follows, from the comments read it already makes.
 *
 * <p>Implements FR9, FR16, NFR-P1 of add-subscription-limit-gate.
 */
class GithubHeldMarkerWireSpec extends Specification implements GithubTrackerWireMockFixture {

    private static final ConditionIdentity KEY =
    new ConditionIdentity(new ConditionKey('claude', 'default'), new ModelScope(['fable']))
    private static final String NOTE = 'held by claude/default until 2026-12-09T15:00:00Z'
    private static final String COMMENTS = "/repos/acme/widgets/issues/50/comments"
    private static final String FEED =
    '/repos/acme/widgets/issues?state=open&labels=gnomish%3Aready&sort=created&direction=asc&per_page=100'

    private String postedBody() {
        def request = wireMock.findAll(postRequestedFor(urlEqualTo(COMMENTS))).first()
        new ObjectMapper().readTree(request.bodyAsString).get('body').asText()
    }

    private void stubThread(List<String> bodies) {
        def payload = new ObjectMapper().writeValueAsString(bodies.withIndex().collect { body, i ->
            [id: 100 + i, body: body, created_at: '2026-12-09T10:00:00Z', updated_at: '2026-12-09T10:00:00Z']
        })
        wireMock.stubFor(get(urlEqualTo(COMMENTS + '?per_page=100'))
                .willReturn(aResponse().withStatus(200).withBody(payload)))
    }

    private static String rendered(GithubMarkerKind kind, ConditionIdentity held = null) {
        GithubMarker.render(
                GithubMarkerJson.fields(kind, 'gnomish-factory-a1', Instant.parse('2026-12-09T10:00:00Z'), null, null, null, held),
                'text')
    }

    // FR9, NFR-O2: a note, never a transition
    // Scenario: tracker/github-tracker / The held marker is one comment with the note
    def "markHeld posts one held comment whose human text is the note, and moves no label"() {
        given:
        stubComment()

        when:
        newTracker().markHeld(ref(), KEY, NOTE)

        then:
        wireMock.verify(1, postRequestedFor(urlEqualTo(COMMENTS)))
        def parsed = GithubMarker.parse(postedBody()).get()
        parsed.kind() == GithubMarkerKind.HELD
        parsed.held() == KEY
        parsed.humanText() == UntrustedText.tracker(NOTE)
        wireMock.verify(0, anyRequestedFor(urlMatching('.*/labels.*')))
    }

    // FR9, FR11 of harden-task-branch-contract: scoped and stamped by the caller's tenure
    def "the held marker is scoped and stamped by the tenure the caller holds"() {
        given:
        stubComment()
        def httpClient = new GithubHttpClient(
                GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())), 'tok', fastRetryConfig())
        ClaimEpochSource tenure = { String taskId ->
            Optional.of(new ClaimEpoch(1234))
        } as ClaimEpochSource
        def writer = new GithubMarkerWriter(new GithubCommentUpsert(httpClient), tenure, 'gnomish-factory-x7k2q1', new VirtualClock())

        when:
        def landedOn = writer.writeHeld(GithubTaskId.parse(ref().id()), KEY, NOTE)

        then: 'the write reports the comment it landed on'
        landedOn == 1
        def parsed = GithubMarker.parse(postedBody()).get()
        parsed.epoch() == new ClaimEpoch(1234)
        parsed.identity().intent() == 'held@1234'
        parsed.instance() == 'gnomish-factory-x7k2q1'
    }

    // FR9, NFR-P1: the fact rides the comments the listing already reads
    // Scenario: tracker/github-tracker / The held fact is read from the thread the listing already fetches
    def "the ready query names the condition of the newest held marker no claim follows, from one comments read"() {
        given:
        wireMock.stubFor(get(urlEqualTo(FEED)).willReturn(aResponse().withStatus(200)
                .withBody("""[{"number":${ISSUE_NUMBER},"title":"t","labels":[{"name":"gnomish:ready"}]}]""")))
        stubThread(thread)

        when:
        def entry = newTracker().listReady(10).first()

        then:
        entry.heldBy() == (expected ? KEY : null)
        wireMock.allServeEvents.size() == 2

        where:
        thread | expected
        [
            rendered(GithubMarkerKind.CLAIM),
            rendered(GithubMarkerKind.HELD, KEY)
        ] | true
        [
            rendered(GithubMarkerKind.HELD, KEY),
            rendered(GithubMarkerKind.CLAIM)
        ] | false
        [
            rendered(GithubMarkerKind.CLAIM)
        ] | false
    }
}
