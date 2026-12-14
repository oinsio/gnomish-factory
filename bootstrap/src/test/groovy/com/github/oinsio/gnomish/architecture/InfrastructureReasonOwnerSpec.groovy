package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D13 of add-decision-arbiter, the {@code InfrastructureReason} row: the component that
 * observes an infrastructure failure names its reason, so no {@code failed/infrastructure} result is
 * built with its free-text cause as the only signal. The agent module's producers are held by the
 * compiler (the reason is a required parameter of {@code ProgramFailures.infrastructure} and {@code
 * .discarded}); every other production file that spells the contract's {@code
 * FailureClass.INFRASTRUCTURE} is in the allowlist below, asserted reached, and names a reason.
 * The stated exceptions build no factory failure: the record's own constructor check, which
 * accepts a result read from an executor's file with no reason, and the ledger's token words. And
 * {@code environment}, the one reason anything acts on (D14), is spelled only where D13's table
 * places it: the guard probe's owner, the split of an unavailable check environment, and the
 * read that drops it from an executor's own file — and in the one component that acts on it, the
 * retry owner of D14.
 *
 * <p>FR11 of add-decision-arbiter.
 */
class InfrastructureReasonOwnerSpec extends Specification {

    /** The producers of a {@code failed/infrastructure} result outside the funnel, each naming its reason. */
    private static final List<String> PRODUCERS = [
        'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/JudgeCriteriaPreflight.java',
        'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/command/CommandRoundReport.java',
        'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program/ProgramFailures.java',
        'adapters/scm/src/main/java/com/github/oinsio/gnomish/adapter/scm/actions/GithubActionsResults.java',
        'adapters/scm/src/main/java/com/github/oinsio/gnomish/adapter/scm/status/ScmStatusResults.java',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/DiffScopeExecutor.java',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/FilesExistExecutor.java',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/PinCheck.java',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/ShellExecutor.java',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/http/HttpResults.java',
        // D21 of fix-egress-denial-channel: a try that threw after its environment was bound answers no-result.
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/BoundTry.java',
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/VerdictInput.java',
        // The reading composes a no-result of its own for a document it cannot read.
        'executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract/ResultReading.java',
    ]

    /** Spell the class and build no factory failure, with the reason each is exempt. */
    private static final Map<String, String> EXCEPTIONS = [
        'executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract/ExecutorResult.java':
        'the record\'s constructor check; a result read from an executor\'s own file may carry no reason',
        'application/src/main/java/com/github/oinsio/gnomish/status/RoundOutcomeWords.java':
        'renders the class\'s wire token for the ledger; builds no result',
    ]

    /** Where {@code InfrastructureReason.ENVIRONMENT} may be spelled (D13's table). */
    private static final List<String> ENVIRONMENT_NAMERS = [
        'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program/GuardedExecutor.java',
        'application/src/main/java/com/github/oinsio/gnomish/app/port/check/CheckEnvironmentUnavailableException.java',
        'executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract/ResultReading.java',
        // D14: the one reader that acts on the reason — it issues the request again
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/InfrastructureRetry.java',
    ]

    private static final Pattern INFRASTRUCTURE = ~/(?<![\w.])FailureClass\.INFRASTRUCTURE\b/

    private static final Pattern NAMES_A_REASON = ~/\bInfrastructureReason(\.[A-Z_]+\b|\s+\w+\s*[,)])/

    private static final Pattern ENVIRONMENT = ~/\bInfrastructureReason\.ENVIRONMENT\b/

    def "the production files that spell the contract's failed/infrastructure are the allowlist, each reached"() {
        given:
        def sources = RepoSourceTree.productionSources { it.endsWith('.java') }

        expect: 'the scan reached the build'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        when:
        def spelling = sources.findAll {
            spellsContractInfrastructure(RepoSourceTree.code(it))
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then: 'a new producer joins the list with its reason, and a moved one fails instead of widening it'
        spelling == (PRODUCERS + EXCEPTIONS.keySet()).sort()
    }

    // A constant named, or a reason taken as a parameter and passed on (the funnel's required one)
    def "every producer in the allowlist names a reason: #producer"() {
        expect:
        NAMES_A_REASON.matcher(RepoSourceTree.code(RepoSourceTree.repoRoot().resolve(producer).toFile())).find()

        where:
        producer << PRODUCERS
    }

    def "environment is spelled only in the files D13's table names, each reached"() {
        when:
        def naming = RepoSourceTree.productionSources { it.endsWith('.java') }
        .findAll { ENVIRONMENT.matcher(RepoSourceTree.code(it)).find() }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        naming == ENVIRONMENT_NAMERS.sort()
    }

    // The detector is the gate: the contract's class is found, the engine's twin and a comment are not
    def "the detector: #shape"() {
        expect:
        spellsContractInfrastructure(RepoSourceTree.codeOnly(code)) == detected

        where:
        shape | code || detected
        'the contract class' | 'import com.github.oinsio.gnomish.executorcontract.FailureClass;\nx(FailureClass.INFRASTRUCTURE);' || true
        'inside the contract module' | 'package com.github.oinsio.gnomish.executorcontract;\nx(FailureClass.INFRASTRUCTURE);' || true
        'the engine\'s twin' | 'import com.github.oinsio.gnomish.executorcontract.FailureClass;\nx(ExecutionResult.FailureClass.INFRASTRUCTURE);' || false
        'a file of the engine' | 'import com.github.oinsio.gnomish.domain.engine.ExecutionResult.FailureClass;\nx(FailureClass.INFRASTRUCTURE);' || false
        'a comment' | 'import com.github.oinsio.gnomish.executorcontract.FailureClass;\n// FailureClass.INFRASTRUCTURE' || false
    }

    private static boolean spellsContractInfrastructure(String code) {
        boolean contract = code.contains('import com.github.oinsio.gnomish.executorcontract.FailureClass;') ||
                code.contains('package com.github.oinsio.gnomish.executorcontract;')
        contract && INFRASTRUCTURE.matcher(code).find()
    }
}
