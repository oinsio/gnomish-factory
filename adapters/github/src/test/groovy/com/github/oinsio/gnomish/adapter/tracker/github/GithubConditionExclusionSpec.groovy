package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching

import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import com.github.oinsio.gnomish.githubapi.LoopbackWireMock
import com.github.tomakehurst.wiremock.WireMockServer
import io.github.resilience4j.core.IntervalFunction
import io.github.resilience4j.retry.RetryConfig
import spock.lang.Specification

/**
 * An issue wearing the condition label is no task to any task reading of the GitHub adapter
 * (FR15, design D9 of add-subscription-limit-gate): the ready and open listings drop it by the
 * labels their own response carries, without reading its comments; the single-issue fetch reports
 * it gone without reading its comments; and a claim refuses it before writing anything. Every
 * reader asks the one predicate, {@link GithubStateLabels#isCondition}.
 *
 * <p>Implements FR15 of add-subscription-limit-gate.
 */
class GithubConditionExclusionSpec extends Specification {

    private static final String FEED = '/repos/acme/widgets/issues?state=open&labels=%s&sort=created&direction=asc&per_page=100'
    private static final String CONDITION = '{"name":"gnomish:condition"}'

    WireMockServer wireMock
    GithubConditionalRequestCache cache

    def setup() {
        wireMock = LoopbackWireMock.server()
        wireMock.start()
        def retry = RetryConfig.custom().maxAttempts(1).intervalFunction(IntervalFunction.of(10)).build()
        cache = new GithubConditionalRequestCache(
                new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())), 'tok', retry))
        wireMock.stubFor(get(urlMatching('/repos/acme/widgets/issues/[0-9]+/comments.*'))
                .willReturn(aResponse().withStatus(200).withBody('[]')))
    }

    def cleanup() {
        wireMock.stop()
    }

    // FR15, D9: a called human puts needs-human on the condition issue; the open listing drops it
    // Scenario: tracker/github-tracker / A condition issue with the needs-human label is not an open task
    def "FR15: the open query omits a condition issue wearing the needs-human label and reads none of its comments"() {
        given: 'one parked task and one condition issue a human was called on'
        stubFeed('gnomish%3Aworking', '[]')
        stubFeed('gnomish%3Aneeds-human',
                """[{"number":5,"labels":[{"name":"gnomish:needs-human"}]},
                    {"number":6,"labels":[{"name":"gnomish:needs-human"},${CONDITION}]}]""")
        wireMock.stubFor(get(urlEqualTo('/repos/acme/widgets/issues/5/comments?per_page=100'))
                .willReturn(aResponse().withStatus(200).withBody('[{"id":1,"updated_at":"2026-07-23T10:00:00Z","body":'
                + '"<!-- gnomish {\\"kind\\":\\"park\\",\\"instance\\":\\"a1\\",\\"at\\":\\"2026-07-23T10:00:00Z\\",'
                + '\\"version\\":1,\\"reason\\":\\"escalation\\"} -->\\nparked"}]')))

        when:
        def open = new GithubOpenQuery(cache, 'acme', 'widgets', FixtureSeeder.LABELS).listOpen()

        then: 'only the task is an open front'
        open*.ref()*.id() == [
            'github:localhost/acme/widgets#5'
        ]
        wireMock.verify(0, getRequestedFor(urlEqualTo('/repos/acme/widgets/issues/6/comments?per_page=100')))
    }

    // FR15: whatever state label a human puts on it, the ready listing drops it before any comment read
    // Scenario: tracker/github-tracker / A condition issue with the ready label is not a ready task
    def "FR15: the ready query omits a condition issue wearing the ready label, and it takes no place under the limit"() {
        given: 'a condition issue a human put the ready label on, older than the one ready task'
        stubFeed('gnomish%3Aready',
                """[{"number":3,"labels":[{"name":"gnomish:ready"},${CONDITION}]},
                    {"number":4,"labels":[{"name":"gnomish:ready"}]}]""")

        when:
        def ready = new GithubFeedQuery(cache, 'acme', 'widgets', FixtureSeeder.LABELS).listReady(1)

        then:
        ready*.ref()*.id() == [
            'github:localhost/acme/widgets#4'
        ]
        wireMock.verify(0, getRequestedFor(urlEqualTo('/repos/acme/widgets/issues/3/comments?per_page=100')))
    }

    // FR15 ("A condition task fetched as a task is gone"): whatever state label it also wears
    def "FR15: fetchTask reports an open condition issue as Gone with no reason, and reads none of its comments"() {
        given:
        stubIssue(8, """[{"name":"gnomish:working"},${CONDITION}]""")

        when:
        def task = fetcher().fetchTask(refFor(8))

        then:
        task.state() == new TrackerTaskState.Gone()
        wireMock.verify(0, getRequestedFor(urlEqualTo('/repos/acme/widgets/issues/8/comments?per_page=100')))
    }

    // FR15 ("A claim never acquires a condition task"): refused before the first write
    def "FR15: a claim of a condition issue is refused before any write, naming the reference"() {
        given:
        stubIssue(9, """[{"name":"gnomish:ready"},${CONDITION}]""")
        def ref = refFor(9)

        when:
        lease().claim(ref, 'gnomish-factory-a1')

        then:
        def refused = thrown(GithubClaimException)
        refused.message.contains(ref.id())
        refused.message.contains('condition issue')
        wireMock.verify(0, postRequestedFor(anyUrl()))
        wireMock.findAll(anyRequestedFor(anyUrl())).every {
            it.method.value() == 'GET'
        }
    }

    // FR15: the guard reads the issue; an issue without the condition label goes on to the label write
    def "FR15: a claim of an ordinary issue goes on to the working-label write after the read"() {
        given: 'an ordinary ready issue whose label write GitHub refuses, so the claim stops there'
        stubIssue(10, '[{"name":"gnomish:ready"}]')

        when:
        lease().claim(refFor(10), 'gnomish-factory-a1')

        then: 'the read admitted it and the write was attempted'
        thrown(GithubLabelOpsException)
        wireMock.verify(getRequestedFor(urlEqualTo('/repos/acme/widgets/issues/10')))
        wireMock.verify(postRequestedFor(urlEqualTo('/repos/acme/widgets/issues/10/labels')))
    }

    private void stubFeed(String encodedLabel, String body) {
        wireMock.stubFor(get(urlEqualTo(FEED.formatted(encodedLabel)))
                .willReturn(aResponse().withStatus(200).withBody(body)))
    }

    private void stubIssue(int number, String labels) {
        wireMock.stubFor(get(urlEqualTo("/repos/acme/widgets/issues/${number}"))
                .willReturn(aResponse().withStatus(200).withBody(
                        """{"number":${number},"title":"t","body":"b","state":"open","labels":${labels}}""")))
    }

    private GithubTaskFetcher fetcher() {
        new GithubTaskFetcher(cache, FixtureSeeder.LABELS, GithubDesignatorRules.none())
    }

    private GithubClaimLease lease() {
        def httpClient = cache.httpClient()
        new GithubClaimLease(httpClient, new GithubLabelOps(httpClient), new GithubIssueReader(cache),
                FixtureSeeder.LABELS, new VirtualClock())
    }

    private TaskRef refFor(int issueNumber) {
        new TaskRef(GithubTaskId.build(wireMock.baseUrl(), 'acme', 'widgets', issueNumber).canonicalId())
    }
}
