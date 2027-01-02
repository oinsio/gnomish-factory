package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.LawChanges.RULE_AT_STAGE
import static com.github.oinsio.gnomish.app.LawChanges.changed
import static com.github.oinsio.gnomish.app.LawChanges.recorded
import static com.github.oinsio.gnomish.app.LawChanges.report

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The kill windows of a mismatch parked and returned by {@code gnomish run --resume} (NFR-R1, design
 * D25 of add-signal-transitions), on both lifecycle media over a bare origin.
 */
class RunMismatchKillPointSpec extends Specification implements MismatchResumes {

    private static final String TASK = 'MISMATCH-1'
    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path tempDir

    // D25, "Kill windows": before the park nothing is on the branch, so the next pickup owes the same park
    def "NFR-R1: on #medium, a resume killed before the park of a mismatch leaves the branch as it was, and the next one records the park"() {
        given:
        def m = mediumOf(medium)
        m.record(TASK, recorded(RULE_AT_STAGE))
        def law = changed(RULE_AT_STAGE, m)
        def history = new BranchHistory(m.origin(), TASK)
        def before = history.commits()

        when:
        m.resumeKilledAt(ResumeKill.BEFORE_PARK, TASK, law, 'plain-round', null)

        then:
        thrown(RunKills.SimulatedKill)
        history.commits() == before

        when:
        def end = m.resume(TASK, law, 'plain-round', null)

        then:
        reportOf(end) == report(RULE_AT_STAGE)
        history.after(before.last()).size() == 1
        parkedReport(history) == report(RULE_AT_STAGE)

        where:
        medium << MEDIA
    }

    // D25, "Kill windows": the return's commit is the interrupted-run shape, continued with no second return
    def "NFR-R1: on #medium, a return of a mismatch killed after its commit is continued from the recorded position by the next resume"() {
        given:
        def m = mediumOf(medium)
        m.record(TASK, recorded(RULE_AT_STAGE))
        def law = changed(RULE_AT_STAGE, m)
        m.resume(TASK, law, 'plain-round', null)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        m.resumeKilledAt(ResumeKill.AFTER_RETURN, TASK, law, 'plain-round', null)

        then:
        thrown(RunKills.SimulatedKill)
        history.after(parked).size() == 1
        def killed = history.tip()
        returned(history, killed, recorded(RULE_AT_STAGE))

        when:
        def end = m.resume(TASK, law, 'plain-round', null)

        then:
        stageRun(end) == 'build'
        history.after(killed).every {
            history.subject(it) != 'gnomish: task resumed'
        }

        where:
        medium << MEDIA
    }
}
