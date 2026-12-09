package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Task 10.2 of add-subscription-limit-gate (UX1–UX4, NFR-O2): every text a human reads about a
 * provider hold has one owner. {@code ProviderHoldLine} renders a hold's facts under its account —
 * the clause every text opens with, the reset time in the operator's zone and in UTC — and the line
 * {@code run} prints; {@code ProviderHoldTexts} renders the condition task's title and text, the note
 * on a stopped task, the clause bare {@code take} and the daemon name a holding condition by, and the
 * hold's part of {@code take}'s line, including the one spelling of how a human ends a hold. Before
 * this task the take line, bare take's line and the condition task each spelled the facts and "until
 * a human closes its condition task" for themselves; a copy compiles, reads correctly in its own spec,
 * and drifts on the next wording change. This scan keeps each literal in its owner, after the
 * precedent of {@link TerminalRenderOwnerSpec}.
 *
 * <p>Comments are stripped, so the owners' javadoc and the classes that cite them may name the
 * sentences. The tracker board's annotation ({@code BoardLabels}) is not one of these texts: it is a
 * byte-stable board field the board's own specs pin.
 */
class ProviderHoldTextOwnerSpec extends Specification {

    private static final String LINE = 'application/src/main/java/com/github/oinsio/gnomish/app/port/run/ProviderHoldLine.java'
    private static final String TEXTS = 'application/src/main/java/com/github/oinsio/gnomish/app/condition/ProviderHoldTexts.java'

    /** The literals only one production file may spell, each with its owner. */
    private static final Map<String, String> OWNED_LITERALS = [
        'reported a provider hold ("' : LINE,
        'gnomish run stopped' : LINE,
        "Provider hold: executor '" : TEXTS,
        'Held by a provider condition' : TEXTS,
        'every open condition task of' : TEXTS,
        'the hold ends when a human closes' : TEXTS,
    ]

    // UX1–UX4, NFR-O2: each text a human reads about a hold has exactly one production home
    def "UX1-UX4, NFR-O2: '#literal' is spelled in production only by its owner"() {
        given: 'every production source of the build, comments removed'
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan really reached the tree, and the owner is in it'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collect { RepoSourceTree.relative(it) }.contains(owner)

        when:
        def spellers = sources.findAll {
            RepoSourceTree.code(it).contains(literal)
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then: 'the owner, and only the owner'
        spellers == [owner]

        where:
        literal << OWNED_LITERALS.keySet().toList()
        owner = OWNED_LITERALS[literal]
    }

    def "the detector: #shape"() {
        expect:
        OWNED_LITERALS.keySet().any {
            RepoSourceTree.codeOnly(line).contains(it)
        } == detected

        where:
        shape | line || detected
        'a hand-spelled take ending' | 'return line + "; the hold ends when a human closes its condition task";' || true
        'a hand-spelled note' | 'return "Held by a provider condition of " + key;' || true
        'a javadoc mention' | ' * @return {@code Held by a provider condition: ...}' || false
        'a debug line of the dispatch' | 'log.debug("executor \'{}\' reported a provider hold ({})", e, r);' || false
    }
}
