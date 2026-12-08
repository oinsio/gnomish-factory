package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Shared
import spock.lang.Specification

/**
 * FR12 of add-decision-arbiter, design D14 (the {@code InfrastructureRetry} row of the single-owner
 * table): one component issues an executor request again. A whole-tree text scan, comments
 * stripped, over every production source:
 *
 * <ul>
 *   <li>the files that send a {@code start} to an executor are exactly an allowlist — the consult,
 *       the conformance kit, the two decorators that wrap one bound executor and forward its {@code
 *       start} once, and the one choice of a contract operation a check round and a stage round both
 *       make; each is asserted reached, so a moved or a new sender fails the build rather than
 *       widening it;
 *   <li>{@code IssuedRequest}'s {@code issue()} is called only by the owner, so no consumer issues
 *       a request in a loop of its own.
 * </ul>
 *
 * <p>"Sends a {@code start} to an executor" is read from the text: a {@code .start(} in a file that
 * names the contract's {@code Executor} type by import, or a {@code .executor().start(} anywhere —
 * the shape of a bound check or consult. A sender that reaches an executor through neither would
 * escape the scan; the allowlist being reached is what keeps the shapes current.
 */
class ExecutorReissueOwnerSpec extends Specification {

    private static final String APP = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/'
    private static final String PROGRAM = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program/'
    private static final String OWNER = APP + 'InfrastructureRetry.java'
    private static final String CONSULT = APP + 'ConsultRound.java'
    private static final String KIT = APP + 'conformance/ConformanceKit.java'
    private static final String GUARDED = PROGRAM + 'GuardedExecutor.java'
    private static final String TURN_RUN = PROGRAM + 'PendingTurnRun.java'
    private static final String PIN_CHECKED = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/PinCheckedExecutor.java'

    private static final String EXECUTOR_IMPORT = 'import com.github.oinsio.gnomish.executorcontract.Executor;'
    private static final Pattern START = ~/\.start\(/
    private static final Pattern BOUND_START = ~/\.executor\(\)\s*\.start\(/
    private static final Pattern ISSUE = ~/\.issue\(\)/

    @Shared
    List<File> sources = RepoSourceTree.productionSources()

    def "the scan reached the tree and every allowlisted file"() {
        expect:
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collect { RepoSourceTree.relative(it) }
        .containsAll([
            OWNER,
            CONSULT,
            KIT,
            GUARDED,
            TURN_RUN,
            PIN_CHECKED
        ])
    }

    // Scenario: executor/infrastructure-retry / No second retry loop exists
    def "FR12: the files that send a start to an executor are exactly the allowlist, and only the owner issues a request again"() {
        when:
        def senders = sources.findAll {
            def code = RepoSourceTree.code(it)
            BOUND_START.matcher(code).find() || (code.contains(EXECUTOR_IMPORT) && START.matcher(code).find())
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()
        def issuers = sources.findAll {
            ISSUE.matcher(RepoSourceTree.code(it)).find()
        }
        .collect { RepoSourceTree.relative(it) }

        then:
        senders == [
            CONSULT,
            KIT,
            GUARDED,
            TURN_RUN,
            PIN_CHECKED
        ].sort()
        issuers == [OWNER]
    }
}
