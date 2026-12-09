package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo

import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * GithubIssues' listing (FR16, NFR-P1 of add-subscription-limit-gate): the open issues wearing one
 * label, through List Issues and the conditional-request cache, pull requests left out, each
 * issue's title and body minted as tracker text; a non-2xx answer is a feed failure.
 *
 * Implements FR16, NFR-P1 of add-subscription-limit-gate.
 */
class GithubIssuesListSpec extends GithubIssuesWireMockSpecification {

    private static final String CONDITION_URL =
    '/repos/acme/widgets/issues?state=open&labels=gnomish%3Acondition&sort=created&direction=asc&per_page=100'

    def "FR16: lists the open issues of the label, oldest first, with title, body and labels"() {
        given:
        stubList(200, '''[
            {"number":3,"title":"Held: claude","body":"record one","labels":[{"name":"gnomish:condition"},{"name":"gnomish:needs-human"}]},
            {"number":5,"title":"A PR","body":"x","labels":[{"name":"gnomish:condition"}],"pull_request":{"url":"u"}},
            {"number":9,"title":"Held: codex","body":null,"labels":[]}
        ]''')

        when:
        def entries = issues().listOpen('gnomish:condition')

        then:
        entries == [
            new GithubIssueEntry(3, UntrustedText.tracker('Held: claude'), UntrustedText.tracker('record one'),
            [
                'gnomish:condition',
                'gnomish:needs-human'
            ]),
            new GithubIssueEntry(9, UntrustedText.tracker('Held: codex'), UntrustedText.tracker(''), []),
        ]
        wireMock.verify(1, getRequestedFor(urlEqualTo(CONDITION_URL)))
    }

    def "FR16: an issue with no title, body or labels fields reads as empty"() {
        given:
        stubList(200, '[{"number":4}]')

        expect:
        issues().listOpen('gnomish:condition') ==
                [
                    new GithubIssueEntry(4, UntrustedText.tracker(''), UntrustedText.tracker(''), [])
                ]
    }

    def "FR16: a label with no open issue lists nothing"() {
        given:
        stubList(200, '[]')

        expect:
        issues().listOpen('gnomish:condition').isEmpty()
    }

    def "NFR-P1: an unchanged listing is a free 304 reusing the cached answer"() {
        given:
        wireMock.stubFor(get(urlEqualTo(CONDITION_URL))
                .inScenario('list').whenScenarioStateIs('Started')
                .willReturn(aResponse().withStatus(200).withHeader('ETag', '"c1"').withBody('[{"number":3,"title":"t","body":"b"}]'))
                .willSetStateTo('cached'))
        wireMock.stubFor(get(urlEqualTo(CONDITION_URL))
                .inScenario('list').whenScenarioStateIs('cached')
                .willReturn(aResponse().withStatus(304)))
        def owner = issues()
        def first = owner.listOpen('gnomish:condition')

        when:
        def second = owner.listOpen('gnomish:condition')

        then:
        second == first
        second*.number() == [3]
        wireMock.verify(getRequestedFor(urlEqualTo(CONDITION_URL)).withHeader('If-None-Match', equalTo('"c1"')))
    }

    def "FR16: a listing answered #status is a feed failure"() {
        given:
        stubList(status, '{"message":"no"}')

        when:
        issues().listOpen('gnomish:condition')

        then:
        def e = thrown(GithubFeedQueryException)
        e.message == "Failed to list open gnomish:condition issues of acme/widgets: HTTP ${status}".toString()

        where:
        status << [401, 403, 404, 410, 422, 500]
    }

    def "FR16: an unreadable listing is a feed failure"() {
        given:
        stubList(200, 'not json')

        when:
        issues().listOpen('gnomish:condition')

        then:
        thrown(GithubFeedQueryException)
    }

    private void stubList(int status, String answer) {
        wireMock.stubFor(get(urlEqualTo(CONDITION_URL)).willReturn(aResponse().withStatus(status).withBody(answer)))
    }
}
