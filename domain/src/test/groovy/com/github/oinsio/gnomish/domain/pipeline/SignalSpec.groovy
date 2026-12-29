package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * The grammar of a signal name (design D1 of add-signal-transitions as amended): lowercase letters,
 * digits and hyphens, begun by a letter or a digit, at most 64 characters. {@link SignalGrammar}
 * answers the question without throwing, and the constructor of {@link Signal} refuses exactly the
 * names it does not admit. Implements FR1 of add-signal-transitions.
 */
class SignalSpec extends Specification {

    def "FR1: #why is a signal name"() {
        expect:
        SignalGrammar.admits(name)
        new Signal(name).name() == name

        where:
        why | name
        'a word' | 'approved'
        'words joined by hyphens' | 'needs-revision'
        'one letter' | 'a'
        'one digit' | '7'
        'a digit first' | '2nd-look'
        'the first and last letter and digit' | 'az09'
        'a hyphen at the end' | 'again-'
        'two hyphens in a row' | 'again--now'
        '64 characters' | 'a' * 64
    }

    def "FR1: #why is no signal name"() {
        expect:
        !SignalGrammar.admits(name)

        when:
        new Signal(name)

        then: 'the refusal states the grammar and does not repeat the name'
        def e = thrown(IllegalArgumentException)
        e.message == 'Signal.name is not a signal name: a signal name consists of lowercase letters, digits and ' +
                'hyphens, begins with a letter or a digit and is at most 64 characters long'

        where:
        why | name
        'an empty name' | ''
        'a blank name' | ' '
        'a space at the end' | 'needs-revision '
        'a space at the start' | ' needs-revision'
        'a space inside' | 'needs revision'
        'a line break at the end' | 'needs-revision\n'
        'a line break inside' | 'needs\nrevision'
        'an uppercase letter first' | 'Needs-revision'
        'an uppercase letter inside' | 'needs-Revision'
        'a hyphen first' | '-again'
        'a hyphen alone' | '-'
        'an underscore' | 'needs_revision'
        'a dot' | 'needs.revision'
        'a mention' | '@team'
        'an issue reference' | '#12'
        'a letter outside ASCII' | 'réviser'
        'a digit outside ASCII' | 'again١'
        '65 characters' | 'a' * 65
    }
}
