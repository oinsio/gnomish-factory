package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.CarrierAccessors
import com.github.oinsio.gnomish.testsupport.CarrierArguments
import com.github.oinsio.gnomish.testsupport.CarrierConstructors
import com.github.oinsio.gnomish.testsupport.CarrierSinkScan
import com.github.oinsio.gnomish.testsupport.JavaCallSites
import com.github.oinsio.gnomish.testsupport.LogCallSites
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import java.lang.reflect.Modifier
import spock.lang.Shared
import spock.lang.Specification

/**
 * Rule (c) of the untrusted-text gate (FR7, design D2 of type-untrusted-text): a sink never takes
 * an untrusted-text carrier as a direct argument — the value passes an exit first, so the intent
 * is visible where the text is written rather than three calls away.
 *
 * <p>Four sink kinds, each a place text leaves the factory for a reader who cannot defend
 * themselves: an SLF4J call (a log record other people read as evidence), a {@code Throwable}
 * constructor (a message that will be logged, stored and echoed), {@code ConsoleIO.print*} (an
 * operator's terminal), and the text-carrying {@code Tracker} writes — {@code park}, {@code
 * finish}, {@code declineFinished}, {@code acknowledgeDecision}, {@code postNote}.
 * {@code heartbeat}'s payload is a machine document, not prose, and is deliberately outside the
 * list.
 *
 * <p>The {@code AbortRecord} constructor left that list at task 6.3, when its {@code cause} became
 * an {@link com.github.oinsio.gnomish.untrustedtext.UntrustedText}. It is no longer a sink but a
 * port type, and the carrier at its call is the correct form rather than the violation — the same
 * reasoning {@link com.github.oinsio.gnomish.testsupport.CarrierConstructors} applies to a
 * throwable that declares its detail as untrusted text. Where the marker's text actually leaves
 * for a reader is the adapter that publishes it, and that is
 * {@link TrackerPublicationOwnerSpec}'s question (FR8, design D7).
 *
 * <p>A source scan rather than an ArchUnit rule, in the retired accessor gate's shape, because
 * ArchUnit sees call targets and parameter types but never the static type of an argument
 * expression. What it keys on has changed though, and that is the point of the migration: the
 * retired gate matched a hand-kept list of accessor <em>names</em>, which had to be edited in the
 * change that introduced the next untrusted accessor. This one asks the bytecode which accessors
 * yield a carrier ({@link CarrierAccessors}), so a family typed in a later task joins the scan by
 * itself. Until a family is typed its accessors are plain strings and this rule cannot see them —
 * which is why the accessor-name gate stayed alive, narrowed family by family, until its last name
 * landed (task 2.5). It was not deleted with that name: what it could see and no type rule can is
 * text the factory never wrapped, so task 7.4 retargeted it at the point of capture as
 * {@link RawCaptureGateSpec} (FR11, design D12).
 *
 * <p>Lives in {@code :bootstrap}: it is a whole-tree source gate, and this is the module whose
 * {@code test} task wires {@code repoRoot}.
 */
class UntrustedTextSinkGateSpec extends Specification {

    /**
     * Production throwables {@link CarrierSinkScan#THROWABLE} cannot match, each listed with the reason its
     * construction is not a text sink at all. Empty since {@code ExecutorFailure}, its one entry,
     * was deleted (task 7.4 of define-executor-contract: the agent round reports its failure as a
     * result). A throwable that carries text must wear one of the three suffixes, or be named in
     * the pattern's own arm as the run-ending refusals of add-subscription-limit-gate are, instead
     * of joining this list, which is what the feature below enforces.
     */
    private static final Set<String> TEXTLESS_THROWABLES = [] as Set

    @Shared
    JavaClasses productionClasses = new ClassFileImporter()
    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
    .importPackages('com.github.oinsio.gnomish')

    @Shared
    Set<String> carrierAccessors = CarrierAccessors.namesIn(productionClasses)

    /**
     * The same accessors as owner-qualified pairs, which is how the scan reaches the names the
     * bare-name rule must stay silent about — {@code stderr}, {@code stdout} and {@code output}
     * among them, i.e. the whole git/docker/in-box capture vocabulary (design D2; the silence
     * itself is pinned below).
     */
    @Shared
    Set<String> qualifiedAccessors = CarrierAccessors.qualifiedNamesIn(productionClasses)

    /**
     * Throwables whose constructor declares the detail as untrusted text (design D5): there the
     * parameter type is the exit contract, so the carrier at the call is the correct form rather
     * than the violation — see {@link CarrierConstructors}.
     */
    @Shared
    Set<String> carrierThrowables = CarrierConstructors.throwableTypeNamesIn(productionClasses)

