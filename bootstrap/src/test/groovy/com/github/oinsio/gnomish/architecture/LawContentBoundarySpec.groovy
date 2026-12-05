package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D8 of harden-verification-integrity, the single-owner row {@code LawMaterializer} (as
 * amended 2026-12-04): law content enters an environment only through the materializer, over the
 * environment port's {@code sealTree}; every production site that materializes an environment a
 * round or a check runs in seals the law right after its {@code materialize}; and the run's law is
 * opened once.
 *
 * <p>Six shapes, over every module's production sources, comments stripped: the files that read a
 * law source; the files that spell {@code sealTree(}; the readers of the frozen law as text (the two
 * named exemptions, a third is a finding); the {@code .materialize(} callers, each sealing after it or
 * exempt; the one call of {@code RunLaw.open(} and the one implementation of {@code OpenedLaw}; and
 * the one spelling of {@code GNOMISH_LAW_DIR}. Every named file is asserted reached, so a moved file
 * fails instead of widening the gate. The caller list of {@code materialize} itself is pinned by
 * {@code EnvironmentPreparationOwnerSpec}; this spec judges what each caller does after it.
 *
 * <p>FR1, D8 of harden-verification-integrity.
 */
class LawContentBoundarySpec extends Specification {

    private static final String LAW = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/law/'
    private static final String PIPELINE = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/pipeline/'
    private static final String ENV = 'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/'
    private static final String APP = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/'
    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'
    private static final String CHECK = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/'
    private static final String MATERIALIZER = LAW + 'LawMaterializer.java'

    static final String LAW_SOURCE = /\b(LawSource|LawSources|WorkingTreeLawSource|GitObjectsLawSource)\b/
    static final String SEAL_TREE = /\bsealTree\s*\(/
    static final String MATERIALIZE = /\.materialize\s*\(/
    static final String SEAL = /\.seal\s*\(/

    /** The production files that read a law source, each with why; only the materializer holds an environment. */
    static final Map<String, String> LAW_SOURCE_READERS = [
        (LAW + 'LawSource.java'): 'the seam itself',
        (LAW + 'WorkingTreeLawSource.java'): 'a realization: the law root of a working tree',
        (LAW + 'GitObjectsLawSource.java'): 'a realization: the law tree at one commit',
        (LAW + 'LawPathWalk.java'): 'the one segment walk both realizations classify a reference with',
        (LAW + 'LawSources.java'): 'opens the source a binding names',
        (LAW + 'PipelineLawReader.java'): 'freezes the instructions and criteria as text: the two named exemptions\' one reading',
        (MATERIALIZER): 'the owner: reads the tree once per run and seals it into each environment',
        (APP + 'RunLaw.java'): 'the run\'s one opening: holds the source for the materializer and the frozen law',
        (PIPELINE + 'GnomishDirPipelineSource.java'): 'loads the pipeline definition from the bound law; configuration, no environment',
        (PIPELINE + 'PipelineLoader.java'): 'the one-pass definition loader over a law source; configuration, no environment',
        (PIPELINE + 'PipelineModelBuilder.java'): 'builds the definition model from the loader\'s source; configuration, no environment',
        (PIPELINE + 'GnomishFiles.java'): 'reads the definition\'s manifests; configuration, no environment',
        (PIPELINE + 'ReferencedFiles.java'): 'checks that the files a definition references exist; reads no content into anything',
    ]

    /** The production files that spell {@code sealTree(}: the port, its implementations and decorators, and the one caller. */
    static final Map<String, String> SEAL_TREE_SPELLERS = [
        ('sandbox/core/src/main/java/com/github/oinsio/gnomish/sandbox/TaskExecutionEnvironment.java'): 'the port declares it',
        (MATERIALIZER): 'the one caller outside the port\'s implementations',
        (ENV + 'HostTaskExecutionEnvironment.java'): 'the host adapter implements it',
        (ENV + 'ContainerTaskExecutionEnvironment.java'): 'the container adapter implements it',
        (ENV + 'ContainerFileChannel.java'): 'the container adapter\'s file channel, which writes the tree into the box',
        (ENV + 'SelfCheckedEnvironment.java'): 'decorator: delegates',
        (ENV + 'LeasedEnvironment.java'): 'decorator: delegates to the leased environment',
        (ENV + 'SalvageHelper.java'): 'refuses: a salvage helper runs no round and no check',
        (APP + 'conformance/WireObservation.java'): 'decorator: the conformance kit\'s wire observation delegates',
    ]

    /** The readers of the frozen law as text, by the exemption each serves (D8: a third path is a finding). */
    static final Map<String, String> TEXT_READERS = [
        (AGENT + 'ExecutorPromptBuilder.java'): 'a stage\'s instructions for the prompt, and the judge criteria in its verify plan',
        (AGENT + 'program/ProgramRequests.java'): 'a stage\'s instructions for the program request',
        (AGENT + 'JudgePromptBuilder.java'): 'the criteria read for the judge',
        (AGENT + 'JudgeCriteriaPreflight.java'): 'the criteria read for the judge: its readability, ahead of the request',
    ]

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

    def "FR1, D8: law source readers are allowlisted, and only the materializer among them holds an environment"() {
        given:
        def code = productionCode()

        expect: 'the readers are exactly the allowlist, every entry reached'
        namers(code, LAW_SOURCE) == LAW_SOURCE_READERS.keySet().sort()

        and: 'no reader but the materializer names an environment or seals a tree'
        LAW_SOURCE_READERS.keySet().findAll {
            code[it] =~ /\bTaskExecutionEnvironment\b|\bsealTree\b/
        }.toList() == [MATERIALIZER]
    }

    def "FR1, D8: sealTree is spelled only by the port, its implementations and decorators, and the materializer"() {
        expect:
        namers(productionCode(), SEAL_TREE) == SEAL_TREE_SPELLERS.keySet().sort()
    }

    def "FR1, D8: the frozen law is read as text only by the two named exemptions"() {
        expect:
        namers(productionCode(), /\.controlFile\s*\(/) == TEXT_READERS.keySet().sort()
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

    def "FR1, D8 as amended 2026-12-04: the run's law is opened at one production site, by one implementation"() {
        given:
        def code = productionCode()

        expect:
        namers(code, /\bRunLaw\s*\.\s*open\s*\(/) == [
            APP + 'ManualRunAssembly.java'
        ]
        namers(code, /implements[^{]*\bOpenedLaw\b/) == [APP + 'RunLaw.java']
    }

    def "FR1, D8: the law directory's variable is spelled in one production file, the environments add it"() {
        given:
        def code = productionCode()

        expect:
        namers(code, /"GNOMISH_LAW_DIR"/) == [
            'sandbox/core/src/main/java/com/github/oinsio/gnomish/sandbox/LawDir.java'
        ]
        namers(code, /\bLawDir\s*\.\s*carried\s*\(/) == [
            ENV + 'ContainerTaskExecutionEnvironment.java',
            ENV + 'HostTaskExecutionEnvironment.java'
        ]
    }

    def "the detectors bite a seeded call and leave a commented one alone: #source"() {
        expect:
        (RepoSourceTree.stripComments(source) =~ pattern).find() == found

        where:
        source | pattern | found
        'env.sealTree(tree);' | SEAL_TREE | true
        '// env.sealTree(tree);' | SEAL_TREE | false
        'var s = new WorkingTreeLawSource(root);' | LAW_SOURCE | true
        '/** {@link LawSource} */ class X {}' | LAW_SOURCE | false
        'fresh.materialize(branch, pin);' | MATERIALIZE | true
        'law.seal(fresh);' | SEAL | true
        'law.sealed(fresh);' | SEAL | false
    }
}
