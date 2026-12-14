package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.HostVerificationKill.closeAbove
import static com.github.oinsio.gnomish.app.HostVerificationKill.stateAt

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker

/**
 * FR16, FR17 of fix-egress-denial-channel (design D16, "The resumed verification"): a factory killed
 * during the verification of a round leaves the round's snapshot registered and its box kept, with a
 * guard holding a denial no record reports. A second instance resumes the task through the production
 * container resume ({@link ContainerResumeRunner}, over a scripted docker CLI and a real clone, as
 * {@link ContainerResumeSpecBase} assembles it): the preparation releases the kept box unsalvaged
 * through {@code NoSalvageOverVerification}, the settlement reads the guard and hands its denials
 * over on the verification, the run's assembly hands the verification to the resume decorator, and
 * the engine's closing commit records the round. The spec reads that commit's attempt record off
 * the branch.
 */
class ResumedVerificationDenialsSpec extends ContainerResumeSpecBase {

    static final String TASK = 'T-VER'

    /** The guard start of the scripted probe record, which {@link #DENY_RECORD} continues. */
    static final String GUARD_START = 'f' * 32

    /** The addon's {@code deny} record that follows the probe's: same guard start, sequence number 2. */
    static final String DENY_RECORD = '{"gnomish":"egress","v":1,"start":"' + GUARD_START +
    '","seq":2,"type":"deny","kind":"connect","host":"paste.example.com","port":443}\n'

    static final String DENIED = 'egress denied: paste.example.com:443'

    // FR16, FR17 (design D16): the kept guard's denial reaches the record of the round whose
    //     verification is resumed, with its identity, and no commit lands on the snapshot. Red with
    //     the release's value dropped in NoSalvageOverVerification.overKeptBoxes, and with the
    //     List.of() the resume decorator passed before.
    // Scenario: sandbox/sandbox-egress / A resumed verification carries its round's denials
    def "a resumed verification's closing commit records the kept guard's denial as the round's own"() {
        given: 'the round snapshotted, its verification killed, its box kept with a denial no record reports'
        repository.createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('build'))
        commitSnapshotStateAtStage(TASK, 'build', 0)
        def snapshot = gitOutput(cloneDir, 'rev-parse', branch()).trim()
        def key = TaskIdSanitizer.sanitize(TASK)
        def keptBox = "gnomish-box-${key}-old1".toString()
        docker.objects.plant(key, keptBox, "gnomish-guard-${key}-old1".toString(),
                "gnomish-vol-${key}-old1".toString(), "gnomish-net-${key}-old1".toString())
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD

        when: 'another instance resumes the task'
        resume(TASK, null, sink())

        then: "the commit on the snapshot is the round's closing commit: no denials commit landed there"
        def close = closeAbove(cloneDir, TASK, snapshot)
        gitOutput(cloneDir, 'log', '-1', '--format=%s', close).trim() == 'gnomish: round build#0'
        gitOutput(cloneDir, 'rev-parse', close + '^').trim() == snapshot

        and: "its attempt record carries the denial among the round's own, identity kept"
        def attempt = stateAt(cloneDir, close).attempts().find {
            it.stage() == 'build' && it.round() == 0
        }
        attempt.denials()*.finding()*.message() == [DENIED]
        attempt.denials()*.identity() == [
            new DenialIdentity(GUARD_START, '2')
        ]

        and: 'the kept box went'
        !docker.objects.of(key).contains(keptBox)
    }

    private static String branch() {
        TaskIdSanitizer.branchName(TASK)
    }
}
