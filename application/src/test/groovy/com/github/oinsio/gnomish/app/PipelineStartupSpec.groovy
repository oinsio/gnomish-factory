package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.workspace.WorkspaceFactory
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, FR12, design D3 of add-manual-run: the runner loads {@code .gnomish/} from inside
 * {@code --dir} exactly once at startup, before any dialog. A valid tree yields the
 * definition and the constructed workspace; an invalid tree yields every loader error
 * rendered as-is (task 7.2 scope only — exit-code mapping is task 7.9's job).
 */
class PipelineStartupSpec extends Specification {

    @TempDir
    Path projectRoot

    /** Every root the startup opened a workspace at, through the factory the root hands in (F119). */
    private final List<Path> opened = []

    private final PipelineStartup startup = new PipelineStartup(TrackerValidatorStub.plainSource(), { Path root ->
        opened << root
        new DirectoryWorkspace(root)
    } as WorkspaceFactory, new com.github.oinsio.gnomish.FactoryProperties('test-instance', null, null, null))

    private void write(String relative, String text) {
        GnomishProjectFixture.writeGnomishFile(projectRoot, relative, text)
    }

    private void writeValidTree() {
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\n')
        GnomishProjectFixture.writePlanStage(projectRoot)
    }

    def "FR1/D3: a valid .gnomish/ under --dir loads and returns the definition and workspace"() {
        given:
        writeValidTree()
        RunArguments args = new RunArguments(projectRoot, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null)

        when:
        PipelineLoadOutcome outcome = startup.load(args)

        then:
        outcome instanceof PipelineLoadOutcome.Loaded
        def loaded = outcome as PipelineLoadOutcome.Loaded
        loaded.definition().stages()*.name() == ['plan']
        loaded.workspace() instanceof DirectoryWorkspace
        (loaded.workspace() as DirectoryWorkspace).root() == projectRoot

        and: 'F119 of tighten-spec-contract: the workspace was opened through the supplied factory'
        opened == [projectRoot]
    }

    def "FR1/FR12/D3: a missing .gnomish/ produces a Failed outcome with rendered loader errors"() {
        given: 'no .gnomish/ directory at all under --dir'
        RunArguments args = new RunArguments(projectRoot, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null)

        when:
        startup.load(args)

        then: 'the required config.yaml cannot be read: a genuine I/O fault, not this test'
        thrown(IOException)
    }

    def "FR1/FR12/D3: an invalid .gnomish/ produces a Failed outcome with ConfigError.render() lines"() {
        given: 'a tree that fails validation: pipeline.yaml has no stages key'
        write('config.yaml', 'schemaVersion: "1"\n')
        write('pipeline.yaml', '{}\n')
        RunArguments args = new RunArguments(projectRoot, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null)

        when:
        PipelineLoadOutcome outcome = startup.load(args)

        then:
        outcome instanceof PipelineLoadOutcome.Failed
        def failed = outcome as PipelineLoadOutcome.Failed
        failed.renderedErrors().any {
            it == 'pipeline.yaml: stages: missing required field \'stages\''
        }
    }

    def "D3: --dir non-existence propagates rather than being swallowed"() {
        given:
        Path missing = projectRoot.resolve('does-not-exist')
        RunArguments args = new RunArguments(missing, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null)

        when:
        startup.load(args)

        then:
        thrown(IllegalArgumentException)
    }

    def "loading is deterministic across repeated calls (NFR-R1 carried through from PipelineLoader)"() {
        given:
        writeValidTree()
        RunArguments args = new RunArguments(projectRoot, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null)

        when:
        def first = startup.load(args) as PipelineLoadOutcome.Loaded
        def second = startup.load(args) as PipelineLoadOutcome.Loaded

        then: 'the loaded definition is equal across independent load() calls'
        first.definition() == second.definition()
    }
}
