package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR17, NFR-R6 of harden-verification-integrity (design D21): a box proposes content, the factory
 * writes the salvage commit — merged three-way onto the branch in the factory clone, its only parent
 * the branch tip (design D22), a trailer naming the box's {@code HEAD}, and no commit of the box in the
 * branch's history. A box the branch moved past is salvaged onto it, a box whose change the branch
 * also made is superseded, and what is owed is read from the box's {@code HEAD}, so a pass killed
 * before the landing is finished by the next one.
 */
class SalvageImportSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'IMP-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)
    static final String REGISTER = 'refs/gnomish-factory/' + TASK

    @TempDir
    Path tempDir

    Path cloneDir

    /** A clone whose registered branch carries a state file and {@code shared.txt}, and a box on it. */
    private LocalBoxEnvironment box() {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        Files.createDirectories(cloneDir.resolve('.gnomish-task'))
        Files.writeString(cloneDir.resolve('.gnomish-task/state.json'), '{"round":0}')
        Files.writeString(cloneDir.resolve('shared.txt'), 'one\ntwo\nthree\n')
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        gitOutput(cloneDir, 'update-ref', REGISTER, 'refs/heads/' + BRANCH)
        def box = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        box
    }

    /** A factory commit from objects on the register — a park, a resumed write, another box's round. */
    private String factoryCommit(Map<String, String> files) {
        def objects = GitObjects.open(cloneDir.resolve('.git'), tempDir)
        new RegisteredCommitWrite(objects, ClaimEpochSource.NONE, SalvageImports.CLOCK).land(TASK, 'gnomish: task resumed',
                gitOutput(cloneDir, 'rev-parse', REGISTER), files.collect { path, content ->
                    new TreeEdit.PutFile(path, content.bytes)
                })
    }

    private SalvageOutcome salvage(LocalBoxEnvironment box) {
        new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested(TASK)
    }

    private String tip() {
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
    }

    // Scenario: git/git-task-persistence / A box behind the branch is salvaged onto it
    def "FR17: a discarded round's box behind a factory commit is salvaged onto the tip, which the register names"() {
        given: 'the round was discarded with work left in the box, and the factory then wrote from objects'
        def box = box()
        new File(box.workingCopy.toFile(), 'work.txt').text = 'unsnapshotted work'
        def registered = factoryCommit(['.gnomish-task/state.json': '{"round":1}'])

        when:
        def outcome = salvage(box)

        then: 'the salvage commit stands on the tip alone — the registered commit — and moved the register with it'
        outcome == SalvageOutcome.LANDED
        def salvaged = tip()
        gitOutput(cloneDir, 'rev-parse', REGISTER) == salvaged
        gitOutput(cloneDir, 'rev-list', '--parents', '-n', '1', salvaged).split(' ') as List == [salvaged, registered]
        subjectOf(cloneDir, salvaged) == ServiceCommitMessages.salvage()

        and: 'its tree holds the leftovers and the register\'s factory-owned files'
        gitOutput(cloneDir, 'show', salvaged + ':work.txt') == 'unsnapshotted work'
        gitOutput(cloneDir, 'show', salvaged + ':.gnomish-task/state.json') == '{"round":1}'

        and: 'its trailer names the box\'s HEAD, and no commit of the box is in the branch\'s history'
        def head = gitOutput(cloneDir, 'rev-parse', FactoryRegisterRefs.quarantine(TASK).name())
        gitOutput(cloneDir, 'log', '-1', '--format=%B', salvaged).readLines().contains(SalvageCommit.TRAILER + ': ' + head)
        gitExitCode(cloneDir, 'merge-base', '--is-ancestor', head, salvaged) == 1
    }

    // Scenario: git/git-task-persistence / A superseded box is kept and nothing of it is admitted
    def "FR17: a box that changed a path the branch also changed is superseded, with one warning"() {
        given: 'the box and another box\'s round changed the same line'
        def box = box()
        Files.writeString(box.workingCopy.resolve('shared.txt'), 'one\nbox\nthree\n')
        factoryCommit(['shared.txt': 'one\nbranch\nthree\n'])
        def before = tip()

        when:
        def outcome
        def events = LogCaptureSupport.capture(SalvageImport, Level.WARN) {
            outcome = salvage(box)
        }

        then: 'nothing is admitted and the resume goes on'
        outcome == SalvageOutcome.SUPERSEDED
        !outcome.settled()
        tip() == before
        gitOutput(cloneDir, 'rev-parse', REGISTER) == before

        and: 'one warning names the task, the box and the path'
        def head = gitOutput(cloneDir, 'rev-parse', FactoryRegisterRefs.quarantine(TASK).name())
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.SALVAGE_SUPERSEDED.head())
        events[0].formattedMessage.contains('taskId=' + TASK)
        events[0].formattedMessage.contains(head)
        events[0].formattedMessage.contains('shared.txt')
    }

    // Scenario: git/git-task-persistence / A salvage killed before it landed is finished by the next resume
    def "NFR-R6: a salvage killed #when is landed by the next pass, and a further pass changes nothing"() {
        given: 'a pass that committed the leftovers in the box and died before the landing'
        def box = box()
        new File(box.workingCopy.toFile(), 'work.txt').text = 'unsnapshotted work'
        boolean harvestFirst = harvested
        def killed = new LocalBoxEnvironment(cloneDir, tempDir.resolve('box')) {
                    @Override
                    void harvest() {
                        if (harvestFirst) {
                            box.harvest()
                        }
                        throw new IllegalStateException('killed')
                    }
                }
        killed.workingCopy = box.workingCopy
        try {
            salvage(killed)
        } catch (IllegalStateException ignored) {
        }
        def before = tip()

        when: 'the next resume salvages the same box'
        def next = salvage(box)
        def landed = tip()

        then:
        next == SalvageOutcome.LANDED
        landed != before
        gitOutput(cloneDir, 'show', landed + ':work.txt') == 'unsnapshotted work'

        when: 'a further resume salvages it again'
        def further = salvage(box)

        then:
        further == SalvageOutcome.OWED_NOTHING
        tip() == landed

        where:
        when | harvested
        'after the helper\'s commit' | false
        'after the harvest' | true
    }

    // Scenario: git/git-task-persistence / Mid-round work the branch took stays under the salvage
    def "FR17, FR18: a box whose mid-round work the branch took is salvaged onto the tip"() {
        given: 'a gnome commit admitted mid-round, the branch above the register, and leftovers after it'
        def box = box()
        new File(box.workingCopy.toFile(), 'early.txt').text = 'harvested mid-round'
        gitOutput(box.workingCopy, 'add', '-A')
        gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnome')
        box.harvest()
        def admission = new HarvestAdmission(new GitProcessRunner(), cloneDir)
        def key = new AttemptKey(TASK, 'work', 0)
        admission.admit(TASK, admission.quarantined(TASK), AdmissionRule.midRound(key, RoundToken.of('a' * 40)))
        def midRound = tip()
        new File(box.workingCopy.toFile(), 'late.txt').text = 'left behind'

        when:
        def outcome = salvage(box)

        then: 'the salvage stands on the mid-round work, the admitted commit stays in the history, and the register follows it'
        outcome == SalvageOutcome.LANDED
        gitOutput(cloneDir, 'rev-parse', tip() + '^') == midRound
        gitExitCode(cloneDir, 'merge-base', '--is-ancestor', midRound, tip()) == 0
        gitOutput(cloneDir, 'rev-parse', REGISTER) == tip()
        gitOutput(cloneDir, 'show', tip() + ':late.txt') == 'left behind'
    }

    def "FR17: the salvage commit carries the claim epoch and the box HEAD in one trailer block"() {
        given:
        def box = box()
        new File(box.workingCopy.toFile(), 'work.txt').text = 'left behind'
        ClaimEpochSource epochs = { String id ->
            Optional.of(new ClaimEpoch(7))
        } as ClaimEpochSource

        when:
        new EnvironmentSalvage(box, epochs, SalvageImports.over(cloneDir, new GitProcessRunner(), epochs)).salvageHarvested(TASK)

        then: 'git reads both as trailers of the commit'
        def head = gitOutput(cloneDir, 'rev-parse', FactoryRegisterRefs.quarantine(TASK).name())
        gitOutput(cloneDir, 'log', '-1', '--format=%(trailers:only,unfold)', tip()).readLines() == [
            'Gnomish-Claim-Epoch: 7',
            SalvageCommit.TRAILER + ': ' + head
        ]
        stampOf(cloneDir, tip()) == new ClaimEpoch(7)
    }
}
