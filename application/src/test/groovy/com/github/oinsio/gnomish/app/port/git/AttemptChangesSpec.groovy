package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ChangedPath
import com.github.oinsio.gnomish.gitobjects.ObjectId
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR3, FR4, NFR-R2 of harden-verification-integrity (design D2 as amended 2026-12-04): a run with no
 * round cell — the in-place run, whose host decoration is none — has no attempt range, an answer apart
 * from a listing; and a listing's paths are its own, unaffected by the list it was built from.
 */
class AttemptChangesSpec extends Specification {

    def "FR3, NFR-R2: the local default source answers no range"() {
        expect:
        AttemptChangesSource.NONE.current() instanceof AttemptChanges.NoRange
    }

    def "FR3, NFR-R2: the absent host decoration hands a clone whose source answers no range"() {
        expect:
        HostGitRounds.NONE.attemptClone(Path.of('/clone')).changes(new CurrentRound()).is(AttemptChangesSource.NONE)
    }

    def "FR3: a listing keeps the paths it was built with"() {
        given:
        def paths = [
            new ChangedPath('a.txt', ChangeKind.ADDED)
        ]
        def range = new AttemptRange(ObjectId.of('a' * 40), ObjectId.of('b' * 40))

        when:
        def listed = new AttemptChanges.Listed(range, paths, 1)
        paths << new ChangedPath('b.txt', ChangeKind.DELETED)

        then:
        listed.paths() == [
            new ChangedPath('a.txt', ChangeKind.ADDED)
        ]
    }
}
