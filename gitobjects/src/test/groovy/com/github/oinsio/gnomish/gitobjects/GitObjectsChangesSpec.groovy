package com.github.oinsio.gnomish.gitobjects

import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3, FR4 of harden-verification-integrity (design D2 as amended 2026-12-04): {@link
 * GitObjects#listChanges} lists what changed between two commits out of bare objects — every
 * differing path with its change kind and its lines added and removed, no rename detection, the
 * paths read from {@code NUL}-separated output so an unusual name arrives whole.
 */
class GitObjectsChangesSpec extends Specification implements GitObjectsFixture {

    @TempDir
    Path tempDir

    Path work

    def setup() {
        work = initWorkingRepo(tempDir, 'work')
    }

    private ObjectId commitTree(Map<String, String> files, List<String> gone = []) {
        files.each { rel, content ->
            Path target = work.resolve(rel)
            Files.createDirectories(target.parent)
            Files.writeString(target, content)
        }
        gone.each {
            Files.delete(work.resolve(it))
        }
        commitAll(work, 'step')
        ObjectId.of(gitOutput(work, 'rev-parse', 'HEAD'))
    }

    private GitObjects objects() {
        openGitObjects(work.resolve('.git'), tempDir)
    }

    def "FR3: an addition, a modification and a deletion come back with their kinds and line counts"() {
        given:
        def base = commitTree(['keep.txt': 'a\nb\n', 'gone.txt': 'x\ny\nz\n', 'same.txt': 's\n'])
        def attempt = commitTree(['keep.txt': 'a\nc\nd\n', 'dir/new.txt': 'n\n'], ['gone.txt'])

        expect: 'the unchanged path is absent; each changed one is counted'
        objects().listChanges(base, attempt) as Set == [
            new TreeChange('dir/new.txt', TreeChange.Kind.ADDED, 1, 0),
            new TreeChange('gone.txt', TreeChange.Kind.DELETED, 0, 3),
            new TreeChange('keep.txt', TreeChange.Kind.MODIFIED, 2, 1),
        ] as Set
    }

    def "FR3: a moved file is a deletion and an addition, never a rename"() {
        given:
        def base = commitTree(['src/a.txt': 'one\ntwo\nthree\n'])
        def attempt = commitTree(['moved/a.txt': 'one\ntwo\nthree\n'], ['src/a.txt'])

        expect:
        objects().listChanges(base, attempt) as Set == [
            new TreeChange('moved/a.txt', TreeChange.Kind.ADDED, 3, 0),
            new TreeChange('src/a.txt', TreeChange.Kind.DELETED, 0, 3),
        ] as Set
    }

    def "FR3: a binary change counts no line"() {
        given:
        def base = commitTree(['seed.txt': 's\n'])
        Files.write(work.resolve('blob.bin'), [0, 1, 2, 0] as byte[])
        commitAll(work, 'binary')
        def attempt = ObjectId.of(gitOutput(work, 'rev-parse', 'HEAD'))

        expect:
        objects().listChanges(base, attempt) == [
            new TreeChange('blob.bin', TreeChange.Kind.ADDED, 0, 0)
        ]
    }

    def "FR3: a path holding a tab, a quote and a newline arrives whole"() {
        given:
        def name = 'odd\tna"me\nline.txt'
        def base = commitTree(['plain.txt': 'p\n'])
        def attempt = commitTree([(name): 'q\n'])

        expect:
        objects().listChanges(base, attempt) == [
            new TreeChange(name, TreeChange.Kind.ADDED, 1, 0)
        ]
    }

    def "FR3: a type change reads as a modification"() {
        given:
        def base = commitTree(['link': 'target\n'])
        Files.delete(work.resolve('link'))
        Files.createSymbolicLink(work.resolve('link'), Path.of('elsewhere'))
        commitAll(work, 'type')
        def attempt = ObjectId.of(gitOutput(work, 'rev-parse', 'HEAD'))

        expect:
        objects().listChanges(base, attempt)*.kind() == [TreeChange.Kind.MODIFIED]
    }

    def "FR3: two equal trees list nothing"() {
        given:
        def base = commitTree(['a.txt': 'a\n'])

        expect:
        objects().listChanges(base, base) == []
    }

    def "FR3: a commit git cannot read is refused, never listed as no change"() {
        given:
        def base = commitTree(['a.txt': 'a\n'])
        def unknown = ObjectId.of('0' * 40)

        when:
        objects().listChanges(base, unknown)

        then:
        def failure = thrown(MissingObjectException)
        failure.message.contains(unknown.hex())
    }
}
