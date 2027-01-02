package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.post
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import com.github.oinsio.gnomish.githubapi.LoopbackWireMock
import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock
import io.github.resilience4j.core.IntervalFunction
import io.github.resilience4j.retry.RetryConfig
import java.net.http.HttpResponse
import java.time.Instant
import spock.lang.Specification

/**
 * GithubDecisions (FR12, UX3 of add-tracker-port; design D9, D13):
 * {@code collectDecisions} returns every non-marker comment after the first
 * PARK-kind structural marker that follows the latest ACK-kind one, in posting
 * order (design D26 of add-signal-transitions);
 * {@code acknowledgeDecision} posts an ACK-kind structural comment naming
 * the decision text, anchoring future collection past it.
 *
 * Implements FR12 of add-tracker-port; FR10, FR11 of add-signal-transitions.
 */
class GithubDecisionsSpec extends Specification {

    WireMockServer wireMock

    def setup() {
        wireMock = LoopbackWireMock.server()
        wireMock.start()
        // The find half of the FR11 find-then-upsert primitive: every factory comment write reads
        // the thread first. Specs that need a populated thread add their own, more recent stub.
        wireMock.stubFor(
                get(WireMock.urlMatching('.*/comments\\?per_page=100'))
                .willReturn(aResponse()
                .withStatus(200).withBody('[]')))
    }

    def cleanup() {
        wireMock.stop()
    }

    private static RetryConfig fastRetryConfig() {
        RetryConfig.custom()
                .maxAttempts(2)
                .intervalFunction(IntervalFunction.of(10))
                // Matches everything rather than naming the adapter's package-private
                // GithubHttpUncheckedIOException (illegal cross-package access from this spec's
                // package, see FeedAutomatonOutageIntegrationSpec) -- harmless here since the only
                // exception this predicate ever actually sees is a real transport failure.
                .retryOnException({ true })
                .retryOnResult({ HttpResponse<?> r -> r.statusCode() >= 500 })
                .build()
    }

