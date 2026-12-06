package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR11, design D14 as amended and D18 of harden-verification-integrity: a factory process holds
 * one instance id — the lazy singleton bean {@code ProcessInstanceConfiguration} builds, read
 * through {@code ProjectScope.instanceId()} — because the sandbox sweep decides by the stamped
 * instance which boxes are this process's own. {@code InstanceId.generate} is therefore called by
 * that bean method and by no other production file: a second call site is a second id in one
 * process (the old {@code ProjectScope.mintInstanceId} minted one per read, so a {@code serve}
 * with its dashboard on held two). FR10 of add-project-registry still holds through the same
 * owner: the id is {@code <project>-<instance>-<suffix>}, joined in that one method.
 *
 * <p>The scan asserts it reached the whole production tree, the owner, and each of the four
 * module trees that hold an instance id's readers or creators — {@code application}, {@code
 * bootstrap}, {@code adapters} and {@code sandbox} — the shape {@link
 * ProjectDirResolutionBoundarySpec} uses.
 */
class InstanceIdOwnerBoundarySpec extends Specification {

    private static final String OWNER =
    'application/src/main/java/com/github/oinsio/gnomish/app/ProcessInstanceConfiguration.java'

    private static final List<String> REACHED_TREES = [
        'application/',
        'bootstrap/',
        'adapters/',
        'sandbox/'
    ]

    // FR11, D18: no production source outside the bean's factory mints an instance id
    def "FR11: InstanceId.generate is called only by the process's instance-id bean"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def relative = sources.collect { RepoSourceTree.relative(it) }
        def minters = sources.findAll { mints(RepoSourceTree.code(it)) }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        expect: 'the scan reached the whole production tree, and each module tree an id is read in'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        REACHED_TREES.every { tree ->
            relative.any {
                it.startsWith(tree) && it.contains('/src/main/')
            }
        }
        relative.contains(OWNER)

        and: 'the owner is the one minter'
        minters == [OWNER]
    }

    // Over a clean tree the detector fires once; a seeded call must be found, a comment must not.
    def "the detector finds a seeded mint and leaves a commented one alone: #shape"() {
        expect:
        mints(RepoSourceTree.codeOnly(source)) == detected

        where:
        shape | source || detected
        'a direct mint' | 'InstanceId id = InstanceId.generate(properties.instanceName());' || true
        'a spaced mint' | 'InstanceId id = InstanceId . generate (name);' || true
        'a trailing comment' | 'InstanceId id = scope.instanceId(); // was InstanceId.generate(name)' || false
        'the owner read' | 'InstanceId id = scope.instanceId();' || false
    }

    private static boolean mints(String code) {
        code =~ /\bInstanceId\s*\.\s*generate\s*\(/
    }
}
