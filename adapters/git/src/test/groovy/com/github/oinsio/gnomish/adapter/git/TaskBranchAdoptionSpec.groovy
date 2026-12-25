package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.BranchLocationRefusedException
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException
import com.github.oinsio.gnomish.app.port.git.BranchUndeliveredException
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR7 of fix-terminal-receipt-convergence (design D9), FR20 of harden-verification-integrity (D24): {@link TaskBranchAdoption} makes a
 * remote-tracking-only task branch local by one ref transaction — {@code create} on absence at the
 * tracking tip, the register untouched — and answers a {@code create} lost to another adopter as
 * already local. Nothing undoes an adoption (design D12); the cross-clone consequence is pinned
 * by {@code DeliveredCleanupCrossCloneSpec} in {@code :bootstrap}. Specified against {@link ScriptedGit}: the transaction's script is the
 * subject, so the spec reads it line by line.
 *
 * <p>FR5 of fix-torn-pair-read (design D4): the create also verifies the register the location
 * carries, and a refused one is followed by another locate, three creates at most. Those features
 * run on real git and a bare origin, because the refusal is git's own.
 */
class TaskBranchAdoptionSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-7'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String TRACKING = TaskBranchRefs.tracking(TASK)
    static final String REGISTER = FactoryRegisterRefs.of(TASK).name()
    static final String TIP = 'a' * 40
    static final String REGISTERED = 'c' * 40
    static final String ABSENT = '0' * 40
    static final Path CLONE = Path.of('/clone')
    static final BranchLocation UNOBSERVED = new BranchLocation.RemoteTracking(
    new BranchLocation.OriginRead.Unobserved(TRACKING, UntrustedText.factory('the touchpoint fetch exited 128')))
    static final BranchLocation OBSERVED = new BranchLocation.RemoteTracking(new BranchLocation.OriginRead.Observed(TIP, Optional.of(REGISTERED)))

    @TempDir
    Path tempDir

    def git = ScriptedGit.reftableClone()

    private TaskBranchAdoption adoption() {
        new TaskBranchAdoption(git, new TaskBranchLocator(git, VirtualTimeGitRetries.gitInfrastructure()))
    }

    private List<String> transactions() {
        git.calls(['update-ref', '--stdin'])*.argv.collect { it.join('\n') }
    }

    // Scenario: git/git-task-persistence / A remote-tracking-only branch is adopted at its tracking tip
    def "FR7: a remote-tracking-only branch is created at the tracking tip by one create on absence, register verified and untouched"() {
        given:
        git.holds(TRACKING, TIP)
        git.answer(['update-ref', '--stdin'], 0)
        def logs = LogCaptureSupport.attach(TaskBranchAdoption)

        when:
        def answer = adoption().adopt(CLONE, TASK, OBSERVED)

        then: 'one transaction that moves the head alone, created only if absent — no git branch, no checkout'
        answer == new BranchAdoption.Adopted(TASK)
        transactions() == [
            [
                'update-ref',
                '--stdin',
                'start',
                "verify $REGISTER $REGISTERED",
                "update $HEAD $TIP $ABSENT",
                'prepare',
                'commit'
            ].join('\n')
        ]
        git.calls(['branch']).isEmpty()
        git.calls(['checkout']).isEmpty()

        and: 'FR5 of harden-logging-observability: the adoption logs its own anchor, once'
        def anchors = logs.list.findAll { it.level == Level.INFO }
        anchors.size() == 1
        anchors[0].formattedMessage.contains('adopted branch ' + HEAD)
        anchors[0].formattedMessage.contains(TASK)
        anchors[0].formattedMessage.contains(TRACKING)
        anchors[0].formattedMessage.contains(TIP)

        cleanup:
        logs.detach()
    }

    def "FR7: a create lost to another adopter is read back through the locator and answers already local"() {
        given: 'the create is refused, and the re-read finds the winner\'s head'
        git.holds(TRACKING, TIP)
        git.answer(['update-ref', '--stdin'], 1, '', 'reference already exists')
        git.holds(HEAD, TIP)
        def logs = LogCaptureSupport.attach(TaskBranchAdoption, Level.DEBUG)

        when:
        def answer = adoption().adopt(CLONE, TASK, OBSERVED)

        then:
        answer == new BranchAdoption.AlreadyLocal(TASK)
        git.calls(['show-ref', '--exists', HEAD]).size() == 1
        logs.list.count {
            it.level == Level.DEBUG && it.formattedMessage.contains(HEAD)
        } == 1
        logs.list.every { it.level != Level.INFO }

        cleanup:
        logs.detach()
    }

    def "FR5, NFR-O1: a register that moves before every create is given up after three refused creates"() {
        given: 'every locate finds no local head and a register that moved once more'
        git.misses(HEAD)
        // No fourth answer: an adoption that kept going would fail here and not run without end.
        def observations = new ArrayDeque<GitCommandResult>([
            observing('d' * 40),
            observing('e' * 40),
            observing('f' * 40)
        ])
        git.answer(['fetch']) {
            observations.removeFirst()
        }
        git.answers(['update-ref', '--stdin'], refusal('first refusal'), refusal('second refusal'), refusal('third refusal'))
        def logs = LogCaptureSupport.attach(TaskBranchAdoption, Level.DEBUG)

        when:
        adoption().adopt(CLONE, TASK, OBSERVED)

        then: "the failure names the last refusal's detail"
        def failure = thrown(IllegalStateException)
        failure.message.contains(HEAD)
        failure.message.contains(TRACKING)
        failure.message.contains('third refusal')

        and: 'three creates, each over the register the locate before it observed, and no fourth'
        verifiedRegisters() == [
            REGISTERED,
            'd' * 40,
            'e' * 40
        ]

        and: 'one line for each pass that followed a refusal, none for a pass that never ran'
        def repeats = locatedAgain(logs)
        repeats.size() == 2
        repeats.every { it.contains(HEAD) }
        repeats[0].contains('first refusal')
        repeats[0].contains('pass 2 of 3')
        repeats[1].contains('second refusal')
        repeats[1].contains('pass 3 of 3')

        cleanup:
        logs.detach()
    }

    def "FR5, FR7: another adopter that wins on the last refusal answers already local"() {
        given: "the winner's head appears only at the locate after the third refusal"
        git.confirmsMissing()
        git.answers(['show-ref', '--exists', HEAD],
        GitCommandResult.of(2, '', ''), GitCommandResult.of(2, '', ''), GitCommandResult.of(0, '', ''))
        git.answer(['fetch'], observing(REGISTERED))
        git.answer(['update-ref', '--stdin'], refusal('refused'))

        expect:
        adoption().adopt(CLONE, TASK, OBSERVED) == new BranchAdoption.AlreadyLocal(TASK)
        transactions().size() == 3
    }

    // The outage is told apart from a failed adoption on every locate, the last one included: a take
    // releases its claim on it, and the daemon's remote condition opens.
    def "FR5: an outage of origin met by the locate after the last refusal is reported as the outage"() {
        given: 'origin answers two repeats, and then only the tracking ref of the clone is left'
        git.misses(HEAD)
        git.holds(TRACKING, TIP)
        git.answers(['fetch'], observing(REGISTERED), observing(REGISTERED), GitCommandResult.of(128, '', 'connection refused'))
        git.answer(['remote', 'get-url'], 0)
        git.answer(['ls-remote'], 128, '', 'connection refused')
        git.answer(['update-ref', '--stdin'], refusal('refused'))

        when:
        adoption().adopt(CLONE, TASK, OBSERVED)

        then:
        def outage = thrown(BranchLocationUnavailableException)
        outage.reason().contains('connection refused')
        transactions().size() == 3
    }

    def "FR7, FR20: the head is created at the tip the touchpoint fetch observed, never at a re-read of the ref"() {
        given: 'the clone\'s tracking ref names another commit by now — a plain fetch moved it'
        git.holds(TRACKING, 'b' * 40)
        git.answer(['update-ref', '--stdin'], 0)

        when:
        adoption().adopt(CLONE, TASK, OBSERVED)

        then:
        transactions().size() == 1
        transactions()[0].contains("update $HEAD $TIP $ABSENT")
        git.calls(['show-ref', '*', TRACKING]).isEmpty()
    }

    // Scenario: git/git-task-persistence / A branch that exists nowhere is not adopted
    def "FR7: #location answers #expected and writes no ref"() {
        when:
        def answer = adoption().adopt(CLONE, TASK, location)

        then:
        answer == expected
        git.calls().isEmpty()

        where:
        location | expected
        new BranchLocation.Local(HEAD) | new BranchAdoption.AlreadyLocal(TASK)
        new BranchLocation.NotFound() | new BranchAdoption.Nowhere()
    }

    def "FR7: an unestablished or refused location propagates as today: #location"() {
        when:
        adoption().adopt(CLONE, TASK, location)

        then:
        def failure = thrown(expected)
        failure.message.contains(TASK)
        git.calls().isEmpty()

        where:
        location | expected
        new BranchLocation.Unavailable(UntrustedText.factory('no answer')) | BranchLocationUnavailableException
        new BranchLocation.Refused(UntrustedText.factory('bad object')) | BranchLocationRefusedException
        // FR20 of harden-verification-integrity (D24): a tracking ref the fetch did not refresh
        UNOBSERVED | BranchLocationUnavailableException
        // FR15 of fix-torn-pair-read (D13): origin carries the branch, and the fetch did not deliver it
        new BranchLocation.Undelivered(UntrustedText.factory('not delivered')) | BranchUndeliveredException
        new BranchLocation.RemoteTracking(
                new BranchLocation.OriginRead.Undelivered(TRACKING, UntrustedText.factory('not delivered'))) | BranchUndeliveredException
    }

    // The later pair is another touchpoint's: it landed in origin and then in this clone.
    // Scenario: git/git-task-persistence / A register that moved before the create lands no head
    // Scenario: git/git-task-persistence / The adoption follows the newer observation
    def "FR5, NFR-O1: a register that #change between the locate and the create lands no head, and the newer pair is adopted"() {
        given: 'a location observed at origin'
        def writer = originBranch(registerAtOrigin)
        def clone = emptyClone()
        def seen = locatorOver(new GitProcessRunner()).locate(clone, TASK)
        def seenTip = currentHead(writer)
        assert (heldRegister(clone) != null) == registerAtOrigin

        and: 'origin moved both refs since, and another touchpoint of the clone landed them'
        movePairAtOrigin(writer)
        locatorOver(new GitProcessRunner()).locate(clone, TASK)

        and: 'the head as it stands right after the first transaction'
        String headAfterCreate = null
        def runner = afterCreate {
            headAfterCreate = held(clone, HEAD) ?: 'absent'
        }
        def logs = LogCaptureSupport.attach(TaskBranchAdoption, Level.DEBUG)

        when:
        def answer = adoptionOver(runner).adopt(clone, TASK, seen)

        then: 'the first transaction created nothing'
        headAfterCreate == 'absent'

        and: 'the head stands at the newer tip beside the newer register'
        answer == new BranchAdoption.Adopted(TASK)
        held(clone, HEAD) == currentHead(writer)
        held(clone, HEAD) != seenTip
        heldRegister(clone) == seenTip

        and: "one line says the branch was located again, with git's own refusal"
        locatedAgain(logs).size() == 1
        locatedAgain(logs)[0].contains(REGISTER)

        cleanup:
        logs?.detach()

        where:
        change | registerAtOrigin
        'moves' | true
        'appears' | false
    }

    def "FR7: a head another adopter created before the create is answered already local"() {
        given:
        def writer = originBranch(true)
        def clone = emptyClone()
        def seen = locatorOver(new GitProcessRunner()).locate(clone, TASK)
        assert locateAndAdopt(clone) == new BranchAdoption.Adopted(TASK)

        expect:
        adoptionOver(new GitProcessRunner()).adopt(clone, TASK, seen) == new BranchAdoption.AlreadyLocal(TASK)
        held(clone, HEAD) == currentHead(writer)
    }

    def "FR5: an outage of origin met by the locate after a refusal is reported as the outage, with no head"() {
        given: 'a register that moved since the location was observed'
        def writer = originBranch(true)
        def clone = emptyClone()
        def seen = locatorOver(new GitProcessRunner()).locate(clone, TASK)
        movePairAtOrigin(writer)
        locatorOver(new GitProcessRunner()).locate(clone, TASK)

        and: 'an origin that is gone once the create was refused'
        def runner = afterCreate {
            Files.move(tempDir.resolve('origin.git'), tempDir.resolve('gone.git'))
        }

        when:
        adoptionOver(runner).adopt(clone, TASK, seen)

        then:
        thrown(BranchLocationUnavailableException)
        runner.hasActed()
        held(clone, HEAD) == null
    }

    def "FR5: a tip above its register is adopted, and the register stays"() {
        given:
        def writer = originBranch(true)
        def clone = emptyClone()

        expect:
        locateAndAdopt(clone) == new BranchAdoption.Adopted(TASK)
        held(clone, HEAD) == currentHead(writer)
        heldRegister(clone) == gitOutput(writer, 'rev-parse', 'HEAD~1')
    }

    // Scenario: git/git-task-persistence / An origin without a register is adopted only beside no register
    def "FR5: with no register at origin and none in the clone, the head is created and the clone holds none"() {
        given:
        def writer = originBranch(false)
        def clone = emptyClone()

        expect:
        locateAndAdopt(clone) == new BranchAdoption.Adopted(TASK)
        held(clone, HEAD) == currentHead(writer)
        heldRegister(clone) == null
    }

    // Scenario: git/git-task-persistence / A clone register survives an adoption from an origin that lost its own
    def "FR5: a clone register survives an adoption from an origin that lost its own"() {
        given: 'an earlier touchpoint gave the clone the register, and origin lost its own since'
        def writer = originBranch(true)
        def clone = emptyClone()
        locatorOver(new GitProcessRunner()).locate(clone, TASK)
        def registered = heldRegister(clone)
        gitOutput(writer, 'push', '-q', 'origin', ":$REGISTER")

        expect:
        registered != null
        locateAndAdopt(clone) == new BranchAdoption.Adopted(TASK)
        held(clone, HEAD) == currentHead(writer)
        heldRegister(clone) == registered
    }

    /** A touchpoint fetch that observed the branch at {@link #TIP} beside {@code register}. */
    private static GitCommandResult observing(String register) {
        ScriptedGit.fetched((TRACKING): TIP, (REGISTER): register)
    }

    private static GitCommandResult refusal(String detail) {
        GitCommandResult.of(128, '', "fatal: $detail")
    }

    /** The register each create so far verified, in order. */
    private List<String> verifiedRegisters() {
        git.calls(['update-ref', '--stdin'])*.argv.collect { argv ->
            argv.find { it.startsWith("verify $REGISTER ") }.split(' ').last()
        }
    }

    private static List<String> locatedAgain(LogCaptureSupport logs) {
        logs.list.findAll {
            it.level == Level.DEBUG && it.formattedMessage.contains('located')
        }*.formattedMessage
    }

    /** The production runner that runs {@code action} once, right after the first ref transaction. */
    private static ActsAfterGitCall afterCreate(Closure<?> action) {
        new ActsAfterGitCall(new GitProcessRunner(), { List<String> argv ->
            argv == RefTransaction.ARGV
        }, action)
    }

    /** Origin's register moves to the writer's tip, and the branch to a new commit above it. */
    private void movePairAtOrigin(Path writer) {
        gitOutput(writer, 'push', '-q', 'origin', "HEAD:$REGISTER")
        commit(writer, 'later.txt', 'a later commit')
        gitOutput(writer, 'push', '-q', 'origin', "HEAD:$HEAD")
    }

    private static TaskBranchAdoption adoptionOver(GitRunner runner) {
        new TaskBranchAdoption(runner, locatorOver(runner))
    }

    private static TaskBranchLocator locatorOver(GitRunner runner) {
        new TaskBranchLocator(runner, VirtualTimeGitRetries.gitInfrastructure())
    }

    private static BranchAdoption locateAndAdopt(Path clone) {
        def runner = new GitProcessRunner()
        def locator = locatorOver(runner)
        new TaskBranchAdoption(runner, locator).adopt(clone, TASK, locator.locate(clone, TASK))
    }

    /** A bare origin with the task branch one commit above its registered commit; answers the writer's repository. */
    private Path originBranch(boolean withRegister) {
        def writer = initTaskWorkingRepo(tempDir, TASK)
        addConvergedOrigin(writer, tempDir)
        if (withRegister) {
            gitOutput(writer, 'push', '-q', 'origin', "HEAD:$REGISTER")
        }
        commit(writer, 'above.txt', 'a commit above the register')
        gitOutput(writer, 'push', '-q', 'origin', "HEAD:$HEAD")
        writer
    }

    /** Another instance's clone of that origin, which holds nothing of the task until it locates. */
    private Path emptyClone() {
        def clone = initWorkingRepo(tempDir, 'clone')
        addRemote(clone, 'origin', tempDir.resolve('origin.git').toString())
        clone
    }

    private String heldRegister(Path clone) {
        held(clone, REGISTER)
    }

    /** The commit {@code ref} names in {@code clone}, or {@code null} when it does not exist. */
    private String held(Path clone, String ref) {
        gitExitCode(clone, 'rev-parse', '--verify', '--quiet', ref) == 0 ? gitOutput(clone, 'rev-parse', ref) : null
    }
}
