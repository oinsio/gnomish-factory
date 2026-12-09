package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * FR3 of add-subscription-limit-gate (design D2): {@link ModelScope} is the one owner of "does
 * this scope cover this model id".
 */
class ModelScopeSpec extends Specification {

    // Scenario: executor/wire-contract / A scope entry covers a model by its family segment
    def "FR3: a scope of opus covers #modelId: #expected"() {
        expect:
        new ModelScope(['opus']).covers(modelId) == expected

        where:
        modelId || expected
        'claude-opus-5-5' || true
        'opus' || true
        'claude-sonnet-5-5' || false
    }

    def "FR3: scope #families covers #modelId: #expected"() {
        expect:
        new ModelScope(families).covers(modelId) == expected

        where:
        families | modelId || expected
        ['opus'] | 'opus-5-5' || true
        ['opus'] | 'claude-opus' || true
        ['opus'] | 'claude-opuslike-1' || false
        ['opus'] | 'claude-magnum-opus2' || false
        ['opus'] | 'opusclaude' || false
        ['opus'] | 'claude.opus.5' || false
        ['claude-opus'] | 'claude-opus-5-5' || true
        ['opus-5'] | 'claude-opus-5-5' || true
        ['opus-6'] | 'claude-opus-5-5' || false
        ['5-5'] | 'claude-opus-5-5' || true
        ['claude-opus-5-5'] | 'claude-opus-5-5' || true
        ['OPUS'] | 'claude-opus-5-5' || true
        ['opus'] | 'Claude-Opus-5-5' || true
        ['sonnet', 'opus'] | 'claude-opus-5-5' || true
        ['sonnet', 'haiku'] | 'claude-opus-5-5' || false
        ['gpt.5'] | 'openai-gpt.5-mini' || true
        ['gpt'] | 'openai-gpt.5-mini' || false
    }

    def "FR3: an empty scope covers every model"() {
        expect:
        new ModelScope([]).covers(modelId)
        ModelScope.ALL.covers(modelId)

        where:
        modelId << [
            'claude-opus-5-5',
            'gpt-5',
            'x'
        ]
    }

    def "D7, D18: a blank model id — a round with no configured model — is covered by the all-model scope only (#families, '#modelId')"() {
        expect:
        new ModelScope(families).covers(modelId) == expected

        where:
        families | modelId || expected
        [] | '' || true
        [] | ' ' || true
        ['opus'] | '' || false
        ['opus'] | ' ' || false
        ['sonnet', 'opus'] | '' || false
    }

    def "FR3: ALL is the empty scope"() {
        expect:
        ModelScope.ALL.families().isEmpty()
        ModelScope.ALL == new ModelScope([])
    }

    def "FR3: the families are copied and kept in order"() {
        given:
        def source = ['opus', 'sonnet']

        when:
        def scope = new ModelScope(source)
        source.add('haiku')

        then:
        scope.families() == ['opus', 'sonnet']

        when:
        scope.families().add('haiku')

        then:
        thrown(UnsupportedOperationException)
    }

    def "FR3: a blank family word is refused: '#family'"() {
        when:
        new ModelScope(['opus', family])

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'a model scope entry is a non-blank family word'

        where:
        family << ['', ' ', '\t']
    }
}
