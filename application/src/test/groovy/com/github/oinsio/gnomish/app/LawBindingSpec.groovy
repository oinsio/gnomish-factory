package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.ObjectId
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR11, D12 of add-base-ref-resolution: {@link LawBinding} is the one owner of the law-root rule
 * and of "law belongs to this repository", so this pins what each shape says about where law
 * lives — the questions no call site is allowed to answer for itself.
 */
class LawBindingSpec extends Specification {

    private static final Path REPO = Path.of('/projects/widgets')

    // FR11: the working-tree binding resolves the law root itself, so no caller ever spells
    //     `.gnomish` — the load-vs-run divergence D12 closes started with exactly that duplication.
    def "FR11: a working-tree binding roots law at the repository's .gnomish directory"() {
        when:
        def binding = LawBinding.workingTree(REPO)

        then:
        binding instanceof LawBinding.WorkingTree
        (binding as LawBinding.WorkingTree).lawRoot() == REPO.resolve('.gnomish')
    }

    // FR11: a git-objects binding names a revision and nothing else — peeling it to a commit needs
    //     git, which lives an adapter down.
    def "FR11: a revision binding carries the revision verbatim"() {
        when:
        def binding = LawBinding.atRevision(REPO, 'release/1.18')

        then:
        binding == new LawBinding.AtRevision(REPO, 'release/1.18')
    }

    // FR12 of fix-torn-pair-read (design D11): a ref the factory names itself is read by its full
    //     name, so a short one is refused however the binding is built.
    def "FR12: a ref binding carries the full ref name verbatim"() {
        when:
        def binding = LawBinding.atRef(REPO, 'refs/heads/release/1.18')

        then:
        binding == new LawBinding.AtRef(REPO, 'refs/heads/release/1.18')
        (binding as LawBinding.AtRef).refName() == 'refs/heads/release/1.18'
    }

    def "FR12: a ref binding refuses '#refName', which is no full ref name"() {
        when:
        build(refName)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == 'not a full ref name: ' + refName

        where:
        [refName, build] << [
            [
                'release/1.18',
                'HEAD',
                'heads/refs/x',
                ''
            ],
            [
                { LawBinding.atRef(REPO, it) },
                { new LawBinding.AtRef(REPO, it) }
            ]
        ].combinations()
    }

    // FR15, D12 (revised 2026-09-10): after the one peel a binding holds the commit itself, so
    //     re-opening the law resolves nothing and no name survives for a second lookup.
    def "FR15: a commit binding carries the peeled commit verbatim"() {
        given:
        def commit = ObjectId.of('0123456789abcdef0123456789abcdef01234567')

        expect:
        LawBinding.atCommit(REPO, commit) == new LawBinding.AtCommit(REPO, commit)
    }

    // D12: every shape knows the repository its law belongs to — the root the pin guard reads its
    //     repository-relative pin paths from — so law and pin cannot be read from two repositories
    //     by a transposed argument.
    def "D12: every binding shape names the repository its law belongs to (#shape)"() {
        expect:
        binding.repositoryRoot() == REPO

        where:
        shape | binding
        'working tree' | LawBinding.workingTree(REPO)
        'revision' | LawBinding.atRevision(REPO, 'v1.2.3')
        'clone checkout' | LawBinding.atRevision(REPO, GitObjects.HEAD)
        'ref' | LawBinding.atRef(REPO, 'refs/tags/v1.2.3')
        'commit' | LawBinding.atCommit(REPO, ObjectId.of('0123456789abcdef0123456789abcdef01234567'))
    }

    // D12: the law root is the same directory name in both media.
    def "D12: the law root is .gnomish"() {
        expect:
        LawBinding.LAW_ROOT == '.gnomish'
    }
}
