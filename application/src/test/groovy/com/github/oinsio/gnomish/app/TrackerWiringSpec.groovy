package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.DefaultBranchDiscovery
import com.github.oinsio.gnomish.app.port.git.OriginContact
import com.github.oinsio.gnomish.app.port.pipeline.BoundConfiguration
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerReadVerdict
import com.github.oinsio.gnomish.baseref.BaseDefinition
import com.github.oinsio.gnomish.baseref.DefaultBranch
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.gitobjects.ObjectId
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@link TrackerWiring} (design D2 of collapse-composition-roots, the {@code TrackerWiring} row):
 * the one owner of the adapter registry, the credential seam and the definition source, and of the
 * sequence they are used in. Folds the former {@code TrackerResolutionSpec} (task 5.13 of
 * add-tracker-port) and {@code TakeRefResolutionSpec} (task 8.7 of split-into-modules), whose
 * static helpers this class absorbed.
 *
 * <p>Implements FR4, NFR-S1 of collapse-composition-roots; FR9, FR17 of add-tracker-port; FR4 of
 * fix-claim-epoch-fence; FR10, FR23, NFR-S1 of supervise-daemon-loops-and-embed-dashboard.
 */
class TrackerWiringSpec extends Specification {

    private static final TrackerConfig GITHUB = new TrackerConfig('github', 3)
    private static final MapSecretsProvider SECRETS = MapSecretsProvider.NONE

    @TempDir
    Path projectDir

    /** The wiring's own time equipment: the identity every context it builds must carry (FR23). */
    private static final TimeEquipment TIME = VirtualTimeEquipment.create()

    private static TrackerWiring wiring(Map<String, TrackerAdapterFactory> registry,
            PipelineSource source = TrackerValidatorStub.acceptingGithubSource()) {
        new TrackerWiring(registry, SECRETS, source, TIME)
    }

    // FR4 of fix-claim-epoch-fence: the claiming funnel builds the adapter over the bundle's own
    //     tenure record AND records into that same record, so a claim and the commits stamped under
    //     it can never be described by two different books.
    def "resolveTracker builds the adapter over the bundle's tenure record and records claims into it"() {
        given: 'a factory that answers the epoch-aware create, and a tenure record from a bundle'
        def trackerConfig = new TrackerConfig('fixture', 3, [:])
        def book = new ClaimEpochBook()
        def live = Mock(Tracker)
        def factory = Mock(TrackerAdapterFactory)
        def instanceId = InstanceId.generate('gnomish-factory')

        when:
        def resolved = wiring([fixture: factory]).resolveTracker(factory, trackerConfig, instanceId, book)

        then: 'the adapter was handed one context carrying the SAME book, the wiring\'s own secrets and time'
        1 * factory.create({ TrackerAdapterContext c ->
            c.secrets().is(SECRETS) && c.config().is(trackerConfig) && c.instanceId() == instanceId.value() &&
            c.epochs().is(book) && c.timeEquipment().is(TIME)
        }) >> live

        when: 'a claim is acquired through the resolved tracker'
        def claimed = resolved.claim(new TaskRef('PROJ-1'), instanceId.value())

        then: 'the epoch the tracker issued landed in that same book'
        1 * live.claim(new TaskRef('PROJ-1'), instanceId.value()) >> new ClaimResult.Acquired(new ClaimEpoch(7))
        claimed == new ClaimResult.Acquired(new ClaimEpoch(7))
        book.epochFor('PROJ-1').orElse(null) == new ClaimEpoch(7)
    }

    // FR3 of add-plugin-architecture: a discovered provider no configuration selects stays dormant —
    //     resolving the selected type neither fails nor asks the other provider for anything
    //     (task 5.2 of migrate-verify-to-executor-contract: the tracker is the one discovered port).
    // Scenario: plugin/plugin-discovery / Dormant providers are not exercised
    def "a discovered provider the configuration does not select is never exercised"() {
        given:
        def selected = Mock(TrackerAdapterFactory)
        def dormant = Mock(TrackerAdapterFactory)
        def instanceId = InstanceId.generate('gnomish-factory')

        when:
        def wiring = wiring([github: selected, jira: dormant])
        def factory = wiring.resolveFactory(GITHUB)
        wiring.resolveTracker(factory, GITHUB, instanceId, new ClaimEpochBook())

        then: 'the selected provider builds the adapter'
        factory.is(selected)
        1 * selected.create(_) >> Mock(Tracker)

        and: 'the dormant one is asked nothing at all'
        0 * dormant._
    }

    def "resolveFactory returns the factory registered for the configured type"() {
        given:
        def factory = Mock(TrackerAdapterFactory)

        expect:
        wiring([github: factory, jira: Mock(TrackerAdapterFactory)]).resolveFactory(GITHUB).is(factory)
    }

