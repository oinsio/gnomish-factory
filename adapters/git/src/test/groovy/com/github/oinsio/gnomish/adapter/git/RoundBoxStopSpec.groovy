package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, NFR-R5 of harden-verification-integrity (design D13 as amended 2026-12-02; ADR 0021, Running →
 * AwaitingVerdict): the round box stops the recorded box after its round's closing harvest and
 * remembers it. The stopped box is still the recorded one, whose guard position the round's record
 * carries, but no write reaches it: {@code running()} and {@code requireCurrent()} answer only a box
 * that is not stopped, and the next round's key disposes it as before.
 */
class RoundBoxStopSpec extends Specification {

    static final String TASK = 'RB-1'
    static final String SHA_A = 'a'.repeat(40)
    static final String SHA_B = 'b'.repeat(40)

    @TempDir
    Path tempDir

    CurrentRound rounds = new CurrentRound()
    List<String> stopped = []
    List<String> disposed = []
    int created

    private RoundBox box() {
        new RoundBox({ RoundToken served ->
            def id = 'box' + (++created)
            [materialize: { String branch, String pin -> },
                stop: { -> stopped << id },
                dispose: { -> disposed << id }] as TaskExecutionEnvironment
        }, new GitProcessRunner(), tempDir, TASK, rounds)
    }

    def "FR8, D13: stop stops the recorded box once and remembers it — still current, no longer running"() {
        given:
        def live = box()
        def recorded = live.forRound(RoundToken.of(SHA_A), TestLaws.recording())

        when:
        live.stop()

        then:
        stopped == ['box1']
        live.current().get().is(recorded)
        live.running().isEmpty()

        when: 'a write that only a running round makes asks for the box'
        live.requireCurrent()

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains('stopped after its harvest')
    }

    def "FR8, D13: a stop before any box is recorded stops nothing"() {
        given:
        def live = box()

        when:
        live.stop()

        then:
        stopped.isEmpty()
        disposed.isEmpty()
    }

    def "FR8, D13: the next round's key disposes the stopped box and the box created for it runs"() {
        given:
        def live = box()
        live.forRound(RoundToken.of(SHA_A), TestLaws.recording())
        live.stop()

        when:
        def next = live.forRound(RoundToken.of(SHA_B), TestLaws.recording())

        then:
        disposed == ['box1']
        live.running().get().is(next)
        live.requireCurrent().is(next)
    }

    def "FR8, D13: a box is remembered as stopped before the runtime is asked, so a refused stop still takes no write"() {
        given:
        def live = new RoundBox({ RoundToken served ->
            [materialize: { String branch, String pin -> },
                stop: {
                    -> throw new IllegalStateException('runtime refused the stop')
                }] as TaskExecutionEnvironment
        }, new GitProcessRunner(), tempDir, TASK, rounds)
        live.forRound(RoundToken.of(SHA_A), TestLaws.recording())

        when:
        live.stop()

        then:
        thrown(IllegalStateException)
        live.running().isEmpty()
    }
}
