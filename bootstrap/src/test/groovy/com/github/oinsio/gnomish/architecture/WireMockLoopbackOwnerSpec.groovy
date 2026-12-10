package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Every WireMock server of the test trees is configured by its one owner, {@code LoopbackWireMock}
 * in {@code :githubapi}'s test fixtures, which binds it to {@code 127.0.0.1}.
 *
 * <p>The failure this keeps out: WireMock's default wildcard bind, with {@code SO_REUSEADDR}, is
 * allowed on macOS on a port another process holds at {@code 127.0.0.1} — the Gradle daemon's and
 * the test workers' connectors among them — and a client dialling {@code localhost} then reaches
 * that listener instead. The request is reset, the spec's fast retry meets the same listener, and an
 * unrelated spec fails under load (the PIT coverage phase of {@code :adapters:github} in the final
 * gate of add-subscription-limit-gate, with Gradle logging "Failed connection handshake").
 *
 * <p>The scan covers every test source set, {@code testFixtures} included, comments stripped. A
 * server is constructed only over the owner's configuration, and no source but the owner starts a
 * configuration of its own; the owner is asserted reached, so a moved owner fails rather than
 * leaving the rule vacuous.
 */
class WireMockLoopbackOwnerSpec extends Specification {

    private static final String OWNER =
    'githubapi/src/testFixtures/groovy/com/github/oinsio/gnomish/githubapi/LoopbackWireMock.groovy'

    /** A server construction that does not open with the owner's configuration. */
    private static final String UNOWNED_SERVER = /new\s+WireMockServer\s*\((?!\s*LoopbackWireMock\s*\.\s*options\s*\(\s*\))/

    /** A configuration started anywhere but the owner: WireMock's two factories of one. */
    private static final String UNOWNED_CONFIGURATION = /\bWireMockConfiguration\s*\.\s*(options|wireMockConfig)\s*\(|import\s+static\s+com\.github\.tomakehurst\.wiremock\.core\.WireMockConfiguration\./

    /** This spec spells both patterns in its own detector table. */
    private static final String THIS_SPEC =
    'bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/WireMockLoopbackOwnerSpec.groovy'

    def "every WireMock server of the test trees is built over the loopback owner's configuration"() {
        given:
        def tree = testCode()

        expect: 'the scan really reached the test trees, the owner among them'
        tree.size() >= RepoSourceTree.KNOWN_TEST_SOURCES
        tree.containsKey(OWNER)

        and: 'the scan found the servers it judges'
        tree.count { path, code -> code =~ /new\s+WireMockServer\s*\(/ } > 10

        and: 'no server is built over a configuration of its own, and none is started outside the owner'
        offenders(tree) == []
    }

    def "the detector: #shape"() {
        expect:
        offenders(['planted/Spec.groovy': RepoSourceTree.stripComments(source)]) == (reported ? ['planted/Spec.groovy'] : [])

        where:
        shape | source || reported
        'the owner\'s configuration' | 'def s = new WireMockServer(LoopbackWireMock.options())' || false
        'the owner\'s configuration, extended' | 'def s = new WireMockServer(LoopbackWireMock.options().extensions(t))' || false
        'a fixed port' | 'def s = new WireMockServer(0)' || true
        'a configuration of its own' | 'def s = new WireMockServer(WireMockConfiguration.options().dynamicPort())' || true
        'a statically imported factory' | 'import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig\n' || true
        'a configuration built apart' | 'def c = WireMockConfiguration.wireMockConfig().dynamicPort()' || true
        'a mention in a comment' | '// new WireMockServer(0)\nvar x = 1' || false
    }

    /** Every test source by its relative path, comments stripped. */
    private static Map<String, String> testCode() {
        RepoSourceTree.testSources().collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> offenders(Map<String, String> codeByPath) {
        codeByPath.findAll { path, code ->
            path != OWNER && path != THIS_SPEC && (code =~ UNOWNED_SERVER || code =~ UNOWNED_CONFIGURATION)
        }.keySet().sort()
    }
}