    // FR7: a carrier handed straight to a sink is the laundering the type exists to make visible.
    // Scenario: core/untrusted-text / A carrier passed straight to a logger fails the gate
    def "FR7: rule (c): no sink takes a carrier without an exit"() {
        given: 'every production source, with its comments removed'
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan really reached the source tree'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        and: 'and the log calls inside it — a floor on files alone would pass on an empty call set'
        LogCallSites.productionCalls().size() >= LogCallSites.KNOWN_LOG_CALLS

        and: 'and delimited every one of them — a site the parser drops is a site nobody judges'
        LogCallSites.unparsedProductionCalls() == []

        and: 'and the qualified vocabulary really reaches the names the bare-name rule cannot'
        qualifiedAccessors.containsAll([
            'GitCommandResult.stderr',
            'GitCommandResult.stdout',
            'DockerResult.stderr',
            'DockerResult.stdout',
            'Outcome.output',
        ])

        and: 'and the bare-name vocabulary is not empty — the arm the qualified pairs cannot reach'
        carrierAccessors.containsAll([
            'sessionId',
            'stateJson',
            'taskJson'
        ])

        and: 'and reached every other sink shape too'
        CarrierSinkScan.SINKS.every { shape, floor ->
            JavaCallSites.productionCallsOf(shape).size() >= floor
        }

        when: 'each source is scanned for a carrier passed to a sink as itself'
        def offenders = sources.collectMany { file ->
            violations(
            RepoSourceTree.code(file),
            RepoSourceTree.relative(file),
            carrierAccessors,
            carrierThrowables,
            qualifiedAccessors)
        }

        then: 'the gate names every offending site'
        offenders == []
    }

    // D2: the detector is the gate — a green scan over a tree with no carriers in it yet would
    //     look identical to a green scan by a detector that cannot see one.
    // Scenario: core/untrusted-text / A carrier passed straight to a logger fails the gate
    def "FR7: a seeded carrier at a #sink is detected"() {
        expect: 'the site is named — the carrier arrives as an accessor result or as a local'
        violations("UntrustedText detail = capture();\n${code}", 'Seeded.java', ['stderr'] as Set) ==
        ['Seeded.java:2']

        where:
        sink | code
        'log call' | 'log.warn("stage command failed: {}", result.stderr());'
        'throwable constructor' | 'throw new GitPersistFailedException(result.stderr());'
        'run-ending refusal constructor' | 'throw new ProviderHoldRefusal(result.stderr());'
        'console print' | 'console.print(detail);'
        'console machine print' | 'console.printMachine(detail);'
        'tracker park' | 'tracker.park(ref, reason, detail);'
        'tracker finish' | 'tracker.finish(ref, detail);'
        'tracker declineFinished' | 'tracker.declineFinished(ref, detail);'
        'tracker acknowledgeDecision' | 'tracker.acknowledgeDecision(ref, detail);'
        'tracker postNote' | 'tracker.postNote(ref, detail);'
        'mint' | 'log.warn("malformed: {}", UntrustedText.container(e.getOriginalMessage()));'
    }

    // D5: the exemption arm, both halves. It is the one place the scan is told to stay silent, so
    //     an exemption that swallowed every construction would look identical to a clean tree
    //     unless the flagged half is asserted beside the silent one.
    def "FR7: only a throwable declaring a carrier detail is exempt"() {
        given: 'a construction handed a carrier as itself'
        def seeded = 'UntrustedText detail = capture();\nthrow new GitPersistFailedException(result.stderr());'

        expect: 'the declared-detail form is the exit contract, so the carrier at the call is correct'
        violations(seeded, 'Typed.java', ['stderr'] as Set, ['GitPersistFailedException'] as Set) == []

        and: 'and a throwable that still takes a String detail is named exactly as before'
        violations(seeded, 'Legacy.java', ['stderr'] as Set, ['SomeOtherException'] as Set) ==
        ['Legacy.java:2']
    }

    // D2, M1: the two shapes the retired gate learned to see — carried over so no detector shape
    //     is lost when it goes. The fluent builder carries its arguments past the level call.
    def "FR7: a seeded carrier in the fluent form is detected: #call"() {
        expect:
        violations("UntrustedText held = capture();\n${call}", 'SeededFluent.java', ['stderr', 'stdout'] as Set).size() == 1

        where:
        call << [
            'log.atLevel(levelOf(v)).log("swept {}: {}", v, result.stderr());',
            'log.atWarn().setMessage("boom").addArgument(result.stdout()).log();',
            'log.atWarn().setMessage("boom").addArgument(held).log();'
        ]
    }

