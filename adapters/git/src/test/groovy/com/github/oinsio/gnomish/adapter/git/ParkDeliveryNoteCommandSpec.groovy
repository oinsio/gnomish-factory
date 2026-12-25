package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR10, UX3 of fix-torn-pair-read (design D9): the commands a park report gives the operator name
 * the task branch and its register together, each in full. A park's commit moves both refs, so a
 * hand push of the branch alone would leave origin's register behind it.
 *
 * <p>The task id holds characters a ref name cannot, so a command built from the raw id is red. The
 * first feature runs the command it reads out of the note, on a real bare origin.
 */
class ParkDeliveryNoteCommandSpec extends Specification implements BareGitRepoFixture {

    private static final String TASK_ID = 'acme/widgets#42'
    private static final String HEAD_REF = 'refs/heads/gnomish/acme-widgets-42'
    private static final String REGISTER = 'refs/gnomish-factory/acme-widgets-42'
    private static final String PUSH_BOTH = "git push --atomic origin ${HEAD_REF} ${REGISTER}"
    private static final String CHECK_BOTH = "git ls-remote origin ${HEAD_REF} ${REGISTER}"

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()

    // Scenario: git/git-task-persistence / A park that origin lacks names an atomic push of both refs
    def "FR10: the command of a park origin lacks is one atomic push of both refs, and running it delivers the pair"() {
        given: 'a task whose earlier pair reached origin'
        def origin = initBareRepo(tempDir, 'origin.git')
        def clone = tempDir.resolve('clone')
        seedClone(tempDir, origin.toString(), clone, '-q')
        def earlier = close(clone, 'earlier.txt')
        assert new ClosingPush(runner).push(clone, TASK_ID).succeeded()

        and: 'a park recorded while origin cannot be reached'
        def parked = close(clone, 'parked.txt')
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('nowhere.git').toString())

        when: 'the fence exhausts its attempts'
        def note = noteOf(new ParkDeliveryFence(runner).ensureDelivered(clone, TASK_ID))

        then: 'the note gives one command, which names both refs in full'
        note.contains('origin is behind this park')
        PrintedGitCommands.of(note) == [PUSH_BOTH]
        pairAt(origin) == [earlier, earlier]

        when: 'origin is back and the operator runs that command as the note prints it'
        FixtureGitConfig.setRemoteUrl(clone, 'origin', origin.toString())
        def pushed = PrintedGitCommands.run(clone, PrintedGitCommands.of(note).first())

        then: "origin holds the clone's pair whole"
        pushed.succeeded()
        pairAt(clone) == [parked, parked]
        pairAt(origin) == [parked, parked]
    }

    // Scenario: git/git-task-persistence / A park whose delivery is unverified names both refs to check
    def "FR10: a park whose delivery is unverified names both refs to check, and the atomic push of both"() {
        given: 'a push killed on its deadline, and an origin that then stops answering'
        def push = StalledPush.timingOut(StalledPush.originGone())

        when:
        def note = noteOf(new ParkDeliveryFence(push.git).ensureDelivered(tempDir, TASK_ID))

        then:
        note.contains('could not be verified')
        PrintedGitCommands.of(note) == [CHECK_BOTH, PUSH_BOTH]
    }

    /** Commits {@code file} on the task branch and moves the branch and its register to that commit. */
    private String close(Path clone, String file) {
        Files.writeString(clone.resolve(file), file)
        commitAll(clone, file)
        def commit = currentHead(clone)
        gitOutput(clone, 'update-ref', HEAD_REF, commit)
        gitOutput(clone, 'update-ref', REGISTER, commit)
        commit
    }

    private List<String> pairAt(Path repo) {
        [HEAD_REF, REGISTER].collect { gitOutput(repo, 'rev-parse', it) }
    }

    private static String noteOf(ParkDeliveryVerdict verdict) {
        assert verdict instanceof ParkDeliveryVerdict.Undelivered
        verdict.note()
    }
}
