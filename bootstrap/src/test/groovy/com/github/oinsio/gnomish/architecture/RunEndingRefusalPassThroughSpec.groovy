package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D3 of add-subscription-limit-gate, the run-ending refusal pass-through row: a refusal that ends
 * the run leaves the engine, the check bindings and the stage executors by one supertype,
 * {@code RunEndingRefusal}, rethrown before any catch-all classifies it. A catch-all that let it fall
 * into its {@code catch (RuntimeException} would turn the run's refusal into a round's or a check's
 * infrastructure failure: the round recorded, its attempt burned, the run never told. So every such
 * catch-all in the scanned layer is preceded by the supertype's rethrow, or is listed here with the
 * reason no refusal can reach it; and no production file names a concrete refusal in a {@code catch}
 * or an {@code instanceof} — the pass-through spells the supertype, the classifier alone the concrete
 * type ({@code OperatorPreconditionOwnerSpec} keeps that one).
 *
 * <p>FR4 of add-subscription-limit-gate.
 */
class RunEndingRefusalPassThroughSpec extends Specification {

    private static final String ENGINE = 'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/'

    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'

    /** The members the derived scope must reach, so a rename cannot leave the gate scanning nothing. */
    private static final List<String> REACHED = [
        ENGINE + 'RoundExecution.java',
        ENGINE + 'VerifyOrchestrator.java',
        ENGINE + 'DecisionTransition.java',
        AGENT + 'runner/AgentCheckBinding.java',
        AGENT + 'program/ProgramCheckBinding.java',
        AGENT + 'program/ProgramStageExecutor.java',
        AGENT + 'ResumeVerificationStageExecutor.java',
        'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/SnapshottingStageExecutor.java',
    ]

    /**
     * The catch-alls no run-ending refusal can reach, by file and the first statement of the catch
     * body, each with its reason. Every entry must still match a catch-all.
     */
    private static final Map<String, Map<String, String>> EXEMPT = [
        (ENGINE + 'AttemptJournal.java'): [
            'log.error(OperatorEvent.ATTEMPT_PERSIST_FAILED.head()':
            'the round\'s persistence write, after the round ran: it opens no box and runs no executor'],
        (ENGINE + 'DecisionTransition.java'): [
            'RoundFailures.decisionRecordFailed(key, ex);':
            'the decision append, a branch write after the consult answered: no box, no executor'],
        (ENGINE + 'Events.java'): [
            'log.warn(OperatorEvent.ENGINE_EVENT_LISTENER_THREW.head()':
            'an observability listener, whose failure never reaches the run\'s control flow (FR12 of add-stage-engine)'],
        (ENGINE + 'FailedRoundGate.java'): [
            'RoundFailures.diskProbeUnread(outcome.key(), unread);':
            'the disk probe\'s read; the gate raises its refusal after the try, outside the catch-all'],
        (AGENT + 'runner/AgentCheckBinding.java'): [
            'environment.dispose();':
            'the law sealed into a host environment: no box is created and no executor runs'],
    ]

    private static final Pattern CATCH_ALL = ~/catch\s*\(\s*RuntimeException\s+\w+\s*\)\s*\{\s*([^;]*;)/

    private static final Pattern REFUSAL_ARM_BEFORE =
    ~/catch\s*\(\s*RunEndingRefusal\s+(\w+)\s*\)\s*\{\s*throw\s+\1\s*;\s*\}\s*$/

    private static final Pattern STAGE_EXECUTOR = ~/\bimplements\b[^{]*\bStageExecutor\b/

    /** The concrete refusals: the runtime-disk condition's, and the provider hold's (task 4.2). */
    private static final String CONCRETE = '(?:RuntimeDiskRefusedException|ProviderHoldRefusal)'

    private static final Pattern CONCRETE_PASS_THROUGH = Pattern.compile(
    'catch\\s*\\([^)]*\\b' + CONCRETE + '\\b|\\|\\s*' + CONCRETE + '\\b|\\binstanceof\\s+' + CONCRETE + '\\b')

    /** The engine, every check binding, every stage executor: the layer the refusal crosses. */
    private static Map<String, String> scope() {
        RepoSourceTree.productionSources().findAll { file ->
            def path = RepoSourceTree.relative(file)
            path.endsWith('.java') && (path.startsWith(ENGINE) || path.endsWith('CheckBinding.java')
                    || STAGE_EXECUTOR.matcher(RepoSourceTree.code(file)).find())
        }.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    // FR4, D3: the scope is derived, so it is asserted to reach the layer before it is trusted
    def "the scan reaches the engine, the check bindings and the stage executors"() {
        when:
        def scanned = scope()

        then:
        scanned.keySet().count { it.startsWith(ENGINE) } > 50
        scanned.keySet().containsAll(REACHED)
        scanned.keySet().containsAll(EXEMPT.keySet())
    }

    // FR4, D3: every catch-all of the layer rethrows the supertype first, or is listed with its reason
    def "every catch (RuntimeException of the layer is preceded by the RunEndingRefusal rethrow, or is listed"() {
        given:
        def unguarded = []
        def exemptReached = [] as Set

        when:
        scope().each { path, code ->
            unguardedCatchAlls(code).each { body ->
                def exempt = EXEMPT[path]?.keySet()?.find {
                    body.startsWith(it)
                }
                if (exempt != null) {
                    exemptReached << path + ' :: ' + exempt
                } else {
                    unguarded << path + ' :: ' + body
                }
            }
        }

        then: 'no unlisted catch-all classifies a run-ending refusal'
        unguarded == []

        and: 'every exemption still names a catch-all, so the list cannot go stale'
        exemptReached == EXEMPT.collectMany { path, entries ->
            entries.keySet().collect {
                path + ' :: ' + it
            }
        } as Set
    }

    // FR4, D3: the pass-through names the supertype; only the classifier names the concrete refusal
    def "no production file passes a concrete refusal through by its own type"() {
        when:
        def concrete = RepoSourceTree.productionSources().findAll {
            CONCRETE_PASS_THROUGH.matcher(RepoSourceTree.code(it)).find()
        }.collect { RepoSourceTree.relative(it) }

        then:
        concrete == []
    }

    // The detectors are the gate: a guarded catch-all is not reported, a bare one is; a concrete name is
    def "the detector: #shape"() {
        expect:
        unguardedCatchAlls(code).size() == unguarded
        CONCRETE_PASS_THROUGH.matcher(code).find() == concrete

        where:
        shape | code || unguarded | concrete
        'a guarded catch-all' | '} catch (RunEndingRefusal refused) {\n throw refused;\n } catch (RuntimeException e) {\n x();' || 0 | false
        'a bare catch-all' | 'try { a(); } catch (RuntimeException e) { x(); }' || 1 | false
        'a rethrow of another name' | '} catch (RunEndingRefusal r) { throw other; } catch (RuntimeException e) { x(); }' || 1 | false
        'a concrete catch' | '} catch (RuntimeDiskRefusedException r) { throw r; }' || 0 | true
        'a concrete multi-catch' | '} catch (UsageException\n | RuntimeDiskRefusedException e) {' || 0 | true
        'a concrete instanceof' | 'return e instanceof RuntimeDiskRefusedException r ? r : e;' || 0 | true
        'a classifier arm' | 'case RuntimeDiskRefusedException ignored -> 8;' || 0 | false
        'a concrete hold catch' | '} catch (ProviderHoldRefusal r) { throw r; }' || 0 | true
        'a concrete hold instanceof' | 'return e instanceof ProviderHoldRefusal r ? r : e;' || 0 | true
        'a hold classifier arm' | 'case ProviderHoldRefusal held -> 17;' || 0 | false
    }

    /** The first statement of every catch-all body not preceded by the supertype's rethrow. */
    private static List<String> unguardedCatchAlls(String code) {
        def matcher = CATCH_ALL.matcher(code)
        def found = []
        while (matcher.find()) {
            if (!REFUSAL_ARM_BEFORE.matcher(code.substring(0, matcher.start())).find()) {
                found << matcher.group(1).replaceAll(/\s+/, ' ').trim()
            }
        }
        found
    }
}
