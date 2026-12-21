package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D21 of model-task-run-aggregate, the single-owner row "Exception to exit code": one
 * mapper turns the exception a command ends with into its exit code. Spring Boot asks the
 * {@code ExitCodeExceptionMapper} beans in registration order, keeps the first code that is not 0
 * and reads no {@code @Order}. So a second mapper would decide by the alphabet of the class names,
 * and a {@code take} that parked an escalation ended with 1 instead of 10.
 *
 * <p>This scan of every module's {@code src/main}, with comments stripped, finds {@code implements
 * ExitCodeExceptionMapper} in {@code RunExitCodeMapper.java} alone. It asserts that the scan
 * reached that file, so a move or a rename cannot leave the gate passing over nothing.
 *
 * <p>FR19, UX5 of model-task-run-aggregate.
 */
class ExitCodeMapperOwnerSpec extends Specification {

    private static final String OWNER =
    'application/src/main/java/com/github/oinsio/gnomish/app/RunExitCodeMapper.java'

    /** An implements clause that names Boot's mapper, among other interfaces or alone. */
    private static final String IMPLEMENTS_MAPPER = /\bimplements\b[^{;]*\bExitCodeExceptionMapper\b/

    def "D21: RunExitCodeMapper is the only implementor of ExitCodeExceptionMapper in production code"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, the owner among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.any { RepoSourceTree.relative(it) == OWNER }

        when:
        def implementors = sources.findAll {
            RepoSourceTree.code(it) =~ IMPLEMENTS_MAPPER
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        implementors == [OWNER]
    }
}
