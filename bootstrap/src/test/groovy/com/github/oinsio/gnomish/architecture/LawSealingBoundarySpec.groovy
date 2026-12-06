package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D8 of harden-verification-integrity, the single-owner row {@code LawMaterializer}: every
 * production site that materializes an environment a round or a check runs in seals the law right
 * after its {@code materialize}, through the one implementation of {@code EnvironmentLaw}; every
 * other caller is exempt with its reason and does not seal. Split out of {@code
 * LawContentBoundarySpec}, which keeps the law's readers; the caller list of {@code materialize}
 * itself is pinned by {@code EnvironmentPreparationOwnerSpec}, and this spec judges what each caller
 * does after it. Comments stripped; every named file is asserted reached.
 *
 * <p>FR1, D8 of harden-verification-integrity.
 */
class LawSealingBoundarySpec extends Specification {

    private static final String ENV = 'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/'
    private static final String APP = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/'
    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'
    private static final String CHECK = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/'
    private static final String MATERIALIZER = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/law/LawMaterializer.java'

    static final String MATERIALIZE = /\.materialize\s*\(/
    static final String SEAL = /\.seal\s*\(/

    /** The {@code .materialize(} callers that seal the law right after it (D8's consumer list). */
    static final Set<String> SEALERS = [
        'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/RoundBox.java',
        AGENT + 'HostRoundEnvironmentSource.java',
        CHECK + 'SandboxCheckEnvironmentSource.java',
        CHECK + 'HostCheckEnvironmentSource.java',
        AGENT + 'runner/AgentCheckBinding.java',
    ] as Set

    /** The {@code .materialize(} callers that do not seal, each with why. */
    static final Map<String, String> UNSEALED = [
        ('sandbox/core/src/main/java/com/github/oinsio/gnomish/sandbox/LiveBox.java'): 'delegates to its role\'s materializer; the round box\'s seals',
        (ENV + 'SelfCheckedEnvironment.java'): 'decorator: delegates, and its caller seals',
        (APP + 'conformance/WireObservation.java'): 'decorator: delegates; the conformance kit has no task law',
        (APP + 'conformance/ProgramCandidate.java'): 'the conformance kit has no task law',
        (APP + 'RunDescribe.java'): 'a describe preflight runs no round and no check',
    ]

    private static Map<String, String> productionCode() {
        def sources = RepoSourceTree.productionSources { String path ->
            !path.startsWith('test-fixtures/')
        }
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> namers(Map<String, String> code, String pattern) {
        code.findAll { path, text -> text =~ pattern }.keySet().sort()
    }

    def "FR1, D8: every materialize caller seals the law right after it, or is exempt with its reason"() {
        given:
        def code = productionCode()
        def callers = namers(code, MATERIALIZE)

        expect: 'the callers are exactly the sealers and the exemptions, which do not overlap'
        callers == (SEALERS + UNSEALED.keySet()).sort()
        SEALERS.intersect(UNSEALED.keySet()).isEmpty()

        and: 'each sealer seals after its materialize, through the one implementation of the role interface'
        SEALERS.every { path ->
            def text = code[path]
            def materialize = (text =~ MATERIALIZE).with {
                it.find() ? it.start() : -1
            }
            def seal = (text =~ SEAL).with {
                it.find(materialize) ? it.start() : -1
            }
            materialize >= 0 && seal> materialize
        }
        namers(code, /implements[^{]*\bEnvironmentLaw\b/) == [MATERIALIZER]

        and: 'no exempt caller seals'
        UNSEALED.keySet().every { !(code[it] =~ SEAL) }
    }

    def "the detectors bite a seeded call and leave a commented one alone: #source"() {
        expect:
        (RepoSourceTree.stripComments(source) =~ pattern).find() == found

        where:
        source | pattern | found
        'fresh.materialize(branch, pin);' | MATERIALIZE | true
        '// fresh.materialize(branch, pin);' | MATERIALIZE | false
        'law.seal(fresh);' | SEAL | true
        'law.sealed(fresh);' | SEAL | false
    }
}
