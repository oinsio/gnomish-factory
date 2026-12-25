package com.github.oinsio.gnomish.e2e

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.okJson
import static com.github.tomakehurst.wiremock.client.WireMock.post
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.tracker.github.GithubIssueStandIn
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.AutoCleanup

/**
 * `tracker-take` "Escalation park exit", against the real packaged {@code gnomish} process: a
 * bare {@code take} claims the one ready issue of a GitHub stand-in, the fake agent asks a decision
 * on its first round, the task is parked as an escalation, and the process exits 10.
 *
 * <p>The code reaches the process through Spring Boot's exit-code mappers, which Boot asks in
 * registration order, keeping the first code that is not 0. This spec pins the code the operator's
 * shell sees, which no in-process spec of one mapper can (design D21 of model-task-run-aggregate,
 * "The exit code of a failure has one owner, one mapper").
 *
 * <p>The tracker is {@link GithubIssueStandIn}: a WireMock server on the loopback address whose
 * issue answers reflect every write the factory makes. The label provisioning at startup is the one
 * call it does not model, so this spec answers it with two static stubs.
 *
 * <p>FR10 of add-tracker-port; FR19, UX5 of model-task-run-aggregate.
 */
class TakeEscalationExitE2eSpec extends AbstractE2eProcessSpec {

    @AutoCleanup('stop')
    private final GithubIssueStandIn tracker = new GithubIssueStandIn()

    // FR10 of add-tracker-port: a take run that parks its task as an escalation exits 10.
    // Scenario: tracker/tracker-take / Escalation park exit
    def "a take whose round asks a decision parks the task as an escalation and exits 10"() {
        given: 'a published e2e project whose tracker is the stand-in'
        Path clone = trackedProject()

        and: 'one ready issue, and the label provisioning answered'
        def ref = tracker.openIssue()
        int issue = ref.id().substring(ref.id().lastIndexOf('#') + 1) as int
        markReady(issue)
        provisioningAnswered()

        and: 'the fake agent asks a decision on its first round'
        def agent = FakeAgentSupport.wrapperFor('decision-needed')

        when:
        def result = harness.execute('take', clone, [
            '--dir=' + clone,
            '--factory.agent-cli-binary=' + agent
        ], [], false, [GNOMISH_GITHUB_TOKEN: 'stand-in-token'])

        then: 'the task was parked as an escalation: the issue waits for a human, the branch reached origin'
        issueJson(issue).contains('gnomish:needs-human')
        !E2eGitTree.git(clone.resolveSibling('origin.git'), 'branch', '--list', 'gnomish/*').isBlank()

        and: 'the escalation park ends the process with its own code'
        result.exitCode() == 10
    }

    /** The e2e fixture with a {@code tracker:} section naming the stand-in, published to a bare origin. */
    private Path trackedProject() {
        Path clone = E2eGitTree.copyOf('e2e')
        Path config = clone.resolve('.gnomish/config.yaml')
        Files.writeString(config, Files.readString(config) + """\
tracker:
  type: github
  github:
    api-url: ${tracker.wireMock.baseUrl()}
    repo: ${GithubIssueStandIn.OWNER}/${GithubIssueStandIn.REPO}
""")
        E2eGitTree.publish(clone, clone.resolveSibling('origin.git'))
        E2eProcessHarness.projectConfig(clone, 'factory:\n  bindings:\n    default: host\n')
        clone
    }

    /** Adds the ready label through the stand-in's own label endpoint, as an operator would. */
    private void markReady(int issue) {
        send(HttpRequest.newBuilder(issueUri(issue, '/labels'))
                .POST(HttpRequest.BodyPublishers.ofString('{"labels":["gnomish:ready"]}'))
                .header('Content-Type', 'application/json')
                .build())
    }

    /** @return the issue as the stand-in serves it, its labels included */
    private String issueJson(int issue) {
        send(HttpRequest.newBuilder(issueUri(issue, '')).GET().build())
    }

    private URI issueUri(int issue, String suffix) {
        URI.create("${tracker.wireMock.baseUrl()}/repos/${GithubIssueStandIn.OWNER}/${GithubIssueStandIn.REPO}/issues/${issue}${suffix}")
    }

    private static String send(HttpRequest request) {
        def response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        assert response.statusCode() == 200: response.body()
        response.body()
    }

    /** No label exists yet, and every creation succeeds. */
    private void provisioningAnswered() {
        String path = "/repos/${GithubIssueStandIn.OWNER}/${GithubIssueStandIn.REPO}/labels"
        tracker.wireMock.stubFor(get(urlPathEqualTo(path)).willReturn(okJson('[]')))
        tracker.wireMock.stubFor(post(urlPathEqualTo(path)).willReturn(aResponse().withStatus(201).withBody('{}')))
    }
}
