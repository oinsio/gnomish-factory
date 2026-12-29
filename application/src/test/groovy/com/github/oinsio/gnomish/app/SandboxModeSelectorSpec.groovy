package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.SideStageLaw
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.HostBindingProvider
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR14, G2, UX2, D13 of add-sandbox-core (the integration pass): the git-mode
 * run-shape selector — host only when the operator names it, fail-closed
 * refusals for unmet needs, mixed bindings, and missing container
 * prerequisites, each with one clear error naming the way out.
 *
 * <p>FR6, NFR-S1 of add-project-registry: the way out is a line in the run's own project file,
 * named by its path — the bindings and the image are read from nowhere else.
 */
class SandboxModeSelectorSpec extends Specification implements SandboxBindingFixtures {

    private static final RegisteredClone CLONE =
    RegisteredCloneFixture.unregistered(Path.of('/srv/gnomish'), Path.of('/src/widgets'))

    private static final Path PROJECT_FILE = CLONE.layout().config()

    private static StageDefinition stage(String name, Sandbox sandbox = Sandbox.none()) {
        new StageDefinition(
                name, 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:], sandbox),
                'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition pipeline(StageDefinition... stages) {
        new PipelineDefinition('1', new AutonomyLimits(3), stages as List)
    }

    private static SandboxProperties sandbox(String image) {
        new SandboxProperties(image, null, null, null, [], false, null, null, null, null, null, null)
    }

    /**
     * The bindings the classpath contributes in production: host from the port module, container
     * from the docker backend module — stood in for here, since this module carries neither backend
     * (FR3, D6 of open-adapter-binding-registry). Passed in rather than looked up, because the
     * selector takes the registry as a parameter.
     */
    private static AdapterBindingRegistry registry() {
        AdapterBindingRegistry.ratified(
                [
                    new HostBindingProvider(),
                    containerProvider()
                ], BindingTrustTable.firstParty())
    }

    /**
     * Plans over a selector built for this one call: the four inputs are the selector's
     * construction (FR18, design D22 of supervise-daemon-loops-and-embed-dashboard), the
     * pipeline and the clone its per-call job; the runtime probe answers {@code dockerAvailable}.
     */
    private static SandboxModeSelector.Plan plan(
            PipelineDefinition definition,
            BindingProperties bindings,
            SandboxProperties sandbox,
            AdapterBindingRegistry registry,
            boolean dockerAvailable) {
        new SandboxModeSelector(bindings, sandbox, registry, {
            -> dockerAvailable
        } as ContainerRuntimeProbe)
        .plan(definition, CLONE)
    }

    private static AdapterBindingRegistry hostOnlyRegistry() {
        AdapterBindingRegistry.ratified([new HostBindingProvider()], BindingTrustTable.firstParty())
    }

    def "an explicit host default plans a host run"() {
        when:
        def result = plan(
                pipeline(stage('a'), stage('b')), new BindingProperties('host', [:]), sandbox(null),
                registry(), false)

        then:
        result == new SandboxModeSelector.Plan(SandboxModeSelector.Plan.Mode.HOST)
    }

    def "D13: the container default without an image refuses naming both ways out, never silent host"() {
        when:
        plan(pipeline(stage('a')), new BindingProperties(null, [:]), sandbox(null),
        registry(), false)

        then:
        def e = thrown(UsageException)
        e.message.contains("set the sandbox image in ${PROJECT_FILE}")
        e.message.contains("factory.bindings.default: host in ${PROJECT_FILE}")
    }

    // Scenario: sandbox/execution-environment / Mismatch refuses fail-closed
    // Scenario: plugin/adapter-binding-registry / Unmet need is refused fail-closed
    def "FR14/UX2: an unmet stage need refuses fail-closed naming the stage and the need"() {
        given: 'a host-bound stage declaring a need only the container passport satisfies'
        def needy = stage('a', new Sandbox(['egress-control']))

        when:
        plan(pipeline(needy), new BindingProperties('host', [:]), sandbox(null),
        registry(), false)

        then:
        def e = thrown(UsageException)
        e.message.contains('"a"')
        e.message.contains('egress-control')
        e.message.contains("factory.bindings.* in ${PROJECT_FILE}")
    }

    def "mixed host and container bindings within one pipeline are refused honestly"() {
        when:
        plan(
                pipeline(stage('a'), stage('b')),
                new BindingProperties('host', [b: 'container']),
                sandbox('img:1'),
                registry(), false)

        then:
        def e = thrown(UsageException)
        e.message.contains('mixed host/container')
        e.message.contains("factory.bindings.* in ${PROJECT_FILE}")
    }

    def "an unknown binding name is a usage error naming the configuration and its file"() {
        when:
        plan(pipeline(stage('a')), new BindingProperties('vm', [:]), sandbox(null),
        registry(), false)

        then:
        def e = thrown(UsageException)
        e.message.contains("invalid factory.bindings configuration in ${PROJECT_FILE}")
        e.message.contains("in the project file's factory.bindings.*")
    }

    // G2, D13: with both prerequisites met (image + reachable runtime, scripted probe) the default
    // bindings plan a CONTAINER run — a real plan carrying the mode alone (design D11 of
    // harden-verification-integrity), never null.
    def "the container default with an image and a reachable runtime plans a container run"() {
        when:
        def result = plan(
                pipeline(stage('a'), stage('b')),
                new BindingProperties(null, [:]),
                sandbox('img:1'),
                registry(), true)

        then:
        result == new SandboxModeSelector.Plan(SandboxModeSelector.Plan.Mode.CONTAINER)
    }

    // D13: a blank (whitespace-only) image is as absent as a null one — same fail-closed refusal.
    def "D13: a blank container image refuses naming factory.sandbox.image, never silent host"() {
        when:
        plan(
                pipeline(stage('a')), new BindingProperties(null, [:]), sandbox('   '),
                registry(), true)

        then:
        def e = thrown(UsageException)
        e.message.contains('factory.sandbox.image')
    }

    // D13, G2: an unreachable Docker runtime refuses naming both ways out — never a host fallback.
    // D19 of add-sandbox-base-image, NFR-R2: the plan meets the runtime first, so its refusal is the
    // typed operator precondition the box would throw, the message unchanged; the plan's other
    // refusals (blank image above, mixed bindings, unmet needs below) stay UsageException.
    // Scenario: sandbox/execution-environment / No silent weakening
    def "D13, D19: an unreachable Docker runtime refuses as the typed runtime precondition, naming both ways out"() {
        when:
        plan(
                pipeline(stage('a')), new BindingProperties(null, [:]), sandbox('img:1'),
                registry(), false)

        then:
        def e = thrown(ContainerRuntimeUnavailableException)
        e.message.contains('Docker runtime is unreachable')
        e.message.contains("factory.bindings.default: host in ${PROJECT_FILE}")
    }

    // FR6 of open-adapter-binding-registry: reconciliation is unchanged by the registry — the
    // passport it checks against is now the registry-resolved one, and an unmet need is still
    // refused fail-closed before the stage runs, naming exactly what was unmet.
    // Scenario: plugin/adapter-binding-registry / Unmet need is refused fail-closed
    def "FR6: an unmet need is refused fail-closed against the registry-resolved passport"() {
        given: 'a container-bound stage declaring the one need the container passport does not satisfy'
        def needy = stage('a', new Sandbox(['docker-inside']))

        when: 'the default (container) bindings are planned'
        plan(
                pipeline(needy), new BindingProperties(null, [:]), sandbox('img:1'),
                registry(), true)

        then: 'the refusal names the stage, the bound adapter and the unmet need — before any stage runs'
        def e = thrown(UsageException)
        e.message.contains('"a"')
        e.message.contains('container')
        e.message.contains('docker-inside')
    }

    // M3/FR4/D4 of open-adapter-binding-registry: with the container backend module stripped from
    // the distribution, the container default is unsatisfiable — refused with the discovered
    // options and both ways out named, never a silent fallback to host.
    // Scenario: plugin/adapter-binding-registry / Absent container module fails fast, never host
    def "M3: the container default with the backend module absent refuses naming the options"() {
        when: 'a registry without the container binding is planned against'
        plan(
                pipeline(stage('a')), new BindingProperties(null, [:]), sandbox('img:1'),
                hostOnlyRegistry(), true)

        then: 'the refusal names the missing default, what was discovered, and the explicit opt-out'
        def e = thrown(UsageException)
        e.message.contains('factory.bindings')
        e.message.contains('container')
        e.message.contains('[host]')
        e.message.contains("invalid factory.bindings configuration in ${PROJECT_FILE}")
        e.message.contains('factory.bindings.default: host in the project file')
    }

    def "FR13 of add-sandbox-base-image: runsInBox answers the planned mode: #binding"() {
        given:
        def selector = new SandboxModeSelector(new BindingProperties(binding, [:]), sandbox('img:1'), registry(), {
            -> true
        } as ContainerRuntimeProbe)

        expect:
        selector.runsInBox(pipeline(stage('a')), CLONE) == boxed

        where:
        binding | boxed
        'host' | false
        'container' | true
    }

    // FR2 of add-signal-transitions: a rule may enter the side stage, so its binding is planned too
    def "FR2: a side stage bound to another adapter than the main line is a mixed pipeline"() {
        when:
        plan(SideStageLaw.aside(pipeline(stage('a'))), new BindingProperties('host', [a: 'container']),
        sandbox('img:1'), registry(), false)

        then:
        def e = thrown(UsageException)
        e.message.startsWith('mixed host/container stage bindings within one pipeline are not supported')
    }
}
