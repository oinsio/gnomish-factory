package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.console.SystemConsoleIO
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.app.take.TakeResultDescription
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import java.time.ZoneOffset
import org.slf4j.LoggerFactory

/**
 * UX2 of fix-torn-pair-read: a lifecycle write whose pair git cannot read tells the operator which git
 * command failed and in git's own words, in the lines a take and a manual run print. The clone's
 * configuration is damaged after the run began, so the failure is the lifecycle write's and not the
 * pickup's.
 */
class UnreadPairAtLifecycleWriteSpec extends UnreadableRefSpecBase {

    private static final String TASK = 'PROJ-1'

    def setup() {
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'),
                new BasePin(resumableBaseRef(), BaseRefKind.BRANCH, BaseRule.DESIGNATOR), StartStates.at('build'))
    }

    def "UX2: a take whose write confirmation cannot read the pair names git's command and words"() {
        given: 'a take that parks at a manual gate, and a clone git can no longer read once the park reaches the tracker'
        persistOneRound(TASK, StartStates.at('build'))
        def slot = serveSlot()

        when:
        def result = slot.claimAndWork(resumeOrder(pipeline(AdvancementMode.MANUAL), TASK))

        then:
        1 * tracker.park(REF, _, _) >> { breakConfiguration() }
        1 * tracker.recordAbort(REF, { AbortRecord it ->
            it.category() == RecoveryCause.INSTANCE_CRASH && namesGit(it.cause().forLog())
        })
        result instanceof TakeResult.Aborted
        namesGit(TakeResultDescription.describe(result))
    }

    def "UX2: a manual run whose outcome record cannot read the pair names git's command and words on stderr"() {
        given:
        def store = repository()
        breakConfiguration()
        def printed = new ByteArrayOutputStream()
        def console = new SystemConsoleIO(new ByteArrayInputStream(new byte[0]), printed)
        def reporting = new RunExceptionReporting(console, new ProviderHoldLine(ZoneOffset.UTC), ProviderAccounts.gradedAtLoad([:]))

        when:
        reporting.run({
            store.apply(TASK, new RunCommand.End(RecordedOutcome.of(
                    new TaskOutcome.Completed(StartStates.at('build'), FinalContextFixture.ANY)), TrackerWrite.NONE))
        } as RunExceptionReporting.ThrowingAction, LoggerFactory.getLogger(UnreadPairAtLifecycleWriteSpec))

        then:
        thrown(GitTaskRepositoryException)
        def line = printed.toString('UTF-8')
        line.startsWith('gnomish run failed: ')
        namesGit(line)
    }

    /** Leaves the clone a configuration git refuses, naming the file: every later git call exits 128. */
    private void breakConfiguration() {
        cloneDir.resolve('.git/config').toFile() << '\n[broken\n'
    }

    /** The step, the command with its exit, and the file only git's own words name. */
    private static boolean namesGit(String line) {
        line.contains('(locating task branch)') && line.contains('git show-ref exited 128') &&
                line.contains('.git/config')
    }
}
