package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import static com.github.tomakehurst.wiremock.client.WireMock.patch
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.post
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import static com.github.tomakehurst.wiremock.http.Fault.CONNECTION_RESET_BY_PEER

import com.github.oinsio.gnomish.app.port.tracker.TrackerUnavailableException
import com.github.oinsio.gnomish.githubapi.GithubHttpException

/**
 * GithubIssues' writes (FR16; design D16 of add-subscription-limit-gate): the create, the rewrite
 * and the close send exactly the documented call; a rewrite and a close report the issue's state
 * from their own answer, and a 404 or 410 as no such issue; every other status is a retryable
 * tracker outage, never a silent success.
 *
 * Implements FR16 of add-subscription-limit-gate.
 */
class GithubIssuesWriteSpec extends GithubIssuesWireMockSpecification {

    private static final String ISSUES = '/repos/acme/widgets/issues'
    private static final String ISSUE_7 = '/repos/acme/widgets/issues/7'
    private static final GithubIssueText TEXT = new GithubIssueText('Held: claude, default', 'record\n\nClose me.')

    def "FR16: create posts the title, the body and the one label, and returns the new number"() {
        given:
        wireMock.stubFor(post(urlEqualTo(ISSUES)).willReturn(aResponse().withStatus(201).withBody('{"number":31,"state":"open"}')))

        when:
        def number = issues().create(TEXT, 'gnomish:condition')

        then:
        number == 31
        wireMock.verify(1, postRequestedFor(urlEqualTo(ISSUES))
                .withHeader('Content-Type', equalTo('application/json'))
                .withRequestBody(equalToJson('{"title":"Held: claude, default","body":"record\\n\\nClose me.","labels":["gnomish:condition"]}')))
    }

    def "FR16: a create answered #status is a retryable tracker outage"() {
        given:
        wireMock.stubFor(post(urlEqualTo(ISSUES)).willReturn(aResponse().withStatus(status).withBody('{"message":"no"}')))

        when:
        issues().create(TEXT, 'gnomish:condition')

        then:
        def e = thrown(GithubStateWriteException)
        e instanceof TrackerUnavailableException
        e.message == "Failed to create an issue in acme/widgets: HTTP ${status}".toString()

        where:
        status << [401, 403, 404, 410, 422, 500]
    }

    def "FR16: a created issue whose answer names no number is a write failure: #answer"() {
        given:
        wireMock.stubFor(post(urlEqualTo(ISSUES)).willReturn(aResponse().withStatus(201).withBody(answer)))

        when:
        issues().create(TEXT, 'gnomish:condition')

        then:
        def e = thrown(GithubStateWriteException)
        e.message.startsWith('Created an issue in acme/widgets, but its answer is unreadable: ')

        where:
        answer << [
            '{"state":"open"}',
            '{"number":"31"}',
            'not json'
        ]
    }

    def "FR16: a rewrite patches the title and the body and nothing else"() {
        given:
        stubPatch(200, '{"number":7,"state":"open"}')

        when:
        issues().rewrite(7, TEXT)

        then:
        wireMock.verify(1, patchRequestedFor(urlEqualTo(ISSUE_7))
                .withHeader('Content-Type', equalTo('application/json'))
                .withRequestBody(equalToJson('{"title":"Held: claude, default","body":"record\\n\\nClose me."}')))
    }

    def "D16: a #verb reports the state its own answer names: #state"() {
        given:
        stubPatch(200, "{\"number\":7,\"state\":\"${state}\"}")

        expect:
        write(verb) == expected

        where:
        verb | state || expected
        'rewrite' | 'open' || GithubIssueWrite.OPEN
        'rewrite' | 'closed' || GithubIssueWrite.CLOSED
        'close' | 'closed' || GithubIssueWrite.CLOSED
        'close' | 'open' || GithubIssueWrite.OPEN
    }

    def "D16: a #verb answered #status reports no such issue"() {
        given:
        stubPatch(status, '{"message":"Not Found"}')

        expect:
        write(verb) == GithubIssueWrite.NO_SUCH_ISSUE

        where:
        [verb, status] << [
            ['rewrite', 'close'],
            [404, 410]
        ].combinations()
    }

    def "FR16: a #verb answered #status is a retryable tracker outage"() {
        given:
        stubPatch(status, '{"message":"no"}')

        when:
        write(verb)

        then:
        def e = thrown(GithubStateWriteException)
        e.message == "Failed to ${verb} issue #7 of acme/widgets: HTTP ${status}".toString()

        where:
        [verb, status] << [
            ['rewrite', 'close'],
            [401, 403, 409, 422, 500]
        ].combinations()
    }

    def "D16: a #verb whose answer names no known state is a write failure: #answer"() {
        given:
        stubPatch(200, answer)

        when:
        write(verb)

        then:
        def e = thrown(GithubStateWriteException)
        e.message.startsWith("Failed to read the state of acme/widgets#7 after its ${verb}: ")

        where:
        [verb, answer] << [
            ['rewrite', 'close'],
            [
                '{"number":7}',
                '{"state":"locked"}',
                'not json'
            ]
        ].combinations()
    }

    def "a close sends the closed state and nothing else"() {
        given:
        stubPatch(200, '{"number":7,"state":"closed"}')

        when:
        issues().close(7)

        then:
        wireMock.verify(1, patchRequestedFor(urlEqualTo(ISSUE_7)).withRequestBody(equalToJson('{"state":"closed"}')))
    }

    def "an exhausted transport leaves as the HTTP core's failure, for the tracker to translate"() {
        given:
        wireMock.stubFor(post(urlEqualTo(ISSUES)).willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)))

        when:
        issues().create(TEXT, 'gnomish:condition')

        then:
        thrown(GithubHttpException)
    }

    private void stubPatch(int status, String answer) {
        wireMock.stubFor(patch(urlEqualTo(ISSUE_7)).willReturn(aResponse().withStatus(status).withBody(answer)))
    }

    private GithubIssueWrite write(String verb) {
        verb == 'rewrite' ? issues().rewrite(7, TEXT) : issues().close(7)
    }
}
