package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import spock.lang.Specification

/**
 * The sandbox half of the {@code PipelineMapper} contract (FR12/FR16 of add-sandbox-core):
 * the Mechanism {@code sandbox} block and an external check's pin paths load into the typed
 * domain model, and when the manifest declares neither the documented defaults land instead.
 * The removed {@code requiresFresh} and {@code verifyIn} keys are the loader's
 * ({@link PipelineLoaderRemovedKeySpec}, FR10 of harden-verification-integrity).
 *
 * <p>Implements FR12, FR16 of add-sandbox-core.
 */
class PipelineMapperSandboxSpec extends Specification implements PipelineMapperFixtureSupport {

    // Scenario: pipeline/pipeline-config / Declarations load into the typed model
    // Scenario: pipeline/pipeline-config / Declared pin paths load into the typed model
    def "maps sandbox declarations and external pin paths into the typed model"() {
        given: 'a stage declaring a sandbox, a command, and a pinned external'
        def dto = new StageDto('Build it', [new ArtifactInputDto.Source()], [new ArtifactOutputDto('o')],
        new ExecutorDto('agent-cli', 'm', null, new SandboxDto(['docker-inside'], null)),
        'i.md',
        [
            new VerifyCheckDto.Command('./gradlew test', null),
            new VerifyCheckDto.External('ci.yml', null, null, '30s', '5m', null, ['.github/workflows/ci.yml'], null),
        ] as List<VerifyCheckDto>,
        null, 'auto')

        when:
        def result = PipelineMapper.map(config('1', 3), [entry('build', dto)])

        then: 'no mapping errors and the declarations are typed onto the domain model'
        result.errors().isEmpty()
        def stage = result.definition().stages()[0]
        stage.executor().sandbox() == new Sandbox(['docker-inside'])
        (stage.verify()[1] as VerifyCheck.Executor).pinPaths() == ['.github/workflows/ci.yml']
    }

    // an absent sandbox maps to none(), absent pin paths to empty
    def "applies sandbox and pin-path defaults when the manifest declares none"() {
        given: 'a stage declaring no sandbox, a plain command, and an unpinned external'
        def dto = new StageDto('Build', [new ArtifactInputDto.Source()], [new ArtifactOutputDto('o')],
        new ExecutorDto('agent-cli', 'm', null),
        'i.md',
        [
            new VerifyCheckDto.Command('./gradlew test', null),
            new VerifyCheckDto.External('ci.yml', '30s', '5m', null),
        ] as List<VerifyCheckDto>,
        null, 'auto')

        when:
        def result = PipelineMapper.map(config('1', 3), [entry('build', dto)])

        then: 'the defaults land on the typed model'
        result.errors().isEmpty()
        def stage = result.definition().stages()[0]
        stage.executor().sandbox() == Sandbox.none()
        (stage.verify()[1] as VerifyCheck.Executor).pinPaths() == []
    }
}
