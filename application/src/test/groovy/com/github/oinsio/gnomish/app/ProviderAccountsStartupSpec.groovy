package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.DefaultBranchDiscovery
import com.github.oinsio.gnomish.app.port.git.OriginContact
import com.github.oinsio.gnomish.app.port.pipeline.BoundConfiguration
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.workspace.WorkspaceFactory
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.baseref.BaseDefinition
import com.github.oinsio.gnomish.baseref.DefaultBranch
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.gitobjects.ObjectId
import java.nio.file.Path
import java.nio.file.Paths
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of add-subscription-limit-gate: {@code factory.provider-accounts} is graded at startup, on
 * both startup reads of the law — {@link PipelineStartup} for {@code run}, {@link TrustedTierStartup}
 * for {@code take} and {@code serve} — and a refusal takes the shape of a law that fails to load:
 * its located errors, exit 3. A graded startup carries the accounts beside the definition.
 */
class ProviderAccountsStartupSpec extends Specification {

    private static final Path DIR = Paths.get('/repo')
    private static final ObjectId LAW_COMMIT = new ObjectId('c' * 40)
    private static final String UNKNOWN = "operator configuration: factory.provider-accounts.codex: no executor" +
    " named 'codex' runs in this factory"

    @TempDir
    Path projectRoot

    private BaseRefGit baseRefs = Stub()
    private PipelineSource pipelineSource = Stub()

    private static FactoryProperties accounts(Map<String, String> configured) {
        new FactoryProperties('test-instance', null, null, null, null, null, null, null, null, configured)
    }

    private PipelineLoadOutcome runStartup(Map<String, String> configured) {
        GnomishProjectFixture.writeGnomishFile(projectRoot, 'config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\n')
        GnomishProjectFixture.writePlanStage(projectRoot)
        def startup = new PipelineStartup(TrackerValidatorStub.plainSource(), { Path root ->
            new DirectoryWorkspace(root)
        } as WorkspaceFactory, accounts(configured))
        startup.load(new RunArguments(projectRoot, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null))
    }

    private TrustedTierStartup.StartupLaw takeStartup(Map<String, String> configured) {
        baseRefs.discoverDefaultBranch(DIR) >> new DefaultBranchDiscovery.Discovered(new DefaultBranch('main'))
        baseRefs.refresh(DIR, 'main') >> new BaseRefreshOutcome.Refreshed('main', LAW_COMMIT.hex(), BaseRefKind.BRANCH, OriginContact.CONTACTED)
        pipelineSource.bindConfiguration(*_) >> new BoundConfiguration(
                new LoadOutcome.Loaded(new PipelineDefinition('1', new AutonomyLimits(3), [])), BaseDefinition.none(), LAW_COMMIT)
        TrustedTierStartup.bind(DIR, baseRefs, pipelineSource, [:], configured)
    }

    // FR12: run's startup read carries the graded accounts beside the definition
    def "FR12: run's startup carries the accounts the operator named, and the default for the rest"() {
        when:
        def loaded = runStartup([claude: 'team-a']) as PipelineLoadOutcome.Loaded

        then:
        loaded.accounts().keyOf('claude') == new ConditionKey('claude', 'team-a')
        loaded.accounts().keyOf('command') == new ConditionKey('command', 'default')
    }

    // FR12: an unknown executor name fails run's startup as a law error does, located
    def "FR12: run's startup fails on an unknown executor name with the located error"() {
        when:
        def outcome = runStartup([codex: 'work'])

        then:
        outcome instanceof PipelineLoadOutcome.Failed
        (outcome as PipelineLoadOutcome.Failed).renderedErrors().size() == 1
        (outcome as PipelineLoadOutcome.Failed).renderedErrors()[0].startsWith(UNKNOWN)
    }

    // FR12: take's and serve's startup read carries the graded accounts in the startup law
    def "FR12: the startup law of take and serve carries the graded accounts"() {
        expect:
        takeStartup([claude: 'team-a']).accounts().keyOf('claude') == new ConditionKey('claude', 'team-a')
        takeStartup([:]).accounts().keyOf('claude') == new ConditionKey('claude', 'default')
    }

    // FR12: an unknown executor name fails take's and serve's startup with the law-load exception
    def "FR12: take's and serve's startup fails on an unknown executor name with the located error"() {
        when:
        takeStartup([codex: 'work'])

        then:
        def e = thrown(PipelineLoadFailedException)
        e.renderedErrors().size() == 1
        e.renderedErrors()[0].startsWith(UNKNOWN)
    }
}
