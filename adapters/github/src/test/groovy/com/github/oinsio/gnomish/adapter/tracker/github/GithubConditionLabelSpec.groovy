package com.github.oinsio.gnomish.adapter.tracker.github

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import static com.github.tomakehurst.wiremock.client.WireMock.get
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import static com.github.tomakehurst.wiremock.client.WireMock.post
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo

import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerReadVerdict
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import java.time.Instant

/**
 * The fifth label of the GitHub adapter, {@code condition} (FR16 of add-subscription-limit-gate):
 * the configuration accepts its key, startup provisions it beside the four task-state labels, and
 * the doctor's read probe assesses it from the same resolved set — under its default name or the
 * one the {@code tracker.github.labels.condition} entry names.
 *
 * <p>Implements FR16 of add-subscription-limit-gate.
 */
class GithubConditionLabelSpec extends GithubLabelRepoSpecification {

    private static final String STATE_LABELS =
    '[{"name":"gnomish:ready"},{"name":"gnomish:working"},{"name":"gnomish:needs-human"},{"name":"gnomish:delivered"}]'

    private TrackerConfig configWith(Map<String, Object> extra = [:]) {
        new TrackerConfig('github', 3, ['api-url': wireMock.baseUrl(), repo: 'acme/widgets'] + extra)
        .withEndpoint(GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())))
    }

    private Tracker startUp(TrackerConfig config) {
        wireMock.stubFor(post(urlEqualTo(CREATION)).willReturn(aResponse().withStatus(201).withBody('{}')))
        new GithubTrackerAdapterFactory().create(config, 'gnomish-factory-x7k2q1', 'tok', new VirtualClock())
    }

    private TrackerReadVerdict probe(TrackerConfig config) {
        new GithubTrackerAdapterFactory().probeRead(new MapSecretsProvider([GNOMISH_GITHUB_TOKEN: 'tok']), config)
    }

    // Scenario: tracker/github-tracker / The label is provisioned with the others
    def "FR16: startup against a repository holding only the four state labels creates the condition label with its default color and description"() {
        given:
        listingAnswers(200, STATE_LABELS)

        when:
        startUp(configWith())

        then: 'exactly one label is created, and it is the condition label as its defaults define it'
        wireMock.verify(1, postRequestedFor(urlEqualTo(CREATION)))
        wireMock.verify(1, postRequestedFor(urlEqualTo(CREATION)).withRequestBody(equalToJson(
                        '{"name":"gnomish:condition","color":"fbca04",' +
                        '"description":"Gnomish factory: a provider limit holding claims; close to end the hold"}')))
    }

    // FR16: the doctor's read probe assesses the label startup provisions, so a repository without
    //     it is reported as one where startup will create it
    def "FR16: the read probe names the missing condition label among the labels startup will create"() {
        given:
        listingAnswers(200, STATE_LABELS)

        expect:
        probe(configWith()) == new TrackerReadVerdict.ReadConfirmed(['gnomish:condition'])
    }

    // Scenario: tracker/github-tracker / The label name is configurable
    def "FR16: a configured condition label is accepted by the configuration, provisioned and probed under its configured name"() {
        given:
        def labels = [condition: [name: 'acme:provider-hold', color: '123456']]
        listingAnswers(200, STATE_LABELS)

        expect: 'the subsection with a condition entry is valid'
        new GithubTrackerSubsectionValidator().validate('config.yaml', 'tracker.github',
                ['api-url': 'https://api.github.com', repo: 'acme/widgets', labels: labels]) == []

        and: 'the read probe looks for the configured name, not the default'
        probe(configWith(labels: labels)) == new TrackerReadVerdict.ReadConfirmed(['acme:provider-hold'])

        when:
        startUp(configWith(labels: labels))

        then: 'startup creates the configured name with the configured color and the default description'
        wireMock.verify(1, postRequestedFor(urlEqualTo(CREATION)))
        wireMock.verify(1, postRequestedFor(urlEqualTo(CREATION)).withRequestBody(equalToJson(
                        '{"name":"acme:provider-hold","color":"123456",' +
                        '"description":"Gnomish factory: a provider limit holding claims; close to end the hold"}')))
    }

    // FR16: the resolved set the factory provisions from carries the condition label fifth, so
    //     the configured name is reachable where the condition collaborator is assembled
    def "FR16: the resolved labels carry the condition label last, configured or defaulted"() {
        expect:
        GithubTrackerAdapterFactorySupport.resolveLabels(subsection).condition().name() == name
        GithubTrackerAdapterFactorySupport.resolveLabels(subsection).all()*.name().last() == name

        where:
        subsection || name
        [:] || 'gnomish:condition'
        [labels: [condition: [name: 'acme:provider-hold']]] || 'acme:provider-hold'
    }

    // Scenario: tracker/github-tracker / The label name is configurable
    def "FR16: a tracker built with a configured condition label creates and lists condition issues under that name"() {
        given: 'a repository that already has every label, and a tracker configured with another condition label'
        listingAnswers(200, STATE_LABELS.replace(']', ',{"name":"acme:provider-hold"}]'))
        def tracker = startUp(configWith(labels: [condition: [name: 'acme:provider-hold']]))
        wireMock.stubFor(post(urlEqualTo('/repos/acme/widgets/issues'))
                .willReturn(aResponse().withStatus(201).withBody('{"number":12,"state":"open"}')))
        wireMock.stubFor(get(urlPathEqualTo('/repos/acme/widgets/issues'))
                .willReturn(aResponse().withStatus(200).withBody('[]')))
        def record = new ConditionRecord(new ConditionKey('claude', 'default'), 'quota', ModelScope.ALL, null, 0,
                'gnomish-factory-x7k2q1', Instant.EPOCH)

        when:
        tracker.recordCondition(null, record, new ConditionText('held', 'close it'))
        tracker.listConditions()

        then: 'the issue is created wearing the configured label, and the listing asks for that label'
        wireMock.verify(1, postRequestedFor(urlEqualTo('/repos/acme/widgets/issues'))
                .withRequestBody(matchingJsonPath('$.labels', equalToJson('["acme:provider-hold"]'))))
        wireMock.verify(1, getRequestedFor(urlPathEqualTo('/repos/acme/widgets/issues'))
                .withQueryParam('labels', equalTo('acme:provider-hold')))
    }
}