    // FR17: the refusal names the unknown type and the registered ones as a stable, sorted list,
    //     so the operator hint is actionable and reads the same on every run.
    def "resolveFactory refuses an unregistered type, naming the supported ones sorted"() {
        given:
        def registry = [inmemory: Mock(TrackerAdapterFactory), github: Mock(TrackerAdapterFactory)]

        when:
        wiring(registry).resolveFactory(new TrackerConfig('unknown-type', 3, [:]))

        then:
        def ex = thrown(UsageException)
        ex.message.contains('unknown-type')
        ex.message.contains('github, inmemory')
    }

    def "supportedTypes renders the registered type keys sorted and comma-joined"() {
        expect:
        wiring(registry).supportedTypes() == expected

        where:
        registry || expected
        [:] || ''
        [github: Mock(TrackerAdapterFactory)] || 'github'
        [inmemory: Mock(TrackerAdapterFactory), github: Mock(TrackerAdapterFactory)] || 'github, inmemory'
    }

    // FR1 of add-board-command, design D8: a reader loads the working-tree pipeline, is built with
    //     the wiring's secrets over the command's minted instance id, and is left unwrapped — it never claims.
    def "resolveReadOnly loads the project's pipeline and builds a plain reader from its tracker section"() {
        given: 'a project whose .gnomish/ names the github tracker'
        GnomishProjectFixture.writeGnomishProject(projectDir)
        def tracker = Mock(Tracker)
        def factory = Mock(TrackerAdapterFactory)
        def readerId = InstanceId.generate('widgets-reader-instance')

        when:
        def resolution = wiring([github: factory]).resolveReadOnly(projectDir, readerId)

        then: 'one context — no tenure record — with the wiring\'s own secrets and time (FR23)'
        1 * factory.create({ TrackerAdapterContext c ->
            c.secrets().is(SECRETS) && c.config().type() == 'github' && c.instanceId() == readerId.value() &&
            c.epochs().epochFor('PROJ-1').isEmpty() && c.timeEquipment().is(TIME)
        }) >> tracker
        resolution.tracker().is(tracker)
        resolution.trackerConfig().type() == 'github'
    }

    // FR10, NFR-S1 of supervise-daemon-loops-and-embed-dashboard, design D11: the board client
    //     inside serve is built from the configuration and adapter factory serve bound from origin —
    //     the checkout's .gnomish/ is never read — under the reader's own id, with no tenure record,
    //     and handed back raw: neither health-wrapped nor epoch-stamped, and never the daemon's tracker.
    def "FR10: boardReader builds a plain reader from the bound configuration under the reader id"() {
        given: 'a bound tracker whose factory is NOT in the registry, and a definition source that must stay untouched'
        def boundConfig = new TrackerConfig('github', 5, [:])
        def factory = Mock(TrackerAdapterFactory)
        def daemonTracker = Mock(Tracker)
        def bound = new BoundTracker(new PipelineDefinition('1', new AutonomyLimits(3), []),
        new TrustedBaseContext(BaseDefinition.none(), new DefaultBranch('main')), boundConfig, factory, daemonTracker,
        InstanceId.generate('gnomish-factory'), ProviderHoldFixture.ACCOUNTS)
        def source = Mock(PipelineSource)
        def reader = Mock(Tracker)
        def readerId = InstanceId.generate('widgets-reader-instance')

        when:
        def built = wiring([:], source).boardReader(bound, readerId)

        then: 'one context from the bound configuration, under the reader id, with no tenure record'
        1 * factory.create({ TrackerAdapterContext c ->
            c.secrets().is(SECRETS) && c.config().is(boundConfig) && c.instanceId() == readerId.value() &&
            c.epochs().epochFor('PROJ-1').isEmpty() && c.timeEquipment().is(TIME)
        }) >> reader
        0 * source._
        0 * daemonTracker._

        and: 'the adapter instance comes back as built — no wrapper around it'
        built.is(reader)
    }

    def "resolveReadOnly refuses when no factory is registered for the project's tracker type"() {
        given:
        GnomishProjectFixture.writeGnomishProject(projectDir)

        when:
        wiring([:]).resolveReadOnly(projectDir, InstanceId.generate('widgets-reader-instance'))

        then:
        def ex = thrown(UsageException)
        ex.message.contains("unknown tracker type 'github'")
    }

    // FR9: a canonical ref is nobody's business but its own — it is wrapped as-is, and the adapter
    //     registry is never consulted, so an unconfigured tracker type cannot break it.
    def "resolveRef wraps an already-canonical ref verbatim without consulting the registry"() {
        expect:
        wiring([:]).resolveRef('github:owner/repo#42', GITHUB) == new TaskRef('github:owner/repo#42')
    }

