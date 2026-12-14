package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.GitAttemptChanges
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.RemoteAttemptDelivery
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Files

/**
 * FR15 of harden-verification-integrity, design D17 as amended 2026-12-04: the run assembly hands the
 * engine the free-space probe the run's sandboxed pieces carry, and a host run the probe of no runtime,
 * through the production {@link ManualRunAssembly#assemble} ({@code RunAssembler}). The pieces' probe is
 * the run's environments' ({@code ContainerRunSupport.pieces}), pinned by {@code RuntimeDiskProbeOwnerSpec}.
 */
class FailedRoundDiskWiringSpec extends PendingRoundFlowSpecBase {

    def "FR15: the run assembly hands the engine the probe its sandboxed pieces carry, and a host run none"() {
        given:
        def probe = {
            -> new DiskHeadroom(10, 1000, 900, 1000, DiskThresholds.DEFAULTS)
        } as RuntimeDiskProbe
        def cell = new CurrentRound()
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box')))
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, runner, clone, TASK, cell)
        def pieces = new SandboxRunPieces(new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), runner, clone, TASK, cell, new VirtualClock()),
                NoCommandCheckEnvironments.SOURCE, null, objects(), new RemoteAttemptDelivery(runner, clone, TASK), cell, null, probe, GitAttemptChanges.in(runner, clone))
        def host = newAssembly(FakeAgentSupport.propertiesFor('plain-round'), VirtualTimeEquipment.on(new VirtualClock()))
        def order = new RunOrder(clone, null, pipeline(), false)
        def described = host.describe(order, new DescribeMedium.Host(clone), [], host.openLaw(LawBinding.workingTree(clone))) as DescribedLaw
        def context = FakeAgentSupport.defaultTaskContext()

        expect:
        host.withSandbox(pieces).assemble(order, context, TaskState.atStageStart('build'), null, [], described)
        .ports().diskProbe().is(probe)
        host.assemble(order, context, TaskState.atStageStart('build'), null, [], described).ports().diskProbe().read().sufficient()
    }
}
