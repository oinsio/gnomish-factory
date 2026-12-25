package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.ServeProperties;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine;
import com.github.oinsio.gnomish.app.port.run.SandboxImageReadiness;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.app.serve.FeedAutomaton;
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;
import com.github.oinsio.gnomish.status.PickupHolder;
import java.time.InstantSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Assembles the tracker-driven commands, {@code take} and {@code serve}, and the subcommand
 * dispatch that routes to them beside the {@link ReportCommands} (design D6, D11 of
 * collapse-composition-roots). What used to be one static recipe the runner called from its
 * constructor is a set of bean methods, each at seven parameters or fewer; the two commands share
 * one {@link SlotWiringFactory} and one {@link SandboxLifecyclePass}, as they shared the one the
 * recipe built. Split from {@link ManualRunConfiguration}, which holds the infrastructure beans and
 * the manual-run drive: a responsibility of its own, the two subcommands that claim through a
 * tracker.
 *
 * <p>Implements FR9 of add-tracker-port; FR1 of add-factory-serve; FR1, FR7 of
 * collapse-composition-roots; FR3, FR9, FR10 of add-project-registry; FR18 of
 * supervise-daemon-loops-and-embed-dashboard.
 */
@Configuration
public class TrackerCommandConfiguration {

    /**
     * The installation's sweep-lifecycle pass (FR6, NFR-O4 of add-serve-sandbox-lifecycle): {@code
     * take}'s pre-dispatch evaluation and {@code serve}'s tick run the same one; {@link
     * SandboxLifecyclePass#NONE} on a host-only install.
     */
    @Bean
    SandboxLifecyclePass sandboxLifecyclePass(
            SandboxProperties sandboxProperties, FactoryProperties factoryProperties, InstantSource instantSource) {
        return SandboxLifecyclePassFactory.create(sandboxProperties, factoryProperties, instantSource);
    }

    /**
     * The equipment {@code take} and {@code serve} share, which each command builds its slot wiring
     * from once its tracker is bound (design D9 of collapse-composition-roots). The container
     * support stamps {@code tracked}: both commands claim through the tracker. The slots work in the
     * registered clone, read lazily because the bean exists only once a project was resolved (design
     * D9 of add-project-registry). It takes no time of its own: every slot's time — the abort
     * stamp, the terminal-write retry, the resume stamps — is the assembly's, the root's one time
     * equipment (task 3.9 of supervise-daemon-loops-and-embed-dashboard). Every wiring it builds
     * carries the process's one pickup holder (design D3 of fix-untruthful-operator-reports).
     */
    @Bean
    SlotWiringFactory slotWiringFactory(
            ManualRunAssembly manualRunAssembly,
            ObjectProvider<RegisteredClone> registeredClone,
            ContainerSupports containerSupports,
            TrackerWiring trackerWiring,
            ProviderHoldLine providerHoldLine,
            PickupHolder pickupHolder) {
        return new SlotWiringFactory(
                manualRunAssembly,
                registeredClone,
                ManualRunRunner.TASK_ID_KEY,
                containerSupports.takeSupport(),
                trackerWiring.pipelineSource(),
                providerHoldLine,
                pickupHolder);
    }

    /**
     * The serve daemon's leaf builders over its fixed equipment (design D7 of
     * collapse-composition-roots), with the clone the configuration loader resolved, read lazily
     * because the bean exists only once a project was resolved (design D9 of add-project-registry).
     */
    @Bean
    ServeAssembly serveAssembly(
            FactoryProperties factoryProperties,
            ServeProperties serveProperties,
            TimeEquipment timeEquipment,
            ObjectProvider<RegisteredClone> registeredClone,
            ProviderHoldLine providerHoldLine) {
        return new ServeAssembly(factoryProperties, serveProperties, timeEquipment, registeredClone, providerHoldLine);
    }

    /**
     * The page inside {@code serve} (design D11, D12 of supervise-daemon-loops-and-embed-dashboard):
     * handed the tracker wiring as its {@link BoardReaders} role only, so the credential seam
     * behind it gains no second holder (NFR-S1).
     */
    @Bean
    ServeDashboard serveDashboard(
            TrackerWiring trackerWiring,
            ProjectScope projectScope,
            FactoryProperties factoryProperties,
            TimeEquipment timeEquipment) {
        return new ServeDashboard(trackerWiring, projectScope, factoryProperties, timeEquipment);
    }

