package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.app.TakeCommands
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The identity of design D11 of fix-untruthful-operator-reports, row {@code RecordedUsage}, and of
 * D8's NFR-R1 on a real repository and real {@code take} pickups ({@link FinishUsageWorld}): the
 * finish report of a delivered task and {@code gnomish usage --markdown} on the same tip state one
 * usage, the last stage's rounds included, and a finish recovered after a kill an hour later posts
 * the usage of a run that was not killed.
 *
 * <p>What is compared: the usage section of each text, from its heading through its source line.
 * The agreement compares every row of its three tables cell by cell, and the whole section with the
 * elapsed figure taken out: the command ends the elapsed time at its own clock, the finish at the
 * end of the last recorded round (D8), so that one figure differs by design. The recovery compares
 * the whole section, the elapsed figure included, since both finishes end it on the record.
 *
 * <p>FR10, NFR-R1 of fix-untruthful-operator-reports.
 */
class FinishUsageIdentitySpec extends Specification implements FinishUsageWorld {

    @TempDir
    Path root

    /** The directory the current run's project, origin and factory home live in. */
    Path tempDir

    def cleanup() {
        logs?.detach()
    }

    // FR10, D8, D11: the finish report and the usage command read one record and render it alike.
    // Scenario: tracker/tracker-take / The report and the usage command agree
    // Scenario: tracker/tracker-take / The posting round is not missing
    def "FR10: the finish report of a delivered task and gnomish usage --markdown on its tip state the same usage"() {
        given: 'a task of three stages, delivered after a failed build round'
        tempDir = root
        def finish = usageOf(deliveredFinish(false))

        when: 'the usage command reads the delivered branch two hours after the first round'
        def command = usageOf(usageMarkdown(TakeCommands.START.plus(Duration.ofHours(2))))

        then: 'every row of the stage, role and model tables is the same, cell by cell'
        def table = rows(finish)
        table == rows(command)
        table*.first() == [
            'build',
            'test',
            'ship',
            '**Total**',
            'transform (gnome)',
            'claude-fake-main-1'
        ]

        and: 'so is the whole usage but the elapsed figure, which the command ends at its clock'
        withoutElapsed(finish) == withoutElapsed(command)
        finish.contains("Elapsed from the first round: ${recordedElapsed()},")
        command.contains('Elapsed from the first round: 2 h,')

        and: 'the failed round is the build stage\'s, and the last stage, whose pass posted the finish, has its round'
        table[0][1] == '2'
        table[2][1] == '1'
        table[2][4] == table[1][4]
        table[3][1] == '4'
        finish.contains('Rounds 4, ')
    }

    // NFR-R1, D8: the usage of a finish depends on the branch's record only.
    // Scenario: tracker/tracker-take / A recovered finish posts the same usage
    def "NFR-R1: a finish recovered an hour after a kill behind the completed outcome posts the usage of a run not killed"() {
        given: 'one run delivered as it ran'
        tempDir = Files.createDirectories(root.resolve('fresh'))
        def fresh = usageOf(deliveredFinish(false))
        logs.detach()

        when: 'the same task in another run is killed at its tracker finish and finished by a pickup an hour later'
        tempDir = Files.createDirectories(root.resolve('killed'))
        def recovered = usageOf(deliveredFinish(true))

        then: 'the two usages are the same, figure by figure, the elapsed time ending at the last recorded round'
        recovered == fresh
        rows(recovered) == rows(fresh)
        recovered.contains("Elapsed from the first round: ${recordedElapsed()},")
    }
}
