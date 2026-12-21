package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates

/**
 * FR6, FR17, UX2 of add-sandbox-core: {@link ContainerResumeRunner}'s outcome dispatch for the
 * non-escalated outcomes, daemon-free over {@link ContainerResumeSpecBase}'s scripted fixture — the
 * completed report, the paused continuation, and {@code --discard-work} disposal of an interrupted
 * task's kept environment. The escalation resolution lives in {@code
 * ContainerResumeEscalationSpec}.
 */
class ContainerResumeRunnerSpec extends ContainerResumeSpecBase {

    // FR6, UX2: outcome completed (cleanup interrupted, task.json still at the tip) reports the
    // final status summary on stdout — no engine run, no environment.
    def "resuming a completed task prints the final status summary"() {
        given:
        repository.createTask(context('T-COMPLETED'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        commitTaskJson('T-COMPLETED', new TaskOutcome.Completed(pipelineEndState(), FinalContextFixture.ANY), null)
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.out = new PrintStream(captured, true, 'UTF-8')

        when:
        resume('T-COMPLETED', null, System.out)

        then:
        captured.toString('UTF-8').contains('Task: T-COMPLETED')

        cleanup:
        System.out = originalOut
    }

    // FR6, UX2; FR5 of make-run-headless: a paused task resumes without a checkpoint line or a
    // prompt — the resume is the approval (FR4 of make-checkpoint-gate-durable): one approval commit
    // over bare objects opens the gate, then the drive reaches Completed.
    def "resuming a task paused at a gate approves it in one commit without a checkpoint line and completes"() {
        given:
        repository.createTask(context('T-PAUSED'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        commitStateAtGate('T-PAUSED')
        repository.apply('T-PAUSED', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(gateState(), FinalContextFixture.ANY, 'build')), TrackerWrite.OWED))
        def consoleOut = new ByteArrayOutputStream()

        when:
        resume('T-PAUSED', null, new PrintStream(consoleOut, true, 'UTF-8'))

        then: 'no checkpoint sentence and no prompt reached the console'
        !consoleOut.toString('UTF-8').contains('Awaiting approval')
        !consoleOut.toString('UTF-8').contains('Press Enter')

        and: 'the continuation drove to the completed outcome'
        taskJsonBelowTip('T-PAUSED').contains('"completed"')

        and: 'exactly one approval commit opened the gate, right after the park'
        def subjects = gitOutput(cloneDir, 'log', '--reverse', '--format=%s', TaskIdSanitizer.branchName('T-PAUSED')).readLines()
        subjects.count('gnomish: task approved') == 1
        subjects[subjects.indexOf('gnomish: task approved') - 1] == 'gnomish: task paused'
    }

    // FR6: --discard-work on an interrupted task disposes the surviving environment (container,
    // volume, network) so the next materialize seeds a fresh clone, then continues from the branch.
    // Scenario: git/git-task-persistence / Deliberate discard
    def "resuming an interrupted task with --discard-work disposes the kept environment"() {
        given: 'an interrupted task (no outcome) whose recorded position is PipelineEnd'
        repository.createTask(context('T-DISC'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        commitStateAtPipelineEnd('T-DISC')
        def key = TaskIdSanitizer.sanitize('T-DISC')
        docker.objects.plant(key, 'gnomish-box-' + key + '-k0', 'gnomish-vol-' + key + '-k0', 'gnomish-net-' + key + '-k0')

        when:
        resume('T-DISC', null, sink(), true)

        then: 'the round key\'s docker objects were force-removed before the drive'
        docker.runs.contains([
            'rm',
            '-f',
            'gnomish-box-' + key + '-k0'
        ])
        docker.runs.contains([
            'volume',
            'rm',
            'gnomish-vol-' + key + '-k0'
        ])
        docker.runs.contains([
            'network',
            'rm',
            'gnomish-net-' + key + '-k0'
        ])

        and: 'the drive still reached the completed outcome'
        taskJsonBelowTip('T-DISC').contains('"completed"')
    }

    // FR6: resumeFromRecordedPosition's AtStage branch — no --discard-work, no pending
    // interrupted verification — salvages the kept box's leftovers before the drive continues, in a
    // salvage helper over its volume and never in a box (design D20 of
    // harden-verification-integrity), and only then makes the first box live for the recorded
    // stage. Both docker.runs (the helper's and the box's creation) and docker.starts (salvage's
    // "git status --porcelain" probe, in the helper) are asserted, so a mutant that skips either
    // call is caught. The drive's own round — which (per ContainerTerminalDriveSpec/
    // ContainerGitModeRunnerSpec) always aborts here, since a round over the scripted docker never
    // closes with a snapshot commit — follows, so the abort is expected.
    def "resuming an interrupted task at a recorded stage salvages the kept box in a helper, then makes its first box"() {
        given: 'a freshly created task: no state.json yet, so the recorded position defaults to AtStage(build)'
        repository.createTask(context('T-SALV'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))

        and: 'the volume of a box an earlier run left'
        def key = TaskIdSanitizer.sanitize('T-SALV')
        docker.objects.plant(key, 'gnomish-vol-' + key + '-k0')

        when:
        resume('T-SALV', null, sink())

        then:
        thrown(AbortedException)

        and: 'salvage ran its leftover probe in the helper, before the first box was created'
        def helperRun = docker.runs.findIndexOf {
            it.take(2) == ['run', '-d'] && it.any { a ->
                a.startsWith('gnomish-salvage-' + key + '-')
            }
        }
        def boxRun = docker.runs.findIndexOf {
            it.take(2) == ['run', '-d'] && it.any { a ->
                a.startsWith('gnomish-box-' + key + '-')
            }
        }
        helperRun >= 0
        boxRun> helperRun
        docker.starts.any {
            it.contains('git status --porcelain') && it.any { a ->
                a.startsWith('gnomish-salvage-' + key + '-')
            }
        }

        and: 'the kept volume was disposed after its salvage'
        docker.runs.contains([
            'volume',
            'rm',
            'gnomish-vol-' + key + '-k0'
        ])
    }

    // FR21, D15: when the branch tip is an interrupted-verification snapshot, a box is still
    // materialized for the stage but ordinary salvage does NOT run, not even
    // through a helper over a kept box's volume (design D20 of harden-verification-integrity) — the
    // pending verification, not a plain interruption, owns what happens to the round. (The round
    // itself still aborts here for the same reason as the sibling test above.)
    def "resuming a task with a pending interrupted verification materializes a box but skips salvage"() {
        given: 'a task whose branch tip is a snapshot commit, not a plain state commit'
        repository.createTask(context('T-PEND'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        commitSnapshotStateAtStage('T-PEND', 'build', 1)
        def key = TaskIdSanitizer.sanitize('T-PEND')
        docker.objects.plant(key, 'gnomish-vol-' + key + '-k0')

        when:
        resume('T-PEND', null, sink())

        then:
        thrown(AbortedException)

        and: 'a box for "build" was still materialized'
        docker.runs.any { it.size() > 1 && it[0] == 'run' }

        and: 'salvage never ran its leftover probe — the pending snapshot owns the round instead'
        !docker.starts.any { it.contains('git status --porcelain') }
        !docker.runs.any { it.any { a -> a.startsWith('gnomish-salvage-') } }
    }

    // FR6: resumeFromRecordedPosition's other branch — a recorded position at PipelineEnd (not
    // AtStage) neither leases an environment nor salvages: there is no round in flight to recover.
    // The negated-conditional mutant of the "instanceof Position.AtStage" check would instead
    // materialize a box here — a `docker run` plus an in-box self-check exec — which the
    // no-materialize assertions below catch. The read-only startup orphan sweep (FR11) may still
    // list factory objects; it never materializes or execs, so those listings are tolerated.
    def "resuming an interrupted task already at PipelineEnd touches no environment at all"() {
        given: 'an interrupted task (no outcome) whose recorded position is already PipelineEnd'
        repository.createTask(context('T-NOENV'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        commitStateAtPipelineEnd('T-NOENV')

        when:
        resume('T-NOENV', null, sink())

        then: 'no box is materialized (no docker run) and no in-box exec ever ran'
        !docker.runs.any { it.first() == 'run' }
        docker.starts.isEmpty()

        and: 'only the startup orphan sweep ran — read-only listings, no create/remove'
        docker.runs.every {
            it.first() in ['ps', 'volume', 'network'] && it.contains(it.first() == 'ps' ? '-a' : 'ls')
        }

        and: 'the task still completed — no environment was needed to report it'
        taskJsonBelowTip('T-NOENV').contains('"completed"')
    }
}
