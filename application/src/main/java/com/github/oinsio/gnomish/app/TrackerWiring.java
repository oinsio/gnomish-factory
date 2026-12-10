package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook;
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker;
import com.github.oinsio.gnomish.app.port.git.BaseRefGit;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.app.port.secrets.SecretsProvider;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.port.tracker.TrackerReadVerdict;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Everything a command needs to reach the project's tracker, as one owner (design D2 of
 * collapse-composition-roots, the {@code TrackerWiring} row): the adapter registry keyed by {@code
 * tracker.type}, the credential seam the resolved adapter reads through, and the source the
 * project's definition — which names the type — is read from. The three arrive together and are
 * only ever used together, in one sequence: bind or load the definition → look up the adapter for
 * its type → build a live {@link Tracker} from it. That sequence lives here once; {@code take} and
 * {@code serve} used to spell it by hand, each holding the three as separate fields.
 *
 * <p>The credential seam never leaves this class (NFR-S1): there is no accessor for it, so a holder
 * of the wiring can have a tracker built with the secrets but cannot obtain them. Dispatch code
 * that needs only the ref checks takes the narrower {@link RefResolution} face; the serve runtime
 * assembly, which needs only the embedded board client, takes {@link BoardReaders}.
 *
 * <p>Every adapter is built, per call and never cached, through the one {@link
 * TrackerAdapterContext} this owner assembles (secrets, configuration, instance id, tenure record,
 * the host's {@link TimeEquipment}), so a plugin has no second route to any of them (D21).
 *
 * <p>Implements FR1, FR4, NFR-S1 of collapse-composition-roots; FR9, FR17 of add-tracker-port;
 * FR4 of fix-claim-epoch-fence; FR13 of add-base-ref-resolution; FR10 of add-project-registry;
 * FR10, FR20, FR23 of supervise-daemon-loops-and-embed-dashboard; NFR-R3, D16 of add-decision-arbiter.
 */
@Component
final class TrackerWiring implements RefResolution, BoardReaders {

    private final Map<String, TrackerAdapterFactory> registry;
    private final SecretsProvider secrets;
    private final PipelineSource pipelineSource;
    private final TimeEquipment timeEquipment;

    /**
     * @param registry known tracker adapter factories, keyed by {@code tracker.type}; never null
     * @param secrets the seam the resolved adapter reads its credentials through — supplied per
     *     call rather than captured in the factory, which {@code ServiceLoader} builds with no args
     *     (FR2, design D2 of add-plugin-architecture); never null
     * @param pipelineSource where the definition is read from; never null
     * @param timeEquipment the host's time equipment, handed to every adapter on its context so a
     *     plugin stamps on the host's time (FR20, FR23, design D21 of
     *     supervise-daemon-loops-and-embed-dashboard); never null
     */
    TrackerWiring(
            Map<String, TrackerAdapterFactory> registry,
            SecretsProvider secrets,
            PipelineSource pipelineSource,
            TimeEquipment timeEquipment) {
        this.registry = registry;
        this.secrets = secrets;
        this.pipelineSource = pipelineSource;
        this.timeEquipment = timeEquipment;
    }

    /**
     * The source the startup definition came from, which every fresh claim reads its task tier
     * through as well (FR13 of add-base-ref-resolution): one registry, two reads. Exposed for the
     * run assembly to carry; it holds no credential.
     */
    PipelineSource pipelineSource() {
        return pipelineSource;
    }

    /**
     * Binds the trusted tier from the refreshed default branch of the clone at {@code dir} (FR13,
     * D14/D15 of add-base-ref-resolution), grading the provider accounts against it (FR12 of
     * add-subscription-limit-gate) — see {@link TrustedTierStartup#bind}.
     *
     * @throws DefaultBranchUnboundException if the default branch cannot be established or refreshed
     * @throws PipelineLoadFailedException if the definition fails to load or the accounts to grade
     * @throws IOException if the law cannot be read at all
     */
    TrustedTierStartup.StartupLaw bindStartupLaw(Path dir, BaseRefGit baseRefs, Map<String, String> configuredAccounts)
            throws IOException {
        return TrustedTierStartup.bind(dir, baseRefs, pipelineSource, registry, configuredAccounts);
    }

    /**
     * Resolves the registered {@link TrackerAdapterFactory} for {@code trackerConfig.type()} — the
     * single lookup {@link #resolveTracker} and the ref checks share, kept as one method so the
     * "unknown tracker type" refusal is worded identically everywhere it can be hit.
     *
     * @throws UsageException if no factory is registered for {@code trackerConfig.type()}
     */
    TrackerAdapterFactory resolveFactory(TrackerConfig trackerConfig) {
        TrackerAdapterFactory factory = registry.get(trackerConfig.type());
        if (factory == null) {
            throw new UsageException(
                    "unknown tracker type '" + trackerConfig.type() + "' — supported: " + supportedTypes());
        }
        return factory;
    }

    /**
     * The one funnel a claiming command resolves its tracker through (FR4, design D2 of
     * fix-claim-epoch-fence): the adapter is built over {@code epochs} so its own writers stamp the
     * tenure they write under, and the result is wrapped in {@link EpochRecordingTracker} over the
     * same book, so the claim that fills the record and the writers that read it can never be two
     * different books. Under every decorator, directly on the adapter, sits the comment budget
     * backstop ({@link CommentBudgetTracker}, design D16 of add-decision-arbiter): every text a
     * claiming command writes leaves through this funnel, so none can reach an adapter over the
     * budget. The read-only readers below write no text and stay unwrapped. {@code epochs} comes from the bundle the command was handed ({@code
     * git.epochs()}) — the record its git writers already stamp from.
     *
     * @param factory the resolved adapter factory for the project's {@code tracker.type}; never null
     * @param instanceId this process's one instance id, handed to the factory's {@link
     *     TrackerAdapterFactory#create} on its context (task 5.15 of add-tracker-port); never null
     * @param epochs the bundle's tenure record; never null
     */
    Tracker resolveTracker(
            TrackerAdapterFactory factory, TrackerConfig trackerConfig, InstanceId instanceId, ClaimEpochBook epochs) {
        var context = new HostContext(secrets, trackerConfig, instanceId.value(), epochs, timeEquipment);
        return new EpochRecordingTracker(new CommentBudgetTracker(factory.create(context)), epochs);
    }

    /**
     * Everything a read-only tracker command ({@code board}, {@code dashboard}) needs from {@code
     * --dir}: load the working-tree pipeline, require its {@code tracker:} section and resolve a
     * plain {@link Tracker} under {@code readerId} — the process's one instance id, read through
     * {@link ProjectScope#instanceId()} (design D8 of add-board-command — never written anywhere;
     * FR10 of add-project-registry). A reader is left unwrapped: it holds no tenure record and
     * never claims, so an {@link EpochRecordingTracker} would record nothing.
     *
     * @throws UsageException if the project has no {@code tracker:} section, or names an
     *     unregistered adapter type
     * @throws PipelineLoadFailedException if {@code .gnomish/} fails to load
     * @throws IOException if {@code .gnomish/} cannot be read (a genuine I/O fault)
     */
    ReadOnlyTrackerResolution resolveReadOnly(Path dir, InstanceId readerId) throws IOException {
        PipelineDefinition definition = TakeCommandSupport.loadPipeline(dir, pipelineSource);
        TrackerConfig trackerConfig = TakeCommandSupport.requireTrackerConfig(definition);
        Tracker tracker = plainReader(resolveFactory(trackerConfig), trackerConfig, readerId);
        return new ReadOnlyTrackerResolution(definition, trackerConfig, tracker);
    }

    /** Over {@code bound}'s own factory and configuration — no {@code .gnomish/} reload (D11). */
    @Override
    public Tracker boardReader(BoundTracker bound, InstanceId readerId) {
        return plainReader(bound.factory(), bound.trackerConfig(), readerId);
    }

    /** A reader: no tenure record and no wrapper, since it never claims (D8 of add-board-command, D11). */
    private Tracker plainReader(TrackerAdapterFactory factory, TrackerConfig trackerConfig, InstanceId readerId) {
        return factory.create(
                new HostContext(secrets, trackerConfig, readerId.value(), ClaimEpochSource.NONE, timeEquipment));
    }

    /**
     * The host's {@link TrackerAdapterContext} (design D21 of
     * supervise-daemon-loops-and-embed-dashboard): built here, per call, and nowhere else, so the
     * credential seam it carries reaches the adapter without leaving this owner (NFR-S1).
     */
    private record HostContext(
            SecretsProvider secrets,
            TrackerConfig config,
            String instanceId,
            ClaimEpochSource epochs,
            TimeEquipment timeEquipment)
            implements TrackerAdapterContext {}

    @Override
    public TaskRef resolveRef(String rawRef, TrackerConfig trackerConfig) {
        if (!ShortRef.isShortRef(rawRef)) {
            return new TaskRef(rawRef);
        }
        TrackerAdapterFactory factory = registry.get(trackerConfig.type());
        if (factory == null) {
            throw new UsageException("cannot expand short ref '" + rawRef + "': unknown tracker type '"
                    + trackerConfig.type() + "' — supported: " + supportedTypes());
        }
        return factory.expandRef(trackerConfig, rawRef);
    }

    @Override
    public Optional<String> refuseForeignRef(TrackerAdapterFactory factory, TrackerConfig trackerConfig, TaskRef ref) {
        return factory.refuseForeignRef(secrets, trackerConfig, ref);
    }

    /**
     * The adapter's own read-only probe with the wiring's secrets — a relay, as {@link
     * #refuseForeignRef} is; no adapter is built, so {@code create} is never reached (FR3, D7 of
     * add-doctor-command).
     */
    TrackerReadVerdict probeRead(TrackerConfig trackerConfig) {
        return resolveFactory(trackerConfig).probeRead(secrets, trackerConfig);
    }

    /**
     * The registered {@code tracker.type} keys, sorted and comma-separated ({@code "github, inmemory"}),
     * for the "unknown tracker type" hint, so it reads the same whatever the registry's order.
     */
    String supportedTypes() {
        return registry.keySet().stream().sorted().collect(Collectors.joining(", "));
    }
}
