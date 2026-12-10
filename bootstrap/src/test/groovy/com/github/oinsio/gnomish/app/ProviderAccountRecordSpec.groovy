package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.workspace.WorkspaceFactory
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.bind.PlaceholdersResolver
import org.springframework.boot.context.properties.source.ConfigurationPropertySource
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import org.springframework.boot.convert.ApplicationConversionService
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of add-subscription-limit-gate, end to end over the real owners: the operator's setting bound
 * as Spring binds it, graded by the startup read of the law ({@link PipelineStartup}), and the key
 * {@link ProviderAccounts#keyOf} names written to a tracker as a condition task and listed back. The
 * account a condition task names is the operator's, or {@code default} when the operator named none.
 */
class ProviderAccountRecordSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-09T10:00:00Z')
    private static final ConditionText TEXT = new ConditionText('provider hold', 'Close this task to end the hold.')

    @TempDir
    Path projectRoot

    private ProviderAccounts startedWith(Map<String, String> operatorSettings) {
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\n')
        write('pipeline.yaml', 'stages:\n  - build\n')
        write('stages/build/instructions.md', 'build it\n')
        write('stages/build/stage.yaml', 'purpose: build it\nexecutor:\n  type: agent-cli\n  model: model-x\n'
                + 'instructions: stages/build/instructions.md\nadvancement: auto\n')
        def properties = new Binder([
            new MapConfigurationPropertySource(operatorSettings)
        ] as List<ConfigurationPropertySource>, null as PlaceholdersResolver,
        ApplicationConversionService.getSharedInstance()).bindOrCreate('factory', Bindable.of(FactoryProperties))
        def startup = new PipelineStartup(TrackerValidatorStub.plainSource(), { Path root ->
            new DirectoryWorkspace(root)
        } as WorkspaceFactory, properties)
        def outcome = startup.load(new RunArguments(projectRoot, new TaskSource.Inline('t'), null, null,
                RunArguments.Mode.GIT, null, null, false, null))
        (outcome as PipelineLoadOutcome.Loaded).accounts()
    }

    private static String recordedAccount(ProviderAccounts accounts) {
        def tracker = new InMemoryTracker()
        tracker.recordCondition(null, new ConditionRecord(accounts.keyOf('claude'), 'quota', ModelScope.ALL,
                AT.plusSeconds(3600), 0, 'gnomish-factory-x7k2q1', AT), TEXT)
        def listed = tracker.listConditions()
        assert listed.size() == 1
        (listed[0].reading() as ConditionReading.Written).record().key().account()
    }

    private void write(String relative, String text) {
        Path file = projectRoot.resolve('.gnomish').resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    // Scenario: lifecycle/provider-conditions / An unset account is default
    def "FR12: a hold recorded by a factory that names no account for the executor names the account default"() {
        expect:
        recordedAccount(startedWith([:])) == 'default'
        recordedAccount(startedWith(['factory.provider-accounts.command': 'team-a'])) == 'default'
    }

    // Scenario: lifecycle/provider-conditions / A configured account is used
    def "FR12: a hold recorded by a factory configured with an account for the executor names that account"() {
        expect:
        recordedAccount(startedWith(['factory.provider-accounts.claude': 'team-a@corp'])) == 'team-a@corp'
    }
}