    /**
     * The serve runtime assembly, built once over the daemon's fixed equipment and held by the
     * command (design D7 of collapse-composition-roots).
     */
    @Bean
    ServeRuntimeAssembly serveRuntimeAssembly(
            SlotWiringFactory slotWiringFactory,
            ServeAssembly serveAssembly,
            TaskGit git,
            SandboxLifecyclePass sandboxLifecyclePass,
            SandboxProperties sandboxProperties,
            ServeDashboard serveDashboard) {
        return new ServeRuntimeAssembly(
                slotWiringFactory, serveAssembly, git, sandboxLifecyclePass, sandboxProperties, serveDashboard);
    }

    /**
     * {@code take}'s production seams, with the installation's {@link ServeProperties} for batch
     * mode (FR2 of add-factory-serve: "the N limit applies to batch and serve"), the process
     * time equipment and the console owner the takeover prompt reads the operator through
     * (finding F119 of tighten-spec-contract).
     */
    @Bean
    TakeCommandSeams takeCommandSeams(ServeProperties serveProperties, TimeEquipment timeEquipment, ConsoleIO console) {
        return TakeCommandSeams.defaults(timeEquipment, console).withServeProperties(serveProperties);
    }

    /**
     * {@code gnomish take}, working in the registered clone the configuration loader resolved and
     * claiming under an instance id that names its project (FR3, FR10 of add-project-registry).
     */
    @Bean
    TakeCommand takeCommand(
            SlotWiringFactory slotWiringFactory,
            TaskGit git,
            FactoryProperties factoryProperties,
            ProjectScope projectScope,
            TrackerWiring trackerWiring,
            TakeCommandSeams takeCommandSeams,
            SandboxLifecyclePass sandboxLifecyclePass) {
        return new TakeCommand(
                slotWiringFactory,
                git,
                factoryProperties,
                projectScope,
                trackerWiring,
                takeCommandSeams,
                sandboxLifecyclePass);
    }

    /**
     * The image half of {@code serve}'s startup assessment (design D17 of add-sandbox-base-image):
     * the Docker adapter's checks under the daemon's {@code tracked} ownership, with the clone read
     * lazily because the bean exists only once a project was resolved.
     */
    @Bean
    SandboxImageReadiness sandboxImageReadiness(
            ProjectScope projectScope, SandboxProperties sandboxProperties, FactoryProperties factoryProperties) {
        return new TrackedImageReadiness(projectScope, sandboxProperties, factoryProperties);
    }

    /**
     * The runtime-disk condition's recovery probe (design D17 of harden-verification-integrity): the
     * Docker adapter's free-space probe asked for no task, stamped as the readiness probe is.
     */
    @Bean
    RuntimeDiskProbe runtimeDiskProbe(
            ProjectScope projectScope, SandboxProperties sandboxProperties, FactoryProperties factoryProperties) {
        return new TrackedRuntimeDiskProbe(
                new TrackedImageReadiness(projectScope, sandboxProperties, factoryProperties),
                sandboxProperties,
                factoryProperties);
    }

    /**
     * The three pre-claim startup steps of {@code serve} (FR12 of add-factory-serve; design D17 of
     * add-sandbox-base-image), the operator preconditions assessed through the ports a slot reaches
     * them by: the clone's ref format, the process's one mode selector, the image readiness — held by
     * the process's one {@link ServePreconditions}, which {@code doctor} asks too.
     */
    @Bean
    ServeStartupGates serveStartupGates(
            TrackerWiring trackerWiring,
            TaskGit git,
            ServePreconditions servePreconditions,
            @Qualifier("errorConsoleIO") ConsoleIO errorConsoleIO,
            FactoryProperties factoryProperties) {
        return new ServeStartupGates(
                trackerWiring, git, servePreconditions, errorConsoleIO, factoryProperties.providerAccounts());
    }

    /** {@code gnomish serve}, driving the real {@link FeedAutomaton#run}. */
    @Bean
    ServeCommand serveCommand(
            ServeRuntimeAssembly serveRuntimeAssembly,
            ServeStartupGates serveStartupGates,
            ProjectScope projectScope,
            ServeProperties serveProperties,
            TrackerWiring trackerWiring,
            @Qualifier("errorConsoleIO") ConsoleIO errorConsoleIO) {
        return new ServeCommand(
                serveRuntimeAssembly,
                serveStartupGates,
                projectScope,
                serveProperties,
                trackerWiring,
                FeedAutomaton::run,
                errorConsoleIO);
    }

    /**
     * Routes every subcommand but {@code run} (FR13, FR14 of add-git-workflow; FR9 of add-tracker-port;
     * FR18, FR19 of model-task-run-aggregate).
     */
    @Bean
    SubcommandDispatch subcommandDispatch(
            ReportCommands reportCommands,
            AdmitCommand admit,
            BoxesCommand boxesCommand,
            TakeCommand takeCommand,
            ServeCommand serveCommand) {
        return new SubcommandDispatch(reportCommands, admit, boxesCommand, takeCommand, serveCommand);
    }
}
