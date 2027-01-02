package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * FR5, NFR-R1 of add-signal-transitions (design D16, the single-owner row "staging a round's working
 * copy"; D22 as amended): a working copy is staged for a factory commit in {@code RoundStaging} alone.
 * A {@code git add} at any other site skips what an ignore rule covers, in silence, and a round's
 * answer file is lost with it.
 *
 * <p>The scan covers every production source with comments stripped, and both spellings: the argv
 * handed to a git runner and the text of a script a box runs. {@code test-fixtures/src/main} is left
 * out: its files play the gnome and the operator, whose own staging the ignore rules do govern.
 */
class RoundStagingOwnerSpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    private static final String OWNER = GIT + 'RoundStaging.java'

    /** {@code git add} with an option: {@code "add", "-A"} as arguments, or {@code git add} in script text. */
    private static final Pattern STAGING = ~/"add",\s*"-|\bgit(\s+-c\s+\S+)*\s+add\b/

    /** The sites that take the staging, or the removal of what it would take, from the owner. */
    private static final Set<String> CONSUMERS = [
        'EnvironmentSalvage.java',
        'GitAttemptPersistence.java',
        'GitTaskRepository.java',
        'InBoxSnapshot.java',
        'WorktreeResync.java',
        'WorktreeSalvage.java',
        'WorktreeSnapshot.java',
    ].collect { GIT + it } as Set

    private static List<File> sources() {
        RepoSourceTree.productionSources {
            !it.startsWith('test-fixtures/')
        }
    }

    private static boolean stages(String source) {
        STAGING.matcher(RepoSourceTree.stripComments(source)).find()
    }

    def "FR5, NFR-R1: no production source outside the owner spells a staging of the working copy"() {
        given:
        def sources = sources()

        expect: 'the scan reached the tree, and the owner in it'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.findAll {
            stages(it.text)
        }.collect { RepoSourceTree.relative(it) } == [OWNER]
    }

    def "FR5, NFR-R1: every consumer takes the staging from the owner, and no other file does"() {
        expect:
        sources().findAll {
            RepoSourceTree.relative(it) != OWNER && RepoSourceTree.code(it) =~ /\bRoundStaging\b/
        }.collect { RepoSourceTree.relative(it) } as Set == CONSUMERS
    }

    // Over a clean tree the detector fires on the owner alone, so seeded lines tell it from a broken one.
    def "the detector reads #shape as a staging: #detected"() {
        expect:
        stages(source) == detected

        where:
        shape | source || detected
        'a runner argv' | 'runner.run(worktree, "add", "-A");' || true
        'an argv over two lines' | 'runner.run(worktree, "add",\n    "--all");' || true
        'a script' | 'String S = "git add -A && git status";' || true
        'a script under a configuration' | 'String S = "git -c core.hooksPath= add .";' || true
        'the linked worktree command' | 'runner.run(clone, "worktree", "add", path, branch);' || false
        'a verb of the command line' | 'case "add" -> Verb.ADD;' || false
        'a comment' | '// runner.run(worktree, "add", "-A")' || false
    }
}
