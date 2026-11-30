package com.github.oinsio.gnomish.sandbox.environment

/**
 * NFR-R3, FR12, design D15 as amended 2026-11-30 and D9 of harden-verification-integrity (task 3.1a;
 * ADR 0021 decision 7): the grain of the owner's lease. Every object of a live tenure is held by its
 * task and epoch — a judge or a verification box by its base task key, though its task label carries
 * the role suffix, and the remnant of a creation that failed part-way — until the tenure ends, and
 * none of them after, as after a kill.
 */
class TenureGrainSpec extends TenureWorld {

    def "NFR-R3, D15: a judge and a verification box of a live tenure are held by their task, though their task label carries the role suffix"() {
        given: 'a claimed slot creates its judge box and its verification box'
        tracker.claim(REF, StampFixture.INSTANCE.value())
        def boxes = environments()
        boxes.judgeEnvironment('c0ffee').materialize('gnomish/t', null)
        boxes.verificationEnvironment('c0ffee').materialize('gnomish/t', null)

        when:
        def during = pass()

        then: 'the pass lists both boxes under their suffixed labels, and the live tenure holds each object'
        during.listed.values()*.get(FactoryDockerLabels.TASK_LABEL).toSet() == [
            KEY + ObjectRoleClassifier.JUDGE_SUFFIX,
            KEY + ObjectRoleClassifier.VERIFICATION_SUFFIX
        ] as Set
        during.unheld().isEmpty()

        when: 'the tenure ends'
        tracker.release(REF)

        then: 'neither box is held any more, as after a kill'
        def after = pass()
        after.unheld() == after.listed.keySet()
        !after.listed.isEmpty()
    }

    def "NFR-R3, D9: a creation that fails part-way leaves its remnant held until the tenure ends, and unheld after"() {
        given: 'the volume creation fails after the network exists'
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            args.take(2) == ['volume', 'create'] ? DockerResult.of(1, '', 'no space left on device') : scripted(args)
        }
        def box = roundBox()
        tracker.claim(REF, StampFixture.INSTANCE.value())

        when:
        box.materialize('gnomish/t', null)

        then: 'the failure is the creation\'s own, and the network it created stays, still its tenure\'s'
        thrown(DockerCommandFailedException)
        def during = pass()
        during.listed.keySet() == [
            FactoryDockerLabels.networkName(BoxNames.name(KEY))
        ] as Set
        during.unheld().isEmpty()

        when: 'the tenure ends'
        tracker.release(REF)

        then: 'the remnant is no tenure\'s, as after a kill'
        pass().unheld() == [
            FactoryDockerLabels.networkName(BoxNames.name(KEY))
        ] as Set
    }
}