    // FR9: the short-ref shapes the parser accepts are expanded by the registered adapter, which is
    //     what supplies the repository coordinates a bare number lacks — and only that adapter is asked.
    // Scenario: tracker/tracker-take / A hash-prefixed short ref expands like a bare number
    def "resolveRef expands a short ref #shortRef through the adapter registered for the declared type only"() {
        given:
        def expanded = new TaskRef('github:owner/repo#42')
        def github = Mock(TrackerAdapterFactory)
        def jira = Mock(TrackerAdapterFactory)

        when:
        def ref = wiring([github: github, jira: jira]).resolveRef(shortRef, GITHUB)

        then:
        1 * github.expandRef(GITHUB, shortRef) >> expanded
        0 * jira._
        ref == expanded

        where:
        shortRef << ['42', '#42']
    }

    // FR9: a short ref with no adapter for the declared type cannot be expanded at all, and that is
    //     an operator-facing configuration error naming the ref, the unknown type and what IS supported.
    def "resolveRef refuses a short ref when no adapter is registered for the declared type"() {
        when:
        wiring([:]).resolveRef('42', GITHUB)

        then:
        def ex = thrown(UsageException)
        ex.message.contains("cannot expand short ref '42'")
        ex.message.contains("unknown tracker type 'github'")
    }

    // FR9, design D8 of add-tracker-port; NFR-S1: the check is asked with the wiring's secrets,
    //     which the caller never holds — the wiring grants their use, not their possession.
    def "refuseForeignRef asks the factory with the wiring's own secrets and relays its verdict"() {
        given:
        def factory = Mock(TrackerAdapterFactory)
        def ref = new TaskRef('github:other/repo#1')

        when:
        def refusal = wiring([github: factory]).refuseForeignRef(factory, GITHUB, ref)

        then:
        1 * factory.refuseForeignRef(SECRETS, GITHUB, ref) >> Optional.of('ref names another repository')
        refusal == Optional.of('ref names another repository')
    }

    // FR3, design D7 of add-doctor-command; NFR-S1: the read probe is relayed with the wiring's own
    //     secrets to the factory of the configured type, and no adapter is built (create never runs).
    def "FR3: probeRead asks the configured type's factory with the wiring's own secrets and builds no adapter"() {
        given:
        def factory = Mock(TrackerAdapterFactory)
        def verdict = new TrackerReadVerdict.ReadConfirmed(['gnomish:ready'])

        when:
        def answer = wiring([github: factory]).probeRead(GITHUB)

        then:
        1 * factory.probeRead(SECRETS, GITHUB) >> verdict
        0 * factory.create(_)
        answer == verdict
    }

    def "FR3: probeRead of an unregistered type is refused with the shared unknown-type wording"() {
        when:
        wiring([:]).probeRead(GITHUB)

        then:
        def e = thrown(UsageException)
        e.message == "unknown tracker type 'github' — supported: "
    }

    // FR13 of add-base-ref-resolution: the startup law is bound through the wiring's OWN
    //     definition source — the one every fresh claim reads its task tier through — so the two
    //     reads cannot come from different sources (the sequence itself is TrustedTierStartupSpec's).
    def "bindStartupLaw binds the trusted tier through the wiring's own definition source"() {
        given:
        def source = Mock(PipelineSource)
        def baseRefs = Mock(BaseRefGit)
        def lawCommit = new ObjectId('b' * 40)
        def definition = new PipelineDefinition('1', new AutonomyLimits(3), [])

        when:
        def law = wiring([:], source).bindStartupLaw(projectDir, baseRefs, [:])

        then:
        1 * baseRefs.discoverDefaultBranch(projectDir) >> new DefaultBranchDiscovery.Discovered(new DefaultBranch('develop'))
        1 * baseRefs.refresh(projectDir, 'develop') >>
                new BaseRefreshOutcome.Refreshed('develop', lawCommit.hex(), BaseRefKind.BRANCH, OriginContact.CONTACTED)
        1 * source.bindConfiguration(LawBinding.atRevision(projectDir, lawCommit.hex()), _) >>
                new BoundConfiguration(new LoadOutcome.Loaded(definition), BaseDefinition.none(), lawCommit)

        and:
        law.definition() == definition
        law.lawCommit() == lawCommit
    }

    def "pipelineSource hands out the source the wiring was built with"() {
        given:
        def source = TrackerValidatorStub.acceptingGithubSource()

        expect:
        wiring([:], source).pipelineSource().is(source)
    }
}
