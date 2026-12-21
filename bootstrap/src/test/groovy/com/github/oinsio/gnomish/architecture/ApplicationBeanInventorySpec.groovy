package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.FactoryBoot
import com.github.oinsio.gnomish.app.OperatorHomeFixture
import java.nio.file.Path
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.context.ConfigurableApplicationContext
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
/**
 * The first-party bean inventory of the booted context: every bean whose definition the factory's
 * own code contributes — a scanned or imported first-party class, or a {@code @Bean} method on a
 * first-party configuration — listed by name. A change that adds, drops or renames a bean edits
 * {@link #EXPECTED} in the same diff, so a silent gain or loss fails here instead of passing the
 * "the context boots" check unnoticed.
 *
 * <p>Implements NFR-R2 of collapse-composition-roots: the context gains only the beans that
 * change names in NFR-R2, and it loses none but the ones that requirement sanctions. FR3, FR10 of
 * add-project-registry: {@code projectScope} joins (the clone every project-scoped command works
 * in), {@code takeCommandSeams} joins (take's clock moved into its seams), and {@code
 * runArgumentsParser} leaves (the run drive builds its parser over the clone). FR18 of
 * supervise-daemon-loops-and-embed-dashboard (design D22): {@code containerRuntimeProbe} and
 * {@code sandboxModeSelector} join (the execution-mode decision is built once by the root); FR9,
 * FR10 (design D11, D12): {@code serveDashboard} joins (the page inside serve, holding the tracker
 * wiring only as its board-reader role). F119 of tighten-spec-contract (design D12): {@code
 * workspaceFactory} joins (the host workspace realization the root hands to the use cases). FR13 of
 * add-sandbox-base-image (design D17): {@code sandboxImageReadiness} and {@code serveStartupGates}
 * join (the image half of serve's startup assessment, and the three pre-claim steps that hold it).
 * FR1, FR4 of add-doctor-command (design D3): the fifteen doctor checks, {@code doctorSurvey},
 * {@code doctorProjectReadings}, {@code processLaunchAssessment} and {@code hooksPathLeftover} join,
 * and {@code servePreconditions} (with its {@code operatorPreconditionsConfiguration}) becomes a bean
 * serve's gates and doctor share. FR3 of add-doctor-command (design D7): {@code trackerReadProbe}, the
 * online check, joins. FR11 of harden-verification-integrity (design D14 as amended, D18): {@code
 * processInstanceConfiguration} and its lazy {@code processInstanceId} join (the process's one
 * instance id). FR14 of harden-verification-integrity (design D17): {@code runtimeDiskProbe} joins
 * (the runtime-disk condition's recovery probe). D21 of model-task-run-aggregate: {@code
 * serveExitCodeExceptionMapper} and {@code takeExitCodeExceptionMapper} leave, since {@code
 * runExitCodeMapper} answers for every exception.
 */
class ApplicationBeanInventorySpec extends Specification {

    @Shared
    @TempDir
    Path operatorHomeDir

    @Shared
    OperatorHomeFixture operatorHome

    @Shared
    ConfigurableApplicationContext context

    private static final String PRODUCTION_ROOT = 'com.github.oinsio.gnomish.'

