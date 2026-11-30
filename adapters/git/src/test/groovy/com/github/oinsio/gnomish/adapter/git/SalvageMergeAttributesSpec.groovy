package com.github.oinsio.gnomish.adapter.git

import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR17 of harden-verification-integrity (design D21, risk "The merge reads {@code .gitattributes}"):
 * a platform fact of the git floor, measured on every platform CI runs. In a non-bare clone {@code git
 * merge-tree} reads the attributes of the clone's own working tree, not of the trees it merges, so a
 * {@code merge=union} there joins two edits of one line into a clean result; with {@code
 * --attr-source} naming the empty tree it reads none. {@link SalvageMerge} runs in that form, so no
 * attribute file — the clone's or the gnome's — selects a merge driver.
 */
class SalvageMergeAttributesSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    Path clone
    String base
    String register
    String head

    /** Two edits of one line of {@code f}, on two sides of {@code base}; {@code .gitattributes} as given. */
    private void sides(boolean attributesInTrees) {
        clone = initWorkingRepo(tempDir, 'clone')
        Files.writeString(clone.resolve('f'), 'a\nb\nc\n')
        if (attributesInTrees) {
            Files.writeString(clone.resolve('.gitattributes'), 'f merge=union\n')
        }
        commitAll(clone, 'base')
        base = gitOutput(clone, 'rev-parse', 'HEAD')
        Files.writeString(clone.resolve('f'), 'a\nX\nc\n')
        commitAll(clone, 'box')
        head = gitOutput(clone, 'rev-parse', 'HEAD')
        gitOutput(clone, 'checkout', '-q', base)
        Files.writeString(clone.resolve('f'), 'a\nY\nc\n')
        commitAll(clone, 'register')
        register = gitOutput(clone, 'rev-parse', 'HEAD')
        // The clone's own working tree: a union driver there, or none.
        gitOutput(clone, 'checkout', '-q', '--orphan', 'elsewhere')
        gitOutput(clone, 'rm', '-rfq', '.')
    }

    def "FR17: the clone's working-tree attributes select a driver for a plain merge-tree, and none for the salvage merge"() {
        given: 'a union driver in the clone\'s working tree only'
        sides(false)
        Files.writeString(clone.resolve('.gitattributes'), 'f merge=union\n')

        when:
        def plain = new GitProcessRunner().run(clone, 'merge-tree', '--write-tree', '--merge-base=' + base, register, head)

        then: 'the plain form honours it: the two edits are joined, no conflict'
        plain.exitCode() == 0

        and: 'the salvage merge does not: the same edits conflict'
        new SalvageMerge(new GitProcessRunner(), clone).merge(base, register, head) instanceof SalvageMerge.Result.Conflicted
    }

    def "FR17: attributes in the merged trees select no driver"() {
        given: 'a union driver committed in both sides, as a gnome could write it'
        sides(true)

        expect:
        def result = new SalvageMerge(new GitProcessRunner(), clone).merge(base, register, head)
        result instanceof SalvageMerge.Result.Conflicted
        (result as SalvageMerge.Result.Conflicted).paths().forLog() == 'f'
    }
}
