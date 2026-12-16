package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D11 of fix-untruthful-operator-reports, first single-owner row, "Enforced by": a lifecycle
 * commit is named by its event, and the two texts that name it each have one owner. The anchor
 * line's sentence is spelled only by {@code LifecycleAnchor}, so no second emitter can log a
 * lifecycle commit under a label of its own (design D10, the former declared pair of two log
 * statements). The factory's subject namespace {@code gnomish: } is spelled only by {@code
 * ServiceCommitMessages}, so every service subject — the lifecycle subjects, the round, salvage and
 * the {@code RoundSubject} wire forms, which take the prefix from it — and the range rule's reader
 * of that namespace ({@code GnomeRangeInspection}) take one string, and no writer can assemble a
 * lifecycle subject beside the event (design D6). The banned shape is a string literal that
 * opens with the whole namespace, not only {@code gnomish: task }: the cleanup subject has no
 * {@code task } word, and a reader that classifies service subjects by a second copy of the prefix
 * is the drift this row removes. A tracker comment ({@code adapters/github}, {@code 🤖 gnomish:
 * claimed by …}) is no subject: it opens with its marker, and the literal shape leaves it out.
 *
 * <p>Scope: every module's {@code src/main} except {@code test-fixtures} (test code that builds
 * commits of its own, {@code GitObjectsFixture}'s {@code gnomish: test}), {@code build-logic} and
 * {@code build-checks} (the build's own code), as in {@link TimeSourceOwnerBoundarySpec}. Comments
 * are stripped, so prose naming either text is not a finding. Each owner is asserted reached and
 * still spelling its text, so a moved owner fails here instead of leaving a dead entry.
 *
 * <p>FR1, FR2 of fix-untruthful-operator-reports.
 */
class LifecycleEventOwnerSpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    static final List<Map> RULES = [
        [name: 'the anchor sentence', pattern: ~/lifecycle commit written/, owner: GIT + 'LifecycleAnchor.java'],
        // A string literal that opens with the namespace: a commit subject starts with it. The tracker
        //     comments of adapters/github ("🤖 gnomish: claimed by …") are another plane and open
        //     with the marker, so they are not subjects and are not matched.
        [name: 'the subject prefix', pattern: ~/"gnomish: /, owner: GIT + 'ServiceCommitMessages.java'],
    ]

    /** The factory's production sources by relative path, comments stripped; see the class javadoc. */
    static Map<String, String> factoryCode() {
        RepoSourceTree.productionSources { String path ->
            !(path.startsWith('test-fixtures/') || path.startsWith('build-logic/') || path.startsWith('build-checks/'))
        }.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    // FR1, FR2: each text lives in its one owner, and the scan reached that owner
    def "FR1, FR2: #rule.name is spelled in exactly one production file, its owner"() {
        given:
        def code = factoryCode()

        expect: 'the scan really reached the tree and the owner, which still spells the text'
        code.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        code.containsKey(rule.owner)
        code[rule.owner] =~ rule.pattern

        and: 'no other file spells it in code'
        code.findAll { path, text ->
            text =~ rule.pattern
        }.keySet() == [rule.owner] as Set

        where:
        rule << RULES
    }

    // The detector: a spelling in code is found, a mention in a comment is not
    def "the detector: #shape"() {
        expect:
        RULES.findAll {
            RepoSourceTree.stripComments(source) =~ it.pattern
        }*.name == names

        where:
        shape | source || names
        'a second anchor emitter' | 'log.info("task lifecycle commit written for task {}", id);' || ['the anchor sentence']
        'a lifecycle subject assembled beside the event' | 'String m = "gnomish: task " + word;' || ['the subject prefix']
        'a second copy of the namespace' | 'static final String SERVICE = "gnomish: ";' || ['the subject prefix']
        'the cleanup subject spelled out' | 'return "gnomish: cleanup";' || ['the subject prefix']
        'a mention in a javadoc' | '/** {@code gnomish: task resumed} */\nint x = 1;' || []
        'a mention in a line comment' | '// task lifecycle commit written\nint x = 1;' || []
        'the namespace without its space' | 'String id = "gnomish:" + kind;' || []
        'a tracker comment' | 'String body = "🤖 gnomish: claimed by " + id;' ||[]
    }
}