    // D2: and the forms that are correct — an exit at the argument, an exit further out, and the
    //     concatenation design D1 makes safe. A gate that flagged these would be uninstalled.
    def "FR7: the exit form is not flagged: #call"() {
        expect:
        violations("UntrustedText held = capture();\n${call}", 'Correct.java', ['stderr', 'stdout'] as Set) == []

        where:
        call << [
            'log.warn("push failed: {}", result.stderr().forLog());',
            'log.warn("push failed: {}", result.stderr().excerpt(CAP));',
            'log.debug("event {}", String.valueOf(started.sessionId()));',
            'log.atLevel(levelOf(v)).log("swept {}: {}", v, result.stderr().forLog());',
            'throw new GitPersistFailedException("could not persist: " + result.stderr());',
            'console.print(held.forConsole());',
            'tracker.park(ref, reason, held.forComment());',
            'tracker.postNote(ref, "aborted: " + held);'
        ]
    }

    // D2, G1: the ambiguity rule alone left rule (c) silent over `stderr`/`stdout`/`output` — the
    //     entire git/docker/in-box capture vocabulary, i.e. the families the rule was written for.
    //     Where the receiver was declared in the same source, the owner decides what the bare name
    //     could not, so the seeded call below is named although its accessor is ambiguous.
    def "FR7: an ambiguous accessor on a declared carrier receiver is detected: #sink"() {
        expect:
        violations(
                "GitCommandResult result = runner.run(dir, \"commit\");\n${code}",
                'Declared.java',
                [] as Set,
                [] as Set,
                [
                    'GitCommandResult.stderr',
                    'GitCommandResult.stdout'
                ] as Set) == ['Declared.java:2']

        where:
        sink | code
        'log call' | 'log.warn("stage command failed: {}", result.stderr());'
        'console print' | 'console.print(result.stdout());'
        'tracker postNote' | 'tracker.postNote(ref, result.stderr());'
    }

    // D2: and the other half of the same evidence — the owner that answers to the ambiguous name
    //     with a plain String is now decided too, rather than merely un-scanned. A rule that
    //     flagged this would fail the build on a suppressor's own prose.
    def "FR7: the same accessor on a declared String receiver is not flagged"() {
        expect:
        violations(
                "DrainReport report = drain.await();\nlog.info(\"drain finished: {}\", report.summary());",
                'StringOwner.java',
                [] as Set,
                [] as Set,
                ['StatusReport.summary'] as Set) == []
    }

    // D2: a name declared twice under two types in one source is no evidence either — the scan
    //     reads no scopes, so it must not pick one of the two declarations and act on it.
    def "FR7: a receiver name declared under two types decides nothing"() {
        expect:
        violations(
                'GitCommandResult result = runner.run(dir, "commit");\n'
                + 'DrainReport result = drain.await();\n'
                + 'log.info("finished: {}", result.stderr());',
                'TwoDeclarations.java',
                [] as Set,
                [] as Set,
                ['GitCommandResult.stderr'] as Set) == []
    }

