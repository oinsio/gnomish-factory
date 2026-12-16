package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment

/**
 * Shared {@link TakeCommand} construction for the reconcile specs: a real git-backed {@link
 * TaskGitFixture}, the graph's one virtual time ({@link TakeCommands#slotTime}), and the accept-anything github tracker validator — the exact
 * {@link TakeCommands#of} call that {@link TakeReconcileLifecycleSpecBase} and {@link
 * TwoInstanceTakeFixture} used to repeat verbatim aside from how each computes its {@link
 * FactoryProperties}.
 *
 * <p>The optional {@code sandboxLifecyclePass} defaults to {@link SandboxLifecyclePass#NONE}, which
 * every take spec but the startup-sweep one relies on so the sweep call site stays invisible to them.
 * The optional {@code graphTime} defaults to {@link TakeCommands#slotTime()}; a spec that needs a
 * pickup later than another (a recovery an hour after a kill) passes a graph time standing there.
 *
 * <p>Nothing here wires a tenure record: {@link TaskGitFixture#real} builds one book per bundle,
 * and the command resolves its tracker through {@code TrackerWiring.resolveTracker}, which
 * wraps it in the recording decorator over that same book (FR4, design D2/D3 of
 * fix-claim-epoch-fence). So a command built here stamps and records exactly as production does —
 * one book per {@code newTakeCommand} call, because the book is per-process and this method builds
 * one instance, so the two-instance fixtures get two books, as two factory processes would.
 *
 * <p>Implements FR10, D10 of add-claim-heartbeat; FR6 of fix-claim-epoch-fence.
 */
trait TakeCommandFixture implements AppAssemblyFixture {

    TakeCommand newTakeCommand(
            FactoryProperties factoryProperties, RegisteredClone clone, Map<String, TrackerAdapterFactory> trackerFactories,
            Closure<TakeCommandSeams> seams = { time ->
                TakeCommandSeams.defaults(time, LiveConsoleIO.onStdout())
            },
            SandboxLifecyclePass sandboxLifecyclePass = SandboxLifecyclePass.NONE,
            TimeEquipment graphTime = TakeCommands.slotTime()) {
        TakeCommands.of(
                newAssembly(factoryProperties, graphTime),
                TaskGitFixture.real(),
                clone,
                'taskId',
                factoryProperties,
                new TrackerWiring(trackerFactories, MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                seams,
                sandboxLifecyclePass, ContainerTakeSupportFixture.hostOnly())
    }
}
