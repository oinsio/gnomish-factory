package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.patch
import static com.github.tomakehurst.wiremock.client.WireMock.post
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import static com.github.tomakehurst.wiremock.http.Fault.CONNECTION_RESET_BY_PEER

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.TrackerUnavailableException
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubHttpException
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import java.time.Instant
import spock.lang.Specification

/**
 * The answers of GitHub that the condition calls of {@link GithubTracker} decide on (task 7.3, FR16,
 * D16 of add-subscription-limit-gate), each stubbed: a close answered open is a failed write, the
 * needs-human label is added to the condition issue, and a transport failure of any condition call
 * is the port's retryable outage. A rewrite's answers are {@link GithubConditionRewriteAnswerSpec}'s.
 */
class GithubTrackerConditionCallsSpec extends Specification implements GithubTrackerWireMockFixture {

    private static final ConditionRecord RECORD = new ConditionRecord(
    new ConditionKey('claude', 'default'), 'quota', ModelScope.ALL, null, 0, 'inst-1', Instant.EPOCH)
    private static final ConditionText TEXT = new ConditionText('held', 'close it')

    private ConditionRef condition() {
        new ConditionRef(GithubTaskId.build(wireMock.baseUrl(), 'acme', 'widgets', 7).canonicalId())
    }

    def "FR10: a close GitHub answers with an open issue is a failed write"() {
        given:
        wireMock.stubFor(patch(urlEqualTo('/repos/acme/widgets/issues/7'))
                .willReturn(aResponse().withStatus(200).withBody('{"number":7,"state":"open"}')))

        when:
        newTracker().closeCondition(condition())

        then:
        def e = thrown(GithubStateWriteException)
        e.message.contains(condition().id())
    }

    def "FR10: a close of an issue that is gone changes nothing and succeeds"() {
        given:
        wireMock.stubFor(patch(urlEqualTo('/repos/acme/widgets/issues/7')).willReturn(aResponse().withStatus(410)))

        when:
        newTracker().closeCondition(condition())

        then:
        noExceptionThrown()
    }

    def "FR11: calling a human adds the needs-human label to the condition issue"() {
        given:
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues/7/labels'))
                .willReturn(aResponse().withStatus(200).withBody('[]')))

        when:
        newTracker().callHumanOnCondition(condition())

        then:
        wireMock.verify(1, postRequestedFor(urlEqualTo('/repos/acme/widgets/issues/7/labels'))
                .withRequestBody(equalToJson('{"labels":["gnomish:needs-human"]}')))
    }

    // FR18 of harden-task-branch-contract, carried to the condition calls: an exhausted transport
    //     is the port's retryable outage, the cause kept
    def "FR16: a transport failure of #operation is a retryable tracker outage"() {
        given:
        wireMock.stubFor(get(urlPathEqualTo('/repos/acme/widgets/issues'))
                .willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)))
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues'))
                .willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)))
        wireMock.stubFor(patch(urlEqualTo('/repos/acme/widgets/issues/7'))
                .willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)))
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues/7/labels'))
                .willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)))

        when:
        call(newTracker(), condition())

        then:
        def failure = thrown(GithubTransportException)
        failure instanceof TrackerUnavailableException
        failure.cause instanceof GithubHttpException

        where:
        operation | call
        'listConditions' | { GithubTracker t, ConditionRef c ->
            t.listConditions()
        }
        'recordCondition (create)' | { GithubTracker t, ConditionRef c ->
            t.recordCondition(null, RECORD, TEXT)
        }
        'recordCondition (rewrite)' | { GithubTracker t, ConditionRef c ->
            t.recordCondition(c, RECORD, TEXT)
        }
        'closeCondition' | { GithubTracker t, ConditionRef c ->
            t.closeCondition(c)
        }
        'callHumanOnCondition' | { GithubTracker t, ConditionRef c ->
            t.callHumanOnCondition(c)
        }
    }

    def "FR16: the issue-level owner names its repository and mints an issue's canonical id"() {
        given:
        def client = new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())), 'tok')
        def issues = new GithubIssues(new GithubConditionalRequestCache(client), new GithubRepoRef('acme', 'widgets'))

        expect:
        issues.repo() == new GithubRepoRef('acme', 'widgets')
        issues.idOf(7).canonicalId() == condition().id()
        issues.idOf(7).issueNumber() == 7
    }
}
