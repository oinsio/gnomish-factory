package com.github.oinsio.gnomish.boxes.json

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.app.port.run.BoxCondition
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import spock.lang.Specification

/**
 * FR22 of model-task-run-aggregate (design D21): the box inventory and the removal report are two
 * JSON contracts under {@code docs/adr/0016-json-contract-versioning.md}, each serialized byte for
 * byte as its reference file pins it, and their words read back for every value.
 */
class BoxJsonMapperSpec extends Specification {

    private static String reference(String name) {
        BoxJsonMapperSpec.getResourceAsStream('/' + name).getText('UTF-8')
    }

    // Scenario: sandbox/sandbox-lifecycle / The inventory is one versioned document
    def "FR22: the inventory is serialized byte for byte as box-inventory-v1.reference.json"() {
        when:
        def document = new BoxInventoryJsonMapper().serialize(BoxesReferenceFixture.inventory())

        then:
        document == reference('box-inventory-v1.reference.json')
        def parsed = new ObjectMapper().readValue(document, Map)
        parsed.version == 1
        parsed.boxes.size() == 4
        parsed.boxes[0].keySet() == [
            'projectId',
            'taskKey',
            'mode',
            'role',
            'recognized',
            'condition',
            'objects',
            'ageSeconds'
        ] as Set
    }

    // Scenario: sandbox/sandbox-lifecycle / A removal reports each box with its result
    def "FR22: a removal that removed one box, skipped a running one and left a volume is serialized as box-removal-v1.reference.json"() {
        when:
        def document = new BoxRemovalJsonMapper().serialize(BoxesReferenceFixture.removal(), false)

        then:
        document == reference('box-removal-v1.reference.json')
        def parsed = new ObjectMapper().readValue(document, Map)
        parsed.version == 1
        !parsed.dryRun
        parsed.entries*.result == [
            'removed',
            'skippedRunning',
            'left'
        ]
        parsed.entries[2].left == ['gnomish-vol-gh-9-z8x1']
        parsed.entries[2].box.taskKey == 'gh-9'
    }

    // Scenario: sandbox/sandbox-lifecycle / A dry run reports what it would remove
    def "FR22: a dry run's report is marked as one, and every box it would remove has the result wouldRemove"() {
        when:
        def parsed = new ObjectMapper().readValue(
                new BoxRemovalJsonMapper().serialize(BoxesReferenceFixture.dryRun(), true), Map)

        then:
        parsed.version == 1
        parsed.dryRun
        parsed.entries.collect {
            [
                it.box.taskKey,
                it.result,
                it.left
            ]
        } == [
            ['gh-7', 'wouldRemove', []],
            ['gh-8', 'skippedRunning', []],
            ['gh-9', 'wouldRemove', []]
        ]
    }

    def "FR22: an empty listing and an empty report are documents with no entry"() {
        expect:
        new ObjectMapper().readValue(new BoxInventoryJsonMapper().serialize([]), Map) == [version: 1, boxes: []]
        new ObjectMapper().readValue(new BoxRemovalJsonMapper().serialize(new BoxRemovalReport([]), false), Map) ==
        [version: 1, dryRun: false, entries: []]
    }

    def "FR22: every condition's word reads back as that condition"() {
        expect:
        BoxWords.condition(BoxWords.word(condition)) == Optional.of(condition)

        where:
        condition << BoxCondition.values()
    }

    def "FR22: every result's word reads back as that result"() {
        expect:
        BoxWords.result(BoxWords.word(result)) == Optional.of(result)

        where:
        result << Result.values()
    }

    def "FR22: the words are the ones the contracts name, and a word of no value reads as none"() {
        expect:
        BoxCondition.values().collect {
            BoxWords.word(it)
        } == [
            'running',
            'stopped',
            'remnant'
        ]
        Result.values().collect {
            BoxWords.word(it)
        } == [
            'removed',
            'wouldRemove',
            'skippedRunning',
            'left'
        ]
        BoxWords.condition('paused').isEmpty()
        BoxWords.result('vanished').isEmpty()
    }
}
