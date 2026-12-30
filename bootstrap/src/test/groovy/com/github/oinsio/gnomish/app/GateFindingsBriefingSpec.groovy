package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.GateSignals.APPROVED
import static com.github.oinsio.gnomish.app.GateSignals.followed
import static com.github.oinsio.gnomish.app.GateSignals.heldAtGate
import static com.github.oinsio.gnomish.app.GateSignals.law

import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The findings of a signal a {@code manual} stage gave (FR11, FR12 of add-signal-transitions), end to end
 * on both lifecycle media over a bare origin: the agent's reply gives them, the gate's commit holds them
 * with the pending signal, another instance's approval commit moves them to the visit it opens, and the
 * prompt of the round that runs there lists them. The values compared are the record's, read from origin
 * through the production parse.
 */
class GateFindingsBriefingSpec extends Specification implements MismatchResumes, AppAssemblyFixture {

    private static final String TASK = 'GATE-FINDINGS-1'
    private static final String NEXT_ROUND = 'plain-round'

    /** What the fake agent's scenario gives with its signal. */
    private static final List<VerdictAnswer.Result> FINDINGS = [
        new VerdictAnswer.Result(ResultLevel.ERROR, new Finding('load may answer null', 'src/Foo.java', null),
        FindingFingerprint.of(Optional.of('missing-null-check'), Optional.of('src/Foo.java'), Optional.of('Foo.load'))),
        new VerdictAnswer.Result(ResultLevel.NOTE, new Finding('the changelog is not updated', 'CHANGELOG.md', null),
        FindingFingerprint.of(Optional.of('changelog'), Optional.of('CHANGELOG.md'), Optional.empty()))
    ]

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / The pending signal rides the passing round's commit
    def "FR11, FR12: on #medium, the findings a gate holds are told to the stage another instance's approval sends the task to"() {
        given: 'a manual pass with a signal and two findings, parked at its gate'
        def parking = mediumOf(medium)
        parking.park(TASK, law(), 'signal-with-findings-then-signalless')
        def history = new BranchHistory(parking.origin(), TASK)
        def parked = history.tip()

        expect:
        heldAtGate(history.state(parked), FINDINGS)

        when: 'a second instance approves the gate and starts the round of the target'
        def standIn = Files.createDirectories(tempDir.resolve('stand-in'))
        def agent = testProperties(agentCliBinary: StandIn.link(standIn.resolve(NEXT_ROUND), 'agent-capturing-round').toString())
        if (medium == 'host') {
            new HostContinuationMedium(tempDir.resolve('second'), parking.origin()).resume(TASK, law(), agent, null, TaskGitFixture.real())
        } else {
            parking.resume(TASK, law(), NEXT_ROUND, null)
            def record = history.record(history.after(parked).first())
            (parking as ContainerContinuationMedium).drive(TASK, law(), agent, record.context(), history.state(history.after(parked).first()))
        }
        def approval = history.after(parked).first()

        then: 'the one approval commit carries them over with the signal'
        history.subject(approval) == APPROVED
        followed(history.state(parked), history.state(approval), FINDINGS)

        and: 'the prompt of the round that ran there lists both'
        def prompt = Files.readString(standIn.resolve("${NEXT_ROUND}.log")).split('\n---\n').first()
        prompt.contains('A signal sent the task to this stage.\n- signal: needs-revision\n- source: stage\n- from stage: build\n')
        prompt.contains('- error: load may answer null\n  location: src/Foo.java\n- note: the changelog is not updated\n  location: CHANGELOG.md\n')

        where:
        medium << ['host', 'container']
    }
}
