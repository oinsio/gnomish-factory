package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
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
        def environment = live.forRound(RoundToken.of(SHA_A), TestLaws.recording())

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
        box().forRound(RoundToken.of(SHA_A), TestLaws.recording())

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
        box().forRound(RoundToken.of(SHA_C), TestLaws.recording())

        then:
        materialized == [
            "box1:${BRANCH}@${SHA_C}".toString()
        ]
    }

    def "FR8, D11: a new token retires the previous box and creates another; the same token keeps it"() {
        given:
        def live = box()

        when:
        def first = live.forRound(RoundToken.of(SHA_A), TestLaws.recording())
        def again = live.forRound(RoundToken.of(SHA_A), TestLaws.recording())
        def next = live.forRound(RoundToken.of(SHA_B), TestLaws.recording())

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
        def first = live.first(TestLaws.recording())

        then:
        first != null
        created == [['box1', RoundToken.of(tip)]]
        materialized == [
            "box1:${BRANCH}@${tip}".toString()
        ]

        and: 'the round that then opens on that tip gets the same box'
        live.forRound(RoundToken.of(tip), TestLaws.recording()).is(first)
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
        refused.message.contains('no round has opened')
    }

    def "dispose disposes the recorded box and empties the record"() {
        given:
        def live = box()
        live.forRound(RoundToken.of(SHA_A), TestLaws.recording())

        when:
        live.dispose()

        then:
        disposed == ['box1']
        live.current().isEmpty()
    }

    // D8 as amended 2026-12-04: the run's law is an argument of the call that may create the box, and
    //     the box is sealed right after its materialize — once per box, never for a recorded one.
    def "FR1: a box is sealed with the run's law right after its materialize, once per box"() {
        given:
        def live = box()
        List<TaskExecutionEnvironment> sealedInto = []
        def law = { TaskExecutionEnvironment env ->
            sealedInto << env
            materialized << 'sealed'
            new LawDir('/law')
        } as EnvironmentLaw
        rounds.open(RoundToken.of(SHA_A))

        when:
        def first = live.forRound(RoundToken.of(SHA_A), law)
        def again = live.forRound(RoundToken.of(SHA_A), law)
        def next = live.forRound(RoundToken.of(SHA_B), law)

        then: 'each created box sealed right after its materialize; the recorded one not again'
        again.is(first)
        sealedInto == [first, next]
        materialized == [
            "box1:${BRANCH}@${SHA_A}".toString(),
            'sealed',
            "box2:${BRANCH}@${SHA_B}".toString(),
            'sealed'
        ]
    }
}
