package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.patch
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.post
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant
import spock.lang.Specification

/**
 * How {@code recordCondition} on GitHub decides from the rewrite's own answer (task 7.6; FR5, FR16,
 * NFR-R2, design D16 of add-subscription-limit-gate), each answer stubbed: an issue answered open
 * keeps its reference and nothing is created; an issue answered closed, or answered {@code 404} or
 * {@code 410}, is followed in the same call by one create carrying the same record, whose issue's
 * reference is returned. No read of the issue precedes the rewrite. A reference that names no issue
 * of the configured repository is a reference this tracker does not know: it is never rewritten as
 * an issue of this repository, and a new issue is created.
 */
class GithubConditionRewriteAnswerSpec extends Specification implements GithubTrackerWireMockFixture {

    private static final ConditionRecord RECORD = new ConditionRecord(
    new ConditionKey('claude', 'default'), 'quota', new ModelScope(['opus']),
    Instant.parse('2026-12-09T15:00:00Z'), 1, 'inst-1', Instant.parse('2026-12-09T10:00:00Z'))
    private static final ConditionText TEXT = new ConditionText('held', 'close it')
    private static final String ISSUE_7 = '/repos/acme/widgets/issues/7'
    private static final String ISSUES = '/repos/acme/widgets/issues'

    private ConditionRef issue(int number) {
        new ConditionRef(GithubTaskId.build(wireMock.baseUrl(), 'acme', 'widgets', number).canonicalId())
    }

    private String rewriteBody() {
        GithubIssueJson.rewrite(new GithubIssueText(TEXT.title(), GithubConditionRecord.render(RECORD, TEXT.text())))
    }

    private String createBody() {
        GithubIssueJson.create(new GithubIssueText(TEXT.title(), GithubConditionRecord.render(RECORD, TEXT.text())),
                LABELS.condition())
    }

    private void stubCreateAnswering(int number) {
        wireMock.stubFor(post(urlEqualTo(ISSUES)).willReturn(aResponse().withStatus(201)
                .withBody("{\"number\":${number},\"state\":\"open\"}")))
    }

    // FR5, D16: the rewrite's answer reports the issue open, so the record is in the listed issue
    def "FR5: a rewrite answered open returns the same reference and creates nothing"() {
        given:
        wireMock.stubFor(patch(urlEqualTo(ISSUE_7))
                .willReturn(aResponse().withStatus(200).withBody('{"number":7,"state":"open"}')))
        stubCreateAnswering(8)

        when:
        def written = newTracker().recordCondition(issue(7), RECORD, TEXT)

        then:
        written == issue(7)
        wireMock.verify(1, patchRequestedFor(urlEqualTo(ISSUE_7)).withRequestBody(equalToJson(rewriteBody())))
        wireMock.findAll(postRequestedFor(urlEqualTo(ISSUES))).isEmpty()
    }

    // FR5, FR16, NFR-R2, D16: a closed issue or one that is gone is followed by a create in the same
    //     call, carrying the same record; the closed issue is not reopened and nothing is read first
    def "FR16: a rewrite answered #answer is followed by one create, and the new issue's reference is returned"() {
        given:
        wireMock.stubFor(patch(urlEqualTo(ISSUE_7)).willReturn(response))
        stubCreateAnswering(8)

        when:
        def written = newTracker().recordCondition(issue(7), RECORD, TEXT)

        then:
        written == issue(8)
        wireMock.verify(1, patchRequestedFor(urlEqualTo(ISSUE_7)).withRequestBody(equalToJson(rewriteBody())))
        wireMock.verify(1, postRequestedFor(urlEqualTo(ISSUES)).withRequestBody(equalToJson(createBody())))
        wireMock.findAll(patchRequestedFor(urlEqualTo(ISSUE_7))).every {
            !it.bodyAsString.contains('"state"')
        }
        wireMock.findAll(getRequestedFor(urlMatching('/repos/acme/widgets/issues.*'))).isEmpty()

        where:
        answer | response
        'closed' | aResponse().withStatus(200).withBody('{"number":7,"state":"closed"}')
        '404' | aResponse().withStatus(404).withBody('{"message":"Not Found"}')
        '410' | aResponse().withStatus(410).withBody('{"message":"This issue was deleted"}')
    }

    // FR16, D16: a reference naming no issue of the configured repository is not one this tracker
    //     knows: issue 7 of acme/widgets is never rewritten for it, and a new issue is created
    def "FR16: a record aimed at #shape creates an issue and rewrites none"() {
        given:
        stubCreateAnswering(8)

        when:
        def written = newTracker().recordCondition(new ConditionRef(ref.call(wireMock.baseUrl()) as String), RECORD, TEXT)

        then:
        written == issue(8)
        wireMock.findAll(patchRequestedFor(anyUrl())).isEmpty()
        wireMock.verify(1, postRequestedFor(urlEqualTo(ISSUES)).withRequestBody(equalToJson(createBody())))
        wireMock.findAll(anyRequestedFor(anyUrl())).size() == 1

        where:
        shape | ref
        'another repository' | { String api ->
            GithubTaskId.build(api, 'acme', 'gadgets', 7).canonicalId()
        }
        'another owner' | { String api ->
            GithubTaskId.build(api, 'other', 'widgets', 7).canonicalId()
        }
        'another host' | { String api ->
            GithubTaskId.build('https://ghe.example.com/api/v3', 'acme', 'widgets', 7).canonicalId()
        }
        'the default host' | { String api ->
            GithubTaskId.build('https://api.github.com', 'acme', 'widgets', 7).canonicalId()
        }
        'no canonical id' | { String api -> 'condition-7' }
    }
}