    // D2: what the scan cannot decide, pinned so it cannot quietly grow. A name both a carrier
    //     and a plain String answer to is no evidence either way, so it is out of the scan — and
    //     it re-enters by itself when the family wearing the String twin is typed.
    def "FR7: the names the scan must stay silent about are exactly these"() {
        // Each name is a carrier on one owner and a plain String on another, so the scan can
        // conclude nothing from the name alone. `stderr`/`stdout` because `:gitobjects`' own exec
        // result is still a String; the other six because a wire DTO, a check-configuration
        // failure or a serve report answers to the same name with a plain String — the JSON
        // records behind `EscalationReportDto`/`EscalationDto`, the `reason()` of the http and
        // files-exist check errors, `TrackedTask.summary()`, `DrainReport.summary()`. Task 5.0
        // typed the three ports cut A rendered across (`ExecutionResult`, `EscalationReport`,
        // `PollStatus`), which is why none of the six names its own carrier owner here any more.
        // Task 5.1 added the tracker family's `title`, `body` and `humanText` — carriers on the
        // snapshot, the context and the parsed marker, plain Strings on the wire DTOs they are
        // written into and on an HTTP response's own body. Task 5.2 added the manifest family's
        // `label`, the two `Activity` names `prompt` and `currentTool`, `staleStage`, and
        // `render` — a carrier on `ConfigError` since D10, a plain renderer on the briefing, the
        // status renderer, the repair log and the batch summary.
        // Task 5.3 added the branch-document family's `cause` — a carrier on every outcome and
        // report that names a failure, a plain String on the `task.json` / `status.json` wire
        // records those are written into.
        // Task 6.1 added `report` and `value`: `report` is a carrier on `BranchLocation.Refused`
        // (the two base-ref refusal arms carry a `BaseRefusal` since fix-torn-pair-read) and a plain String on the serve/branch reports that name no capture, and `value` is
        // a carrier on `BaseDesignator.Single` and a plain String on the port's own
        // `Designator.Single`, on `InstanceId` and on every other identity that answers to it —
        // which is exactly D11's "make it parsed, do not type it" boundary seen from the scan's
        // side. `cause` stayed listed for one more reason until 6.3 and now has one fewer: the
        // `AbortRecord` twin became a carrier there.
        // `name` joined when `AgentProgressEvent.ToolStarted.name` became the agent carrier it is
        // minted as at the stream: every other `name()` in the build — a stage, a branch, a check,
        // an enum constant — is a parsed identity that stays a String by D11, so the bare name
        // decides nothing on its own.
        // `prompt` left with FR6 of make-run-headless: its only carrier, `Activity.AwaitingInput`,
        // was deleted with the console's input side, so no carrier answers to it any more.
        // `currentTool` left with it in task 3.7: `Activity` and its JSON twin `ActivityDto` were
        // deleted together, so the name has neither a carrier nor a String twin left.
        // Task 3.1 of define-executor-contract added `content`, `location`, `message` and `tool`:
        // carriers on the executor contract's result-channel types (`ReadResult.Malformed`,
        // `Denial`, `SarifResult`, `SarifRun`), plain Strings on the factory's own findings, git
        // results and SARIF-free records until the adapters route their reads through the owner.
        // Each re-enters the scan by itself once its last String twin is typed.
        // Task 4.2 of define-executor-contract added `bound`: a carrier on `EscalationReport` and
        // `Stop.BudgetExhausted` (the executor's own words), a plain String on their wire DTOs.
        // Task 4.4 of define-executor-contract moved the mismatch's text onto `MismatchCause`:
        // `staleStage` left (no carrier answers to it, only the wire DTOs' String), and `stage`,
        // `executor`, `recorded` and `current` joined — carriers on the two causes, plain Strings
        // on the `task.json` / `status.json` records and on every stage or executor name elsewhere.
        // Task 4.5 of migrate-verify-to-executor-contract added `resumedKey`: a carrier on
        // `CheckOutcome` and `RoundOutcomeLine` (the prefix of a pending key a resume read from the
        // round's pending record, branch-document text), a plain String on `RoundOutcomeLineDto`,
        // the ledger's wire record it is written into raw by the `@UntrustedExit` mapper — the
        // carrier/wire-DTO twin `bound` and `cause` already are, and like them it stays decided
        // wherever the receiver's type is declared.
        // Task 4.0d of migrate-verify-to-executor-contract (design D23) added `runUrl`: a carrier on
        // `SarifRun` (the platform run's URL a verdict answer carries, the executor's text), a
        // plain String on `Verdict.Pass`, `VerdictAnswer.Sarif`, `PollStatus.Pass` and the
        // `state.json` / `status --json` / usage-report DTOs (`StateCheckDto`, `status/json/CheckDto`,
        // `usage/json/CheckDto`) — the carrier/String twin `details` and `resumedKey` already are,
        // and like them it stays decided wherever the receiver's type is declared.
        // Task 6.3 of extract-agent-round-runner (design D11) added `pendingKey`: a carrier on
        // `EngineEvent.ExecutionFinished`, `PendingRun` and `RoundOutcomeLine` (the prefix of the key a
        // pending transform round's start returned, the executor's text), a plain String on
        // `RoundOutcomeLineDto`, and a `PendingKey` on the pending record — the twin `resumedKey` is.
        // Task 3.4 of harden-verification-integrity (UX4, D7) added `instance`: a carrier on
        // `SweepStamp` (the instance label read back from a Docker object, subprocess text), a plain
        // String on the ledger's `SweepActionLineDto` it is written into raw by the `@UntrustedExit`
        // mapper, and on the instance identities that answer to it — the carrier/wire-DTO twin
        // `resumedKey` is.
        // Task 4.2f of harden-verification-integrity (D24) added `why`: a carrier on the touchpoint
        // fetch's `OriginObservation.Unobserved` and `BranchLocation.OriginRead.Unobserved` (git's
        // words for an origin it could not observe), and a bare name elsewhere.
        // Task 4.4a of add-decision-arbiter (D12) added `chosen` and `rationale`: carriers on
        // `Answer.Select`, `ConsultOutcome.Decided` and `RecordedConsult.Decided` (the consult's own
        // words), plain Strings on `StateConsultDto.Decided`, the `state.json` wire record the
        // recorded consult is written into — the carrier/wire-DTO twin `cause` and `bound` are.
        // Task 3.2 of add-subscription-limit-gate (design D1) added `detail`: a carrier on
        // `RoundStatus.ProviderHold` (what the provider's rate-limit signal said, read from the
        // stream by the dialect — the agent's text), a plain String on the factory's own composed
        // facts that answer to the same name — `EgressRefusal.detail()`, `DoctorVerdict`, the
        // conformance kit's `WireBreach` and `CaseVerdict.Failed` — none of which holds a capture.
        // What this list no longer means is "rule (c) is silent here": since the qualified
        // vocabulary landed, a name on it is still decided wherever the receiver's type is
        // declared in the same source (`CarrierAccessors.qualifiedNamesIn`, the three features
        // above). The list is what is left when the source says nothing about the receiver — a
        // `var`, a chained call — and there the bare name really is no evidence either way.
        expect:
        CarrierAccessors.ambiguousNamesIn(productionClasses).sort() == [
            'body',
            'bound',
            'cause',
            'chosen',
            'content',
            'current',
            'detail',
            'details',
            'executor',
            'humanText',
            'instance',
            'label',
            'location',
            'message',
            'model',
            'name',
            'note',
            'pendingKey',
            'question',
            'rationale',
            'reason',
            'recorded',
            'render',
            'report',
            'result',
            'resumedKey',
            'runUrl',
            'stage',
            'stderr',
            'stdout',
            'summary',
            'title',
            'tool',
            'value',
            'why'
        ]
    }

