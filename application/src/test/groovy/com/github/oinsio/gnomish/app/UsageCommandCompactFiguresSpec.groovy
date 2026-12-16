package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.status.UsageMarkdownRenderer
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * UX4, FR10 of fix-untruthful-operator-reports (design D8, task 5.2): {@code gnomish usage
 * --markdown} prints the compact figures a human reads and the role and model tables in a collapsed
 * block, while {@code --json} on the same branch keeps the exact figures. Driven end to end against
 * a real seeded clone, the same way {@link UsageCommandSpec} drives the command.
 */
class UsageCommandCompactFiguresSpec extends Specification implements SeededCloneFixture, StdoutCaptureFixture {

    @TempDir
    Path tempDir

    def setup() {
        setupSeededClone()
    }

    /** One round of 141,200,000 tokens: 141,199,990 input and the fixture's 10 output. */
    private AttemptRecord persistLargeRound(String taskId) {
        def passed = round(taskId, 'implement', 0, AttemptRecord.Result.PASSED, 3_725_000, 141_199_990)
        persistRound(taskId, TaskState.atStageStart('implement').recordUnburnedRound(passed, ExecutorVersions.none()), 'implement', 0)
        passed
    }

    private String usage(String taskId, VirtualClock clock, String... flags) {
        def args = new DefaultApplicationArguments(*([
            'usage',
            '--dir=' + cloneDir,
            taskId
        ] + flags.toList()))
        captureStdout {
            new UsageCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), liveConsole(), clock).run(args)
        }
    }

    // Scenario: tracker/tracker-take / A large figure is shown with a unit
    def "UX4: a task of 141,200,000 tokens and 1 h 2 min 5 s reads 141.2M and the time in hours, minutes and seconds; --json keeps the exact figures"() {
        given:
        def passed = persistLargeRound('PROJ-9')
        def clock = new VirtualClock(passed.startedAt().plusSeconds(3725))

        when:
        def markdown = usage('PROJ-9', clock, '--markdown')
        def json = usage('PROJ-9', clock, '--json')

        then: 'the totals lines and the stage table carry the compact figures'
        markdown.startsWith(UsageMarkdownRenderer.HEADING + '\n')
        markdown.contains('Elapsed from the first round: 1 h 2 min 5 s, time parked for a human included; ' +
                'agent time 1 h 2 min 5 s, checks time 0 s.')
        markdown.contains('Rounds 1, tokens 141.2M, cost at least $0.0000; cost incomplete: 141.2M tokens unpriced.')
        markdown.contains('| implement | 1 | 1 h 2 min 5 s | 0 s | 141.2M |')
        !markdown.contains('141200000')

        and: 'the role and model tables sit inside one collapsed block'
        markdown.indexOf('<details>') <markdown.indexOf('### Tokens per role')
        markdown.indexOf('### Tokens per model') <markdown.indexOf('</details>')
        markdown.contains('| claude-x | 141.2M | 10 | 0 | 0 | 141.2M |')

        and: 'the machine plane carries the exact figures'
        json.contains('141199990')
        !json.contains('141.2M')
    }
}