    private static final List<String> EXPECTED = [
        'adHocTaskSynthesizer',
        // FR22 of harden-verification-integrity: `gnomish admit`, its configuration and its write half
        'admitCommand',
        'admitConfiguration',
        'adapterBindingRegistry',
        // FR1, FR4 of add-doctor-command (design D3): one bean per doctor check, the survey, the
        // readings facade and the launch assessment; servePreconditions becomes its own bean
        'agentCliDoctorCheck',
        'agentCredentialDoctorCheck',
        'attemptPersistence',
        'boardCommand',
        // FR18, FR19 of model-task-run-aggregate (design D21): `gnomish boxes`, its inventory and its
        // configuration. Its exit code 4 is a row of runExitCodeMapper, the one mapper
        'boxInventory',
        'boxesCommand',
        'boxesConfiguration',
        // Task 5.2 of migrate-verify-to-executor-contract: the built-ins' params validators, named by core
        'builtInCheckConfiguration',
        'checkEquipment',
        'checkParamsValidatorRegistry',
        'claimEpochBook',
        'com.github.oinsio.gnomish.adapter.sandbox.SandboxBindingConfiguration',
        'com.github.oinsio.gnomish.adapter.tracker.TrackerAdapterConfiguration',
        'configurationDoctorCheck',
        'containerRuntimeProbe',
        'containerSupports',
        'dashboardCommand',
        'dockerDoctorCheck',
        // FR7 of add-doctor-command: gnomish doctor, dispatched before the git floor refusal
        'doctorCommand',
        'doctorProjectReadings',
        'doctorSurvey',
        'errorConsoleIO',
        // FR12, UX2 of define-executor-contract: gnomish executor verify, the conformance kit
        'executorVerifyCommand',
        'factory-com.github.oinsio.gnomish.FactoryProperties',
        'factory.bindings-com.github.oinsio.gnomish.sandbox.BindingProperties',
        'factory.sandbox-com.github.oinsio.gnomish.sandbox.SandboxProperties',
        'factory.serve-com.github.oinsio.gnomish.ServeProperties',
        'factoryApplication',
        'factoryVersionDoctorCheck',
        'filesExistCheckRunner',
        'gitFloorDoctorCheck',
        'gitProcessRunner',
        'gitVersionCheck',
        'guardImageDoctorCheck',
        'hooksPathDoctorCheck',
        'hooksPathLeftover',
        'instantSource',
        'launcherHelperDoctorCheck',
        'legacyLayoutDoctorCheck',
        'manualRunAssembly',
        'manualRunConfiguration',
        'manualRunDrive',
        'manualRunRunner',
        'manualRunners',
        'operatorAdmissionGit',
        'operatorPreconditionsConfiguration',
        // FR5 of fix-untruthful-operator-reports (D3): the process's one pickup holder
        'pickupHolder',
        'pipelineDoctorCheck',
        'pipelineSource',
        'pipelineStartup',
        // FR11 of harden-verification-integrity (D14 as amended, D18): the process's one instance id
        'processInstanceConfiguration',
        'processInstanceId',
        'processLaunchAssessment',
        'projectCommand',
        'projectScope',
        // FR14, UX4 of add-subscription-limit-gate: the hold renderer over the operator's zone, and the
        // run's exception reporting built over it
        'providerHoldLine',
        'refFormatDoctorCheck',
        'registrationDoctorCheck',
        'reportCommands',
        'runExceptionReporting',
        'runExitCodeMapper',
        // FR5 of fix-untruthful-operator-reports (D3): the run-summary copy both manual-run holders share
        'runSummaryAssembly',
        'runtimeDiskProbe',
        'sandboxImageDoctorCheck',
        'sandboxImageReadiness',
        'sandboxLifecyclePass',
        'sandboxModeSelector',
        'secretsDoctorCheck',
        'secretsProvider',
        'serveAssembly',
        'serveCommand',
        'serveDashboard',
        'servePreconditions',
        'serveRuntimeAssembly',
        'serveStartupGates',
        'shellCommandCheckRunner',
        'slotWiringFactory',
        'statusCommand',
        'subcommandDispatch',
        'systemConsoleIO',
        'takeCommand',
        'takeCommandSeams',
        'taskGit',
        'taskIdRandom',
        'timeEquipment',
        'trackerAdapterRegistry',
        'trackerCommandConfiguration',
        'trackerEndpointRegistry',
        'trackerReadProbe',
        'trackerSubsectionValidatorRegistry',
        'trackerWiring',
        'usageCommand',
        'workspaceFactory',
    ]

    // Design D8 of add-project-registry: booted through the CommandExit argument registration,
    // against a factory home of the spec's own.
    def setupSpec() {
        operatorHome = OperatorHomeFixture.install(operatorHomeDir.resolve('home'))
        context = FactoryBoot.boot()
    }

    def cleanupSpec() {
        context?.close()
        operatorHome?.close()
    }

    // NFR-R2 of collapse-composition-roots: the inventory is exactly the declared list
    // Scenario: build-system/module-layering / Startup wiring is unchanged by the split
    def "the context holds exactly the declared first-party beans"() {
        expect:
        firstPartyBeanNames() == EXPECTED.toSorted()
    }

    private List<String> firstPartyBeanNames() {
        ConfigurableListableBeanFactory factory = context.beanFactory
        factory.beanDefinitionNames.findAll { name ->
            def definition = factory.getBeanDefinition(name)
            def origin = definition.beanClassName
                    ?: definition.factoryBeanName?.with {
                        factory.getType(it)?.name
                    }
            origin?.startsWith(PRODUCTION_ROOT)
        }.toSorted()
    }
}
