package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8 of harden-verification-integrity (design D11): the run's round box, the round role's live box
 * keyed by the round's token. Each box is created at the commit the record names for its round — the
 * round's last registered commit when the run's cell holds that round with registered commits (a
 * round restored from its pending record), the token's tip otherwise — and the first box before the
 * engine is the box of the round about to open on the branch tip.
 */
class RoundBoxSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'RB-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)
    static final String SHA_A = 'a'.repeat(40)
    static final String SHA_B = 'b'.repeat(40)
    static final String SHA_C = 'c'.repeat(40)

    @TempDir
    Path tempDir

    CurrentRound rounds = new CurrentRound()
    List<List> created = []
    List<String> materialized = []
    List<String> disposed = []

    private RoundBox box(Path cloneDir = tempDir) {
        new RoundBox({ RoundToken served ->
            def id = 'box' + (created.size() + 1)
            created << [id, served]
            [materialize: { String branch, String pin ->
                    materialized << "${id}:${branch}@${pin}".toString()
                },
                dispose: { -> disposed << id }] as TaskExecutionEnvironment
        }, new GitProcessRunner(), cloneDir, TASK, rounds)
    }

    def "FR8, D11: a round's box is created for its token, at the tip the token names"() {
        given:
        def live = box()
        rounds.open(RoundToken.of(SHA_A))

        when:
        def environment = live.forRound(RoundToken.of(SHA_A))

        then:
        created == [
            ['box1', RoundToken.of(SHA_A)]
        ]
        materialized == [
            "box1:${BRANCH}@${SHA_A}".toString()
        ]
        live.requireCurrent().is(environment)
    }

    def "FR8, D11: a restored round is created at its last registered commit, above the token's tip"() {
        given: 'the cell restored a round: its snapshot, then a pending commit landed on it'
        rounds.open(RoundToken.of(SHA_A))
        rounds.snapshotted(SHA_B, RoundClose.PENDING)
        rounds.pendingRegistered(SHA_C)

        when:
        box().forRound(RoundToken.of(SHA_A))

        then:
        materialized == [
            "box1:${BRANCH}@${SHA_C}".toString()
        ]
    }

    def "FR8, D11: a round other than the one the cell holds is created at its own tip"() {
        given: 'the cell holds a restored round under another token'
        rounds.open(RoundToken.of(SHA_A))
        rounds.snapshotted(SHA_B, RoundClose.PENDING)

        when:
        box().forRound(RoundToken.of(SHA_C))

        then:
        materialized == [
            "box1:${BRANCH}@${SHA_C}".toString()
        ]
    }

    def "FR8, D11: a new token retires the previous box and creates another; the same token keeps it"() {
        given:
        def live = box()

        when:
        def first = live.forRound(RoundToken.of(SHA_A))
        def again = live.forRound(RoundToken.of(SHA_A))
        def next = live.forRound(RoundToken.of(SHA_B))

        then:
        again.is(first)
        !next.is(first)
        created*.get(0) == ['box1', 'box2']
        disposed == ['box1']
    }

    def "FR8: the first box is the box of the round about to open on the branch tip"() {
        given:
        def clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'seed.txt', 'seed')
        gitOutput(clone, 'branch', BRANCH)
        def tip = gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH)
        def live = box(clone)

        when:
        def first = live.first()

        then:
        first != null
        created == [['box1', RoundToken.of(tip)]]
        materialized == [
            "box1:${BRANCH}@${tip}".toString()
        ]

        and: 'the round that then opens on that tip gets the same box'
        live.forRound(RoundToken.of(tip)).is(first)
    }

    def "no round box is recorded before the first one: current is empty and requireCurrent refuses"() {
        given:
        def live = box()

        expect:
        live.current().isEmpty()

        when:
        live.requireCurrent()

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains('no round box yet')
    }

    def "dispose disposes the recorded box and empties the record"() {
        given:
        def live = box()
        live.forRound(RoundToken.of(SHA_A))

        when:
        live.dispose()

        then:
        disposed == ['box1']
        live.current().isEmpty()
    }
}
