package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.Segment
import com.github.oinsio.gnomish.sandbox.environment.LiveBoxes
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Path
import java.time.InstantSource

/**
 * The production {@link ContainerSupportFactory} a spec passes wherever the composition root binds
 * the real container bundle (task 4.4, FR12b of split-into-modules). The runners take the factory
 * injected now, so the specs that want the real thing say so here once instead of repeating the
 * wiring — and the daemon-free specs keep binding their own scripted-docker factory.
 */
final class ContainerSupportFixture {

    /** No operator factory.check section: no built-in is connected, so none declares its token name. */
    private static final BuiltInCheckSubsections NO_SUBSECTIONS = new BuiltInCheckSubsections([:], ConnectionProfiles.none())

    private ContainerSupportFixture() {}

    /**
     * The real per-run container support, over the real Docker runtime, {@code manual}-owned.
     *
     * <p>{@code epochs} is the tenure record of the bundle the spec drives this support beside —
     * {@code git.epochs()}, never a record minted here (FR5, design D3 of fix-claim-epoch-fence).
     * It is a required argument for the reason the production bundle's is: a container run whose
     * commits stamp from one record while the claim fills another is exactly the assembly this
     * change makes unbuildable. On the {@code run} path the record is simply never filled.
     *
     * <p>{@code sandbox} and {@code factory} are the installation's settings the factory holds for
     * every run it builds (design D12 of make-checkpoint-gate-durable) — the runners no longer
     * carry them.
     */
    static ContainerSupportFactory real(ClaimEpochSource epochs, SandboxProperties sandbox, FactoryProperties factory,
            ProjectScope scope = standaloneScope()) {
        forOwnership(OwnershipMode.MANUAL, epochs, sandbox, factory, scope)
    }

    /**
     * As {@link #real}, but {@code tracked}-owned — the ownership label a {@code take}/{@code
     * serve} dispatch of an already-claimed tracker task carries, as opposed to {@code run}'s
     * {@code manual} label. Every box it creates reads its stamp's epoch from {@code epochs} (design
     * D14 as amended of harden-verification-integrity), so the book must hold the task's claim:
     * the claim of the run fills it, and a spec that drives the support without a claim passes
     * {@code StampFixture.HELD}.
     */
    static ContainerSupportFactory tracked(
            ClaimEpochSource epochs, SandboxProperties sandbox, FactoryProperties factory,
            ProjectScope scope = standaloneScope()) {
        forOwnership(OwnershipMode.TRACKED, epochs, sandbox, factory, scope)
    }

    /**
     * A project scope of its own, for a spec that compares no instance id: the production {@link
     * ProjectScope} over a clone value nothing reads but its project name, so the scope's one
     * instance id is minted by the production bean method. A spec that asserts the id its boxes
     * are stamped with passes the scope its command runs under instead.
     */
    static ProjectScope standaloneScope() {
        RegisteredCloneFixture.scope(RegisteredCloneFixture.unregistered(Path.of('/fixture-home'), Path.of('/fixture-clone')))
    }

    private static ContainerSupportFactory forOwnership(OwnershipMode ownershipMode, ClaimEpochSource epochs,
            SandboxProperties sandbox, FactoryProperties factory, ProjectScope scope) {
        // The built-ins' credential names are resolved by the composition root and handed down
        // (FR17, D11 of add-plugin-architecture); these specs configure no factory.check section,
        // so the installation allowlist declares none and the subsections are empty. The allowlist's values are the
        // test JVM's environment, the stand-in for the root's secrets port (NFR-S3 of
        // tighten-spec-contract).
        new ContainerRunSupportFactory(TestChildEnvironment.hostAllowlist(sandbox.envPassthrough(), []), NO_SUBSECTIONS,
        ownershipMode, epochs, scope, sandbox, factory, realTime(), new LiveBoxes())
    }

    /**
     * The real time equipment these real-Docker fixtures run on, unchanged from the one the factory
     * used to build for itself before it took the root's (design D22 of
     * supervise-daemon-loops-and-embed-dashboard): a box's self-check really waits for its guard.
     */
    private static TimeEquipment realTime() {
        // real-time-wiring: these fixtures drive a real Docker daemon, whose guard readiness the
        //     self-check's pause must really wait for; the time source is not the subject here.
        new TimeEquipment(InstantSource.system(), new ThreadSleeper())
    }

    /**
     * One run's real container support, built directly rather than through a runner — for the
     * lifecycle specs that drive the bundle's own environments. No built-in credential is scrubbed
     * unless {@code builtInCredentialNames} names one; the pipeline declares no check, so it
     * contributes none either. {@code epochs} is the caller's to choose, as for {@link #real}: a
     * spec that never claims says so by passing {@code ClaimEpochSource.NONE} itself.
     */
    static ContainerRunSupport direct(Path cloneDir, String taskId, List<Segment> segments, SandboxProperties sandbox,
            FactoryProperties factory, OwnershipMode ownershipMode, ClaimEpochSource epochs,
            List<String> builtInCredentialNames = []) {
        (ContainerRunSupport) new ContainerRunSupportFactory(
                TestChildEnvironment.hostAllowlist(sandbox.envPassthrough(), builtInCredentialNames), NO_SUBSECTIONS,
                ownershipMode, epochs, standaloneScope(), sandbox, factory, realTime(), new LiveBoxes())
                .create(cloneDir, taskId, segments, new PipelineDefinition('1', new AutonomyLimits(3), []), [])
    }

    /**
     * As {@link #direct}, over the installation allowlist {@code installation} and the law {@code
     * definition} the run's box is built for — for the specs whose subject is what the allowlist and
     * the law's executor declarations do to a real box (NFR-S1, FR10 of define-executor-contract).
     * {@code epochs} is the caller's to choose, as for {@link #direct}; {@code factory} carries the
     * operator's egress block, whose {@code sandbox} scope every box guard admits.
     */
    static ContainerRunSupport directFor(Path cloneDir, String taskId, List<Segment> segments, SandboxProperties sandbox,
            FactoryProperties factory, ClaimEpochSource epochs, ChildEnvAllowlist installation,
            PipelineDefinition definition) {
        (ContainerRunSupport) new ContainerRunSupportFactory(installation, NO_SUBSECTIONS, OwnershipMode.MANUAL,
                epochs, standaloneScope(), sandbox, factory, realTime(), new LiveBoxes())
                .create(cloneDir, taskId, segments, definition, [])
    }
}