    // D2: the derivation the whole scan rests on — asked of a subject that really has a carrier
    //     accessor, so an empty answer over a tree that has none yet cannot hide a broken one.
    def "FR7: the carrier accessors are derived from the return types"() {
        given: 'the seeded capture record, whose accessors are a carrier, a list of them, and an int'
        def seeded = new ClassFileImporter().importPackages('com.github.oinsio.gnomish.architecture.seeded')

        expect:
        CarrierAccessors.namesIn(seeded).containsAll(['stderr', 'options'])

        and:
        !CarrierAccessors.namesIn(seeded).contains('exitCode')
    }

    // D3: the mint list is the one part of the scan that is still a hand-kept set of names, so it
    //     is pinned against the leaf itself — a family added there without a line here would be a
    //     mint the sink gate cannot see, which is exactly the hole rule (c) exists to close.
    def "FR7: the scanned mints are exactly the leaf's own"() {
        given: 'every static factory of the carrier that takes text and returns one'
        def mints = UntrustedText.declaredMethods
                .findAll {
                    Modifier.isStatic(it.modifiers) && Modifier.isPublic(it.modifiers) &&
                    it.returnType == UntrustedText && it.parameterTypes == [String] as Class[]
                }
                .collect { "UntrustedText.${it.name}" as String }
                .toSorted()

        expect: 'the leaf really has mints, so an empty answer cannot pass this'
        mints.size() >= 7

        and: 'and the scan knows every one of them'
        CarrierArguments.MINTS.toSorted() == mints
    }

    // D2: the throwable sink is matched by a name suffix, which is evidence about a name rather
    //     than about a type — so a throwable named otherwise is a sink the scan cannot see, and no
    //     violation list would ever mention it. The tree is asked directly instead of trusted.
    def "FR7: the throwable pattern reaches every throwable the factory declares"() {
        given: 'every production throwable, by simple name'
        def throwables = productionClasses.findAll {
            it.isAssignableTo(Throwable)
        }*.simpleName

        expect: 'the tree really has throwables, so an empty answer cannot pass this'
        throwables.size() >= 40

        and: 'and a construction of each is matched, unless the type carries no text to launder'
        throwables.findAll {
            !CarrierSinkScan.THROWABLE.matcher("new ${it}(").find() && !TEXTLESS_THROWABLES.contains(it)
        }.toSorted() == []
    }

    /** Rule (c) on one already comment-stripped source: {@link CarrierSinkScan#violations}. */
    private static List<String> violations(
            String code,
            String path,
            Set<String> accessors,
            Set<String> typedThrowables = [] as Set,
            Set<String> qualified = [] as Set) {
        CarrierSinkScan.violations(code, path, accessors, typedThrowables, qualified)
    }
}
