package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.adapter.pipeline.GnomishFiles.RawStage
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * StageConsistency is the cross-check between pipeline.yaml's declared stage-name
 * list and the stage directories discovered on disk (task 6.2, FR6). It is a pure
 * function over two lists — the pipeline names and the discovered RawStages — so it
 * is fully unit-testable without touching the filesystem; a small @TempDir test wires
 * it end-to-end through GnomishFiles.
 *
 * Two rules, both producing located ConfigErrors (NFR-O1, UX2):
 *   1. a pipeline stage without a manifest — a name in pipeline.yaml that has no
 *      stages/<name>/ directory at all, OR a directory whose stage.yaml is absent
 *      (a RawStage with null text) — located on pipeline.yaml, naming the expected
 *      manifest path stages/<name>/stage.yaml;
 *   2. a dangling stage directory — a discovered directory whose name pipeline.yaml
 *      lists in neither `stages` nor `side` — located on stages/<name>/stage.yaml, naming
 *      the directory and saying to add it to one of the lists or delete it (D16 of
 *      add-signal-transitions).
 * A name under `side` is held to rule 1 like a main-line name, located at side[<name>].
 *
 * Deterministic order: missing-manifest errors first in pipeline order, then dangling
 * errors in discovered order (NFR-R1). Stage-name emptiness/uniqueness within
 * pipeline.yaml is a different concern (StageOrderRule, task 4.2).
 * Implements FR6 of load-pipeline-config; FR2 of add-signal-transitions.
 */
class StageConsistencySpec extends Specification implements GnomishTreeWriter {

    private static RawStage withManifest(String name) {
        new RawStage(name, "purpose: ${name}\n")
    }

    private static RawStage withoutManifest(String name) {
        new RawStage(name, null)
    }

    private static ConfigError missingManifest(String name) {
        new ConfigError(
                'pipeline.yaml',
                "stages[${name}]",
                "pipeline stage '${name}' has no manifest; expected stages/${name}/stage.yaml".toString())
    }

    private static ConfigError dangling(String name) {
        new ConfigError(
                "stages/${name}/stage.yaml".toString(),
                "stages/${name}",
                ("dangling stage directory '${name}' is in neither 'stages' nor 'side' of pipeline.yaml; " +
                "add it to 'stages' or 'side', or delete it").toString())
    }

    def "an all-consistent pipeline yields no errors"() {
        given: 'every pipeline stage has a directory with a manifest, and no extra directories'
        def names = ['plan', 'implement', 'review']
        def discovered = [
            withManifest('implement'),
            withManifest('plan'),
            withManifest('review')
        ]

        expect:
        StageConsistency.check(names, [], discovered).isEmpty()
    }

    def "each single inconsistency yields its exact located error"() {
        when:
        def errors = StageConsistency.check(names, [], discovered)

        then:
        errors == [expected]

        where:
        scenario | names | discovered || expected
        'pipeline stage with no directory' | ['plan'] | [] || missingManifest('plan')
        'pipeline stage, dir but no manifest' | ['plan'] | [withoutManifest('plan')] || missingManifest('plan')
        'dangling directory' | ['plan'] | [
            withManifest('plan'),
            withManifest('orphan')
        ] || dangling('orphan')
    }

    def "a dangling directory that also lacks a manifest is still dangling, not missing"() {
        given: 'an unreferenced directory with no stage.yaml'
        def names = ['plan']
        def discovered = [
            withManifest('plan'),
            withoutManifest('orphan')
        ]

        expect: 'it is reported once, as dangling (rule 2), never as a missing manifest'
        StageConsistency.check(names, [], discovered) == [dangling('orphan')]
    }

    def "multiple mixed problems are all reported: missing-manifest first (pipeline order), then dangling (discovered order)"() {
        given: 'plan has no dir, build has a dir but no manifest, and two unreferenced dirs exist'
        def names = ['plan', 'build', 'ship']
        def discovered = [
            withManifest('ship'),
            withoutManifest('build'),
            withManifest('a-orphan'),
            withManifest('z-orphan')
        ]

        when:
        def errors = StageConsistency.check(names, [], discovered)

        then: 'missing manifests in pipeline order (plan, build), then dangling in discovered order'
        errors == [
            missingManifest('plan'),
            missingManifest('build'),
            dangling('a-orphan'),
            dangling('z-orphan')
        ]
    }

    private static ConfigError missingSideManifest(String name) {
        new ConfigError(
                'pipeline.yaml',
                "side[${name}]",
                "side stage '${name}' has no manifest; expected stages/${name}/stage.yaml".toString())
    }

    // Scenario: pipeline/pipeline-config / A stage directory in neither list is rejected
    def "D16: a directory is consistent when listed under stages or under side, and dangling when under neither"() {
        given: 'plan on the main line, revise-plan under side, and orphan under neither'
        def discovered = [
            withManifest('orphan'),
            withManifest('plan'),
            withManifest('revise-plan')
        ]

        when:
        def errors = StageConsistency.check(['plan'], ['revise-plan'], discovered)

        then: 'only orphan is reported, naming the directory and the two lists, or deletion'
        errors == [dangling('orphan')]
        errors[0].render().forConsole() ==
                "stages/orphan/stage.yaml: stages/orphan: dangling stage directory 'orphan' is in neither " +
                "'stages' nor 'side' of pipeline.yaml; add it to 'stages' or 'side', or delete it"
    }

    def "FR2: a side stage with #scenario is a located missing-manifest error on its side entry"() {
        expect:
        StageConsistency.check(['plan'], ['revise-plan'], [withManifest('plan')] + discovered) ==
        [
            missingSideManifest('revise-plan')
        ]

        where:
        scenario | discovered
        'no directory' | []
        'a directory but no manifest' | [
            withoutManifest('revise-plan')
        ]
    }

    def "FR2: missing manifests are reported main line first, then side in side order, then dangling"() {
        when:
        def errors = StageConsistency.check(
                ['plan', 'build'], ['z-side', 'a-side'], [withManifest('orphan')])

        then:
        errors == [
            missingManifest('plan'),
            missingManifest('build'),
            missingSideManifest('z-side'),
            missingSideManifest('a-side'),
            dangling('orphan')
        ]
    }

    def "FR2: a side name also on the main line or repeated under side is reported missing once, at its first place"() {
        expect: 'the both-lists and duplicate-side errors belong to StructuralValidation; this check reports the gap once'
        StageConsistency.check(['plan'], ['plan', 'fix', 'fix'], []) == [
            missingManifest('plan'),
            missingSideManifest('fix')
        ]
    }

    def "the returned list is immutable"() {
        when:
        StageConsistency.check(['plan'], [], []).add(new ConfigError('x', 'y', 'z'))

        then:
        thrown(UnsupportedOperationException)
    }

    // --- end-to-end through GnomishFiles -----------------------------------

    @TempDir
    Path root

    def "wired through GnomishFiles: a real tree with a missing manifest and a dangling dir reports both"() {
        given: 'pipeline names plan (dir, no manifest) and a dangling orphan dir with a manifest'
        write('config.yaml', 'schemaVersion: "1"\n')
        write('pipeline.yaml', 'stages:\n  - plan\n')
        Files.createDirectories(root.resolve('stages/plan'))
        write('stages/orphan/stage.yaml', 'purpose: orphan\n')

        when: 'the tree is read and reconciled'
        def raw = GnomishFiles.read(root)
        def errors = StageConsistency.check(['plan'], [], raw.stages())

        then: 'plan is a missing manifest and orphan is dangling'
        errors == [
            missingManifest('plan'),
            dangling('orphan')
        ]
    }
}
