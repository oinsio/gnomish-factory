package com.github.oinsio.gnomish.adapter.pipeline

import spock.lang.Specification

/**
 * {@link PipelineMapper} maps the law's executor declarations beside its stages, and the mapping
 * errors keep their order — the stages', then the tracker's, then the declarations' (NFR-R1 of
 * load-pipeline-config). A check naming a credentialed executor declares no box (FR10, design D11 of
 * harden-verification-integrity), so the declarations hand the checks nothing.
 */
class PipelineMapperCredentialedCheckSpec extends Specification implements PipelineMapperFixtureSupport {

    private static ConfigDto law(Map<String, ExecutorDeclarationDto> executors) {
        new ConfigDto('1', new AutonomyDto(1), null, null, executors)
    }

    private static ExecutorDeclarationDto program(List<String> credentials, Map<String, Object> settings = null) {
        new ExecutorDeclarationDto('program', ['./run'], settings, credentials, null)
    }

    private static VerifyCheckDto.Executor check(String executor, String interval = '10s') {
        new VerifyCheckDto.Executor(executor, 'gate', null, interval, '2m', null, null, null, null, null)
    }

    // NFR-R1 of load-pipeline-config: mapping the declarations first leaves the error order as it was
    def "a declaration's mapping error still follows the stages' mapping errors"() {
        when:
        def result = PipelineMapper.map(law([sonarqube: program([], [key: null])]), [
            entry('p', ioLessStage([
                check('sonarqube', 'soon')
            ]))
        ])

        then:
        result.definition() == null
        result.errors()*.where() == [
            'verify[0].interval',
            'executors.sonarqube.settings.key'
        ]
    }
}
