package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.sandbox.ProcessStartException
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of tighten-spec-contract (design D13); FR17 of harden-verification-integrity (design D21): the
 * in-box salvage answers what it came to — a salvage commit the factory landed with its register, a
 * box that owed nothing, or an environment lost before its content was read — so a tip the gnome
 * left is never registered, and only a settled box may go.
 */
class EnvironmentSalvageHarvestedSpec extends Specification implements BareGitRepoFixture {

    static final String BRANCH = TaskIdSanitizer.branchName('SALV-H')

    @TempDir
    Path tempDir

    Path cloneDir

    private LocalBoxEnvironment box(Closure<LocalBoxEnvironment> make) {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        new File(cloneDir.toFile(), 'seed.txt').text = 'seed'
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        // The branch starts at a registered closing commit, as STARTED leaves it (design D13).
        gitOutput(cloneDir, 'update-ref', 'refs/gnomish-factory/' + BRANCH.substring('gnomish/'.length()), 'refs/heads/' + BRANCH)
        LocalBoxEnvironment box = make.call(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        box
    }

    def "FR13: a salvage commit that was made and harvested answers landed"() {
        given:
        def box = box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir)
        }
        new File(box.workingCopy.toFile(), 'work.txt').text = 'interrupted round'

        expect:
        new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H') == SalvageOutcome.LANDED
    }

    def "FR13: nothing to salvage answers owed nothing"() {
        expect:
        new EnvironmentSalvage(box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir)
        }, ClaimEpochSource.NONE, SalvageImports.over(cloneDir))
        .salvageHarvested('SALV-H') == SalvageOutcome.OWED_NOTHING
    }

    def "FR13: a box lost before the commit answers environment lost"() {
        given:
        def box = box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir) {
                @Override
                ExecHandle exec(ExecCommand command) {
                    if (command.command()[2].contains('commit -m')) {
                        throw new ProcessStartException('container gone', new IOException('no runtime'))
                    }
                    super.exec(command)
                }
            }
        }
        new File(box.workingCopy.toFile(), 'work.txt').text = 'interrupted round'

        expect:
        LogCaptureSupport.capture(EnvironmentSalvage, Level.INFO) {
            assert new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H') == SalvageOutcome.ENVIRONMENT_LOST
        }
    }

    def "FR13: a working copy git cannot read answers environment lost, with one warning"() {
        given: 'a box whose repository is gone, its directory still there'
        def box = box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir)
        }
        box.workingCopy.resolve('.git').toFile().deleteDir()

        when:
        def outcome
        def events = LogCaptureSupport.capture(EnvironmentSalvage, Level.WARN) {
            outcome = new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H')
        }

        then:
        outcome == SalvageOutcome.ENVIRONMENT_LOST
        events*.formattedMessage.every {
            it.startsWith(OperatorEvent.SALVAGE_SKIPPED_ENVIRONMENT_LOST.head())
        }
        events.size() == 1
        events[0].formattedMessage.contains('taskId=SALV-H')
    }

    def "FR13: a salvage commit whose harvest failed answers environment lost"() {
        given:
        def box = box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir) {
                @Override
                void harvest() {
                    throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
                }
            }
        }
        new File(box.workingCopy.toFile(), 'work.txt').text = 'interrupted round'

        expect:
        LogCaptureSupport.capture(EnvironmentSalvage, Level.INFO) {
            assert new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H') == SalvageOutcome.ENVIRONMENT_LOST
        }
    }

    // Scenario: git/git-task-persistence / Refused content is not durable
    def "FR13: a salvage whose range changes a factory-owned path is refused, and the branch does not move"() {
        given: 'the gnome committed a forged state.json in its box, and left work behind'
        def box = box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir)
        }
        def before = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
        Files.createDirectories(box.workingCopy.resolve('.gnomish-task'))
        Files.writeString(box.workingCopy.resolve('.gnomish-task/state.json'), '{"forged":true}')
        gitOutput(box.workingCopy, 'add', '-A')
        gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnome')
        new File(box.workingCopy.toFile(), 'work.txt').text = 'interrupted round'

        when:
        new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H')

        then:
        def ex = thrown(RoundBoundaryViolationException)
        ex.message.contains('.gnomish-task/state.json')
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH) == before
    }

    def "FR13, D21: factory-owned dirt alone is no salvage, #gnome"() {
        given: 'a branch carrying state.json, and a box whose only dirt is under the state directory'
        def box = box { Path clone, Path dir ->
            Files.createDirectories(clone.resolve('.gnomish-task'))
            Files.writeString(clone.resolve('.gnomish-task/state.json'), '{"recorded":true}')
            commitAll(clone)
            gitOutput(clone, 'branch', '-f', BRANCH)
            gitOutput(clone, 'update-ref', 'refs/gnomish-factory/SALV-H', 'refs/heads/' + BRANCH)
            new LocalBoxEnvironment(clone, dir)
        }
        def before = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
        if (committed) {
            new File(box.workingCopy.toFile(), 'work.txt').text = 'committed by the gnome'
            gitOutput(box.workingCopy, 'add', '-A')
            gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnome')
        }
        Files.writeString(box.workingCopy.resolve('.gnomish-task/state.json'), '{"stale":true}')

        when:
        def outcome = new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H')

        then: 'no salvage of the dirt; the restore put the recorded state back in the box'
        outcome == expected
        Files.readString(box.workingCopy.resolve('.gnomish-task/state.json')) == '{"recorded":true}'
        def tip = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/SALV-H') == tip
        gitOutput(cloneDir, 'show', tip + ':.gnomish-task/state.json') == '{"recorded":true}'

        and: 'a gnome commit the branch never took is owed, and lands by its content alone'
        (tip != before) == committed
        !committed || gitOutput(cloneDir, 'show', tip + ':work.txt') == 'committed by the gnome'

        where:
        committed | gnome | expected
        true | 'with a gnome commit above the register' | SalvageOutcome.LANDED
        false | 'with the box HEAD already on the branch' | SalvageOutcome.OWED_NOTHING
    }

    def "FR13: a salvage the import cannot judge fails the salvage, naming the read"() {
        given: 'a clone whose task branch is gone'
        def box = box { Path clone, Path dir ->
            new LocalBoxEnvironment(clone, dir)
        }
        gitOutput(cloneDir, 'update-ref', '-d', 'refs/heads/' + BRANCH)
        new File(box.workingCopy.toFile(), 'work.txt').text = 'interrupted round'

        when:
        new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested('SALV-H')

        then:
        def ex = thrown(GitSalvageFailedException)
        ex.message.contains('refs/heads/' + BRANCH)
    }
}
