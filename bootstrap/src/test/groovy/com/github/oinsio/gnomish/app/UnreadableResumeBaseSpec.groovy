package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.FixtureGitConfig
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * FR12, FR14 of fix-torn-pair-read (design D11): a claimed resume whose pinned base branch exists and
 * cannot be read, in a clone with no {@code origin}. A real clone, the real claim choke point and the
 * git a serve slot is handed, from the ref to the abort the tracker records: the refusal reaches the
 * crash arm, and the daemon's remote condition, which would hold every other task, stays closed.
 */
class UnreadableResumeBaseSpec extends UnreadableRefSpecBase {

    private static final String TASK = 'PROJ-1'
    private static final String BASE = 'release/1.18'
    private static final String BASE_REF = 'refs/heads/release/1.18'

    def setup() {
        // The configuration alone: `git remote remove` also deletes origin's tracking refs, which the
        // factory's own hook in this clone refuses.
        FixtureGitConfig.unset(cloneDir, 'remote.origin.url')
        FixtureGitConfig.unset(cloneDir, 'remote.origin.fetch')
        assert gitExitCode(cloneDir, 'remote', 'get-url', 'origin') != 0
        def pin = new BasePin(BASE, BaseRefKind.BRANCH, BaseRule.DESIGNATOR)
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'), pin, StartStates.at('build'))
        persistOneRound(TASK, StartStates.at('build'))
        gitOutput(cloneDir, 'symbolic-ref', BASE_REF, 'refs/heads/nowhere')
    }

    def "FR12: a pinned base the clone cannot read ends a #shape resume as a crash and signals no outage of origin"() {
        given:
        if (aborted) {
            recordAborted()
        }

        when:
        def result = serveSlot().claimAndWork(resumeOrder(pipeline(), TASK))

        then: 'one attempt is counted, with the reason git gave'
        1 * tracker.recordAbort(REF, { AbortRecord it ->
            it.category() == category
        })
        result instanceof TakeResult.Aborted
        (result as TakeResult.Aborted).cause().contains("${BASE_REF}: git show-ref exited 128")
        (result as TakeResult.Aborted).cause().contains('the ref exists and does not resolve')

        and: 'the claim is neither released as an outage nor parked as a base that does not resolve'
        0 * tracker.release(_)
        0 * tracker.park(*_)

        and: 'the feed goes on taking other tasks'
        !conditions.remote().isOpen()

        where:
        shape | aborted | category
        'clean' | false | RecoveryCause.INSTANCE_CRASH
        'repair' | true | RecoveryCause.RECOVERY_FAILURE
    }

    /** Records the run as aborted: a branch whose resume is a repair. */
    private void recordAborted() {
        def key = new AttemptKey(TASK, 'build', 0)
        def state = RoundStates.withRound(StartStates.at('build'), key)
        repository().apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(
                        state, FinalContextFixture.ANY, key, UntrustedText.subprocess('disk full'))), TrackerWrite.OWED))
    }
}
