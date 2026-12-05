package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ChangedPath
import com.github.oinsio.gnomish.domain.verification.ProtectedChange
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob
import com.github.oinsio.gnomish.domain.verification.ProtectedPathMatcher
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR3, FR4, NFR-R2 of harden-verification-integrity (design D2 as amended 2026-12-04, D3, D8): the run's
 * attempt changes with the law's matcher, the one value both readers take — {@code diff-scope} the whole
 * listing, a {@code verdict} request the protected changes through the same step. A law with no glob
 * reads nothing; a law with globs whose attempt cannot be listed has an unknown list, never an empty one.
 */
class ProtectedAttemptChangesSpec extends Specification {

    static final AttemptRange RANGE = new AttemptRange(ObjectId.of('a' * 40), ObjectId.of('b' * 40))
    static final ProtectedGlob CONFIG = glob('config/**')

    int reads

    AttemptChangesSource answering(AttemptChanges answer) { {

            ->
            reads++
            answer
        } as AttemptChangesSource
    }

    static ProtectedGlob glob(String text) {
        (ProtectedGlob.parse(text) as ProtectedGlob.Parsed.Accepted).glob()
    }

    static AttemptChanges.Listed listed(ChangedPath... paths) {
        new AttemptChanges.Listed(RANGE, paths as List, 3)
    }

    def "FR3: the whole listing is the source's answer, read anew each time"() {
        given:
        def answer = listed(new ChangedPath('a.txt', ChangeKind.ADDED))
        def changes = new ProtectedAttemptChanges(answering(answer), new ProtectedPathMatcher([CONFIG]))

        expect:
        changes.current().is(answer)
        changes.current().is(answer)
        reads == 2
    }

    def "FR3, FR4: a listing's protected changes are the matcher's, in the listing's order"() {
        given:
        def changes = new ProtectedAttemptChanges(AttemptChangesSource.NONE, new ProtectedPathMatcher([CONFIG]))

        expect:
        changes.protectedIn(listed(
                        new ChangedPath('config/b.yaml', ChangeKind.DELETED),
                        new ChangedPath('src/a.java', ChangeKind.MODIFIED),
                        new ChangedPath('config/a.yaml', ChangeKind.ADDED))) == new ProtectedChanges([
                    new ProtectedChange('config/b.yaml', CONFIG, ChangeKind.DELETED),
                    new ProtectedChange('config/a.yaml', CONFIG, ChangeKind.ADDED)
                ])
    }

    def "FR4: a verdict request's read of a listed attempt is the listing's protected changes"() {
        given:
        def changes = new ProtectedAttemptChanges(
                answering(listed(new ChangedPath('config/t.yaml', ChangeKind.MODIFIED), new ChangedPath('x', ChangeKind.ADDED))),
                new ProtectedPathMatcher([CONFIG]))

        expect:
        changes.read() == new ProtectedAttemptChanges.Read.Known(new ProtectedChanges([
            new ProtectedChange('config/t.yaml', CONFIG, ChangeKind.MODIFIED)
        ]))
        reads == 1
    }

    def "FR4: a law with no protected glob reads a known empty list without asking the source"() {
        given:
        def changes = new ProtectedAttemptChanges(answering(new AttemptChanges.NoRange()), new ProtectedPathMatcher([]))

        expect:
        changes.read() == new ProtectedAttemptChanges.Read.Known(new ProtectedChanges([]))
        reads == 0
    }

    def "FR4, NFR-R2: with globs declared, #answer.class.simpleName is an unknown list naming why"() {
        given:
        def changes = new ProtectedAttemptChanges(answering(answer), new ProtectedPathMatcher([CONFIG]))

        when:
        def read = changes.read() as ProtectedAttemptChanges.Read.Unknown

        then:
        read.why() == why
        read.details() == details

        where:
        answer | why | details
        new AttemptChanges.NoRange() | 'this run has no attempt range: it has no attempt commit and no task base' | null
        new AttemptChanges.Unreadable(UntrustedText.subprocess('fatal: bad object')) |
                'the attempt range cannot be read' | UntrustedText.subprocess('fatal: bad object')
    }
}
