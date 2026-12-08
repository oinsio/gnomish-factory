package com.github.oinsio.gnomish.e2e

import java.nio.file.Files
import java.nio.file.Path

/**
 * The working copies the paid arbiter smoke ({@code PaidSmokeDecisionArbiterSpec}, task 8.2 of
 * add-decision-arbiter, M1) runs against, and the forks it names: one committed tree, {@code
 * .gnomish-fixtures/paid-smoke-arbiter}, whose one stage asks about the fork the task names, and two
 * copies of it. The arbitrated copy is the tree as committed; the control copy is the same tree with
 * the stage's {@code decisions:} section cut off, so "the same fork with no arbiter configured" is
 * the same stage, instructions and task text, by construction rather than by a second tree kept in
 * step by hand.
 *
 * <p>Shared with {@link PaidSmokeArbiterFixtureSpec}, which loads both copies in every build: the
 * paid spec runs only by hand, so a manifest that stopped loading would otherwise surface only when
 * money is spent on it.
 *
 * <p>Implements M1 of add-decision-arbiter (test support).
 */
final class PaidSmokeArbiterFixture {

    private PaidSmokeArbiterFixture() {}

    static final String NAME = 'paid-smoke-arbiter'

    static final String STAGE = 'pick-file'

    static final String STAGE_FILE = ".gnomish/stages/${STAGE}/stage.yaml"

    /** The line the control copy's manifest is cut at: the arbiter's section, kept last. */
    static final String DECISIONS_SECTION = '\ndecisions:\n'

    /** The fork the rules file covers (its Rule 1), and the option that rule chooses. */
    static final Fork COVERED = new Fork('Which file name should the new file use?', 'alpha.txt', 'beta.txt')

    static final String COVERED_CHOICE = 'beta.txt'

    /** A fork no rule covers: the rules file says to decline it. */
    static final Fork UNCOVERED = new Fork('Which licence should the project adopt?', 'mit.txt', 'apache.txt')

    /** A fork the task names: the question and the two options the gnome is told to ask with. */
    static final class Fork {
        final String question
        final String first
        final String second

        Fork(String question, String first, String second) {
            this.question = question
            this.first = first
            this.second = second
        }

        /** The task text a run passes as {@code --task}. */
        String task() {
            "Question: ${question} Options: ${first}, ${second}"
        }

        List<String> options() {
            [first, second]
        }
    }

    /** @return a fresh git working tree of the committed fixture, the arbiter configured */
    static Path arbitrated() {
        hostBound(E2eGitTree.copyOf(NAME))
    }

    /** @return a fresh git working tree of the same fixture, its stage's {@code decisions:} section cut off */
    static Path control() {
        Path copy = E2eGitTree.copyOf(NAME)
        Path manifest = copy.resolve(STAGE_FILE)
        String text = Files.readString(manifest)
        int cut = text.indexOf(DECISIONS_SECTION)
        assert cut> 0: "${STAGE_FILE} has no decisions section to cut"
        Files.writeString(manifest, text.substring(0, cut + 1))
        hostBound(copy)
    }

    /** @return the tree, registered in the harness home with the host binding */
    private static Path hostBound(Path copy) {
        E2eProcessHarness.projectConfig(copy, 'factory:\n  bindings:\n    default: host\n')
        copy
    }
}