    private GithubDecisions newDecisions(String instanceId = 'gnomish-factory-x7k2q1') {
        def httpClient = new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())), 'tok', fastRetryConfig())
        new GithubDecisions(httpClient, markerWriter(httpClient, instanceId), new VirtualClock())
    }

    private TaskRef refFor(int issueNumber) {
        new TaskRef(GithubTaskId.build(wireMock.baseUrl(), 'acme', 'widgets', issueNumber).canonicalId())
    }

    private static void stubComments(WireMockServer wireMock, int issueNumber, String commentsJsonArray) {
        wireMock.stubFor(get(urlEqualTo("/repos/acme/widgets/issues/${issueNumber}/comments?per_page=100"))
                .willReturn(aResponse().withStatus(200).withBody(commentsJsonArray)))
    }

    def "no ack yet: every non-marker comment after the first park counts as a human reply"() {
        given:
        stubComments(wireMock, 30, '''
                [
                  {"id":1,"created_at":"2026-07-20T09:00:00Z","body":"<!-- gnomish {\\"kind\\":\\"claim\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T09:00:00Z\\",\\"version\\":1} -->\\n🤖 claimed"},
                  {"id":5,"created_at":"2026-07-20T09:01:00Z","body":"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T09:01:00Z\\",\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\n🤖 which approach?"},
                  {"id":2,"created_at":"2026-07-20T09:05:00Z","body":"Please use approach B instead."},
                  {"id":3,"created_at":"2026-07-20T09:06:00Z","body":"<!-- gnomish {\\"kind\\":\\"finish\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T09:06:00Z\\",\\"version\\":1} -->\\n🤖 finished"},
                  {"id":4,"created_at":"2026-07-20T09:07:00Z","body":"Actually go with C."}
                ]
                ''')
        def decisions = newDecisions()

        when:
        def replies = decisions.collectDecisions(refFor(30))

        then: 'both plain-text replies count, structural markers (claim/park/finish) are skipped, order preserved'
        replies == [
            new HumanReply('Please use approach B instead.', Instant.parse('2026-07-20T09:05:00Z')),
            new HumanReply('Actually go with C.', Instant.parse('2026-07-20T09:07:00Z')),
        ]
    }

    // Scenario: tracker/github-tracker / Decisions are collected only after the last ack
    def "ack consumes decisions: only replies to the park after the latest ack are returned"() {
        given:
        stubComments(wireMock, 31, '''
                [
                  {"id":9,"created_at":"2026-07-20T08:55:00Z","body":"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T08:55:00Z\\",\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\n🤖 which approach?"},
                  {"id":1,"created_at":"2026-07-20T09:00:00Z","body":"Old reply, already acted on."},
                  {"id":2,"created_at":"2026-07-20T09:01:00Z","body":"<!-- gnomish {\\"kind\\":\\"ack\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T09:01:00Z\\",\\"version\\":1} -->\\n🤖 acting on decision: Old reply, already acted on."},
                  {"id":4,"created_at":"2026-07-20T09:01:30Z","body":"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T09:01:30Z\\",\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\n🤖 which approach?"},
                  {"id":3,"created_at":"2026-07-20T09:02:00Z","body":"New reply after the ack."}
                ]
                ''')
        def decisions = newDecisions()

        when:
        def replies = decisions.collectDecisions(refFor(31))

        then:
        replies == [
            new HumanReply('New reply after the ack.', Instant.parse('2026-07-20T09:02:00Z'))
        ]
    }

    // D26 of add-signal-transitions: the anchor is a place in the thread, and only a marker the codec
    //     reads as a park holds it, the rule an ack follows too
    def "a comment is a reply only once the factory's own park marker stands before it: #shape"() {
        given:
        def rendered = GithubMarker.render(GithubMarkerKind.PARK, 'gnomish-factory-a', Instant.parse('2026-07-20T09:00:00Z'), 'which approach?', 'escalation')
        stubComments(wireMock, 37, '[' + [
            commentJson(1, 'an old remark'),
            commentJson(2, anchor.call(rendered)),
            commentJson(3, 'approach B')
        ].join(',') + ']')

        expect:
        newDecisions().collectDecisions(refFor(37))*.body() == collected

        where:
        shape | anchor || collected
        'the marker' | { String park -> park } || ['approach B']
        'a quoted marker' | { String park -> '> ' + park } || []
        'an unknown kind' | { String park ->
            park.replace('"park"', '"parked"')
        } || []
    }

    def "stale replies never resurface: nothing before the latest ack reappears, even past a later marker"() {
        given: 'an old decision was acked, then a new escalation posted a park marker with no new human reply'
        stubComments(wireMock, 32, '''
                [
                  {"id":9,"created_at":"2026-07-20T08:55:00Z","body":"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T08:55:00Z\\",\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\n🤖 which approach?"},
                  {"id":1,"created_at":"2026-07-20T09:00:00Z","body":"Old decision."},
                  {"id":2,"created_at":"2026-07-20T09:01:00Z","body":"<!-- gnomish {\\"kind\\":\\"ack\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T09:01:00Z\\",\\"version\\":1} -->\\n🤖 acting on decision: Old decision."},
                  {"id":3,"created_at":"2026-07-20T10:00:00Z","body":"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T10:00:00Z\\",\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\n🤖 new escalation report"}
                ]
                ''')
        def decisions = newDecisions()

        when:
        def replies = decisions.collectDecisions(refFor(32))

        then:
        replies.isEmpty()
    }

    def "collectDecisions is empty right after acknowledgeDecision, then picks up only the next human reply"() {
        given:
        stubComments(wireMock, 33, '''
                [
                  {"id":9,"created_at":"2026-07-20T08:55:00Z","body":"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"gnomish-factory-a\\",\\"at\\":\\"2026-07-20T08:55:00Z\\",\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\n🤖 which approach?"},
                  {"id":1,"created_at":"2026-07-20T09:00:00Z","body":"Use approach B."},
                  {"id":2,"created_at":"2026-07-20T09:05:00Z","body":"<!-- gnomish {\\"kind\\":\\"ack\\",\\"instance\\":\\"gnomish-factory-x7k2q1\\",\\"at\\":\\"2026-07-20T09:05:00Z\\",\\"version\\":1} -->\\n🤖 gnomish: acting on decision: Use approach B."}
                ]
                ''')
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues/33/comments'))
                .willReturn(aResponse().withStatus(201).withBody('{"id":2,"body":"whatever"}')))
        def decisions = newDecisions()

        when: 'the factory acknowledges the decision, then re-collects'
        decisions.acknowledgeDecision(refFor(33), 'Use approach B.')
        def replies = decisions.collectDecisions(refFor(33))

        then: 'nothing is left to collect: the ack anchors past the consumed reply'
        replies.isEmpty()
    }

    def "acknowledgeDecision posts a correctly-shaped ACK structural comment"() {
        given:
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues/34/comments'))
                .willReturn(aResponse().withStatus(201).withBody('{"id":99,"body":"whatever"}')))
        def decisions = newDecisions('gnomish-factory-x7k2q1')

        when:
        decisions.acknowledgeDecision(refFor(34), 'Use approach B.')

        then:
        wireMock.verify(postRequestedFor(urlEqualTo('/repos/acme/widgets/issues/34/comments'))
                .withRequestBody(WireMock.matchingJsonPath('$.body', WireMock.containing('"kind":"ack"')))
                .withRequestBody(WireMock.matchingJsonPath(
                        '$.body', WireMock.containing('"instance":"gnomish-factory-x7k2q1"')))
                .withRequestBody(WireMock.matchingJsonPath(
                        '$.body', WireMock.containing('acting on decision: Use approach B.'))))
    }

    // Scenario: tracker/github-tracker / Each answered decision gets its own acknowledge
    def "acknowledging two different decisions posts two acks, so no answered decision is collected twice"() {
        given: 'the thread already carries this tenure\'s ack of the first decision'
        def existing = GithubMarker.render(GithubMarkerKind.ACK, 'gnomish-factory-x7k2q1',
                Instant.parse('2026-07-20T09:05:00Z'),
                '🤖 gnomish: acting on decision: Use approach B.', null,
                GithubCommentIdentity.of(new GithubTaskId('', 'acme', 'widgets', 35),
                'ack@none.' + Integer.toHexString('Use approach B.'.hashCode())), null)
        stubComments(wireMock, 35, '[' + commentJson(7, existing) + ']')
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues/35/comments'))
                .willReturn(aResponse().withStatus(201).withBody('{"id":8,"body":"whatever"}')))

        when: 'a second, different decision is acknowledged in the same tenure'
        newDecisions().acknowledgeDecision(refFor(35), 'Actually, approach C.')

        then: 'it lands as its own comment rather than editing the first ack in place'
        wireMock.verify(1, postRequestedFor(urlEqualTo('/repos/acme/widgets/issues/35/comments')))
        wireMock.findAll(WireMock.patchRequestedFor(
                        urlEqualTo('/repos/acme/widgets/issues/comments/7'))).isEmpty()
    }

    // Scenario: tracker/github-tracker / Each answered decision gets its own acknowledge
    def "re-driving the same acknowledgment updates its own comment instead of duplicating (UX3)"() {
        given:
        def identity = GithubCommentIdentity.of(new GithubTaskId('', 'acme', 'widgets', 36),
                'ack@none.' + Integer.toHexString('Use approach B.'.hashCode()))
        def existing = GithubMarker.render(GithubMarkerKind.ACK, 'gnomish-factory-x7k2q1',
                Instant.parse('2026-07-20T09:05:00Z'),
                '🤖 gnomish: acting on decision: Use approach B.', null, identity, null)
        stubComments(wireMock, 36, '[' + commentJson(11, existing) + ']')
        wireMock.stubFor(WireMock.patch(urlEqualTo('/repos/acme/widgets/issues/comments/11'))
                .willReturn(aResponse().withStatus(200).withBody('{"id":11}')))

        when:
        newDecisions().acknowledgeDecision(refFor(36), 'Use approach B.')

        then:
        wireMock.verify(0, postRequestedFor(urlEqualTo('/repos/acme/widgets/issues/36/comments')))
        wireMock.verify(WireMock.patchRequestedFor(urlEqualTo('/repos/acme/widgets/issues/comments/11')))
    }

    private static String commentJson(long id, String body) {
        GithubCommentFixtures.commentJson(id, body, '2026-07-20T09:00:00Z')
    }

    private static GithubMarkerWriter markerWriter(GithubHttpClient httpClient, String instanceId) {
        new GithubMarkerWriter(new GithubCommentUpsert(httpClient), ClaimEpochSource.NONE, instanceId, new VirtualClock())
    }
}
