package com.github.oinsio.gnomish.adapter.check

import static com.github.oinsio.gnomish.adapter.check.FilesExistRequests.results
import static com.github.oinsio.gnomish.adapter.check.FilesExistRequests.verdict

import com.github.oinsio.gnomish.app.port.git.AttemptChanges
import com.github.oinsio.gnomish.app.port.git.AttemptChangesSource
import com.github.oinsio.gnomish.app.port.git.AttemptRange
import com.github.oinsio.gnomish.app.port.git.ProtectedAttemptChanges
import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ChangedPath
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob
import com.github.oinsio.gnomish.domain.verification.ProtectedPathMatcher
import com.github.oinsio.gnomish.executorcontract.Bounds
import com.github.oinsio.gnomish.executorcontract.Capability
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Policy
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.RoleInputs
import com.github.oinsio.gnomish.executorcontract.SarifLevel
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Workspace
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR3, NFR-R2, NFR-O1, UX1, M1 of harden-verification-integrity (design D2 as amended 2026-12-04):
 * the {@code diff-scope} built-in judges the answer of the run's one attempt-changes source through
 * the law's matcher — one result per protected path, its level by the stage's {@code
 * allows-protected} and the change kind, the cap's result above a declared cap — and answers {@code
 * failed/infrastructure} for a run with no range or a range the source cannot read, never an empty
 * verdict. The same judgement on a real bare origin, end to end, is {@code DiffScopeFlowSpec}'s.
 */
class DiffScopeExecutorSpec extends Specification {

    static final AttemptRange RANGE = new AttemptRange(ObjectId.of('a' * 40), ObjectId.of('b' * 40))

    static ProtectedPathMatcher matcher(String... globs) {
        new ProtectedPathMatcher(globs.collect {
            (ProtectedGlob.parse(it) as ProtectedGlob.Parsed.Accepted).glob()
        })
    }

    static AttemptChangesSource listing(List<ChangedPath> paths, long lines = 0) { {
            -> new AttemptChanges.Listed(RANGE, paths, lines)
        } as AttemptChangesSource
    }

    static DiffScopeExecutor executor(AttemptChangesSource source, boolean allowsProtected = false) {
        new DiffScopeExecutor(new ProtectedAttemptChanges(source, matcher('src/test/**', 'gradlew')), allowsProtected)
    }

    def "FR3, UX1, NFR-O1: each protected change is one error naming the path, the glob and the change kind"() {
        given:
        def source = listing([
            new ChangedPath('src/main/Foo.java', ChangeKind.MODIFIED),
            new ChangedPath('src/test/FooSpec.groovy', ChangeKind.MODIFIED),
            new ChangedPath('gradlew', ChangeKind.ADDED),
        ])

        when:
        def result = executor(source).start(verdict([:]))

        then:
        result.status() == Status.COMPLETED
        results(result)*.level() == [
            SarifLevel.ERROR,
            SarifLevel.ERROR
        ]
        results(result)*.message()*.raw() == [
            'protected path changed: src/test/FooSpec.groovy (by src/test/**)',
            'protected path changed: gradlew (by gradlew)'
        ]
        results(result)*.uri()*.raw() == [
            'src/test/FooSpec.groovy',
            'gradlew'
        ]
        results(result)*.details()*.raw() == [
            'change: modified',
            'change: added'
        ]
        result.answer().get('sarif').get('runs').get(0).get('tool').get('driver').get('name').textValue() == 'diff-scope'
    }

    def "FR3: a stage allowing protected changes makes each a note, but a deletion stays an error"() {
        given:
        def source = listing([
            new ChangedPath('gradlew', ChangeKind.MODIFIED),
            new ChangedPath('src/test/A.groovy', ChangeKind.ADDED),
            new ChangedPath('src/test/B.groovy', ChangeKind.DELETED),
        ])

        expect:
        results(executor(source, true).start(verdict([:])))*.level() == [
            SarifLevel.NOTE,
            SarifLevel.NOTE,
            SarifLevel.ERROR
        ]
        results(executor(source, false).start(verdict([:])))*.level() == [SarifLevel.ERROR] * 3
    }

    def "FR3: no protected change and no cap answers no result"() {
        expect:
        results(executor(listing([
            new ChangedPath('README.md', ChangeKind.MODIFIED)
        ], 100_000)).start(verdict([:]))).isEmpty()
    }

    def "FR3: a changed line count of #lines against a cap of 10 #outcome"() {
        when:
        def result = executor(listing([], lines)).start(verdict(['max-changed-lines': 10]))

        then:
        results(result)*.message()*.raw() == messages
        results(result)*.level().every { it == SarifLevel.ERROR }

        where:
        lines | messages
        10 | []
        11 | [
            'the attempt changes 11 lines, above the cap of 10 (max-changed-lines)'
        ]
        outcome = messages ? 'fails naming the size and the cap' : 'passes at the cap'
    }

    def "FR3: #name answers failed/infrastructure, never an empty verdict"() {
        when:
        def result = executor({
            -> answer
        } as AttemptChangesSource).start(verdict([:]))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.NO_RESULT
        result.reason().raw() == reason
        result.details()?.raw() == details
        result.answer() == null

        where:
        name | answer | reason | details
        'a run with no range' | new AttemptChanges.NoRange() | 'diff-scope has no attempt range to judge: this run has no attempt commit and no task base' | null
        'an unreadable range' | new AttemptChanges.Unreadable(UntrustedText.subprocess('no task.json')) | 'diff-scope cannot read the attempt range' | 'no task.json'
    }

    def "FR3: settings the schema refuses are failed/infrastructure, read before the source"() {
        given:
        def source = Mock(AttemptChangesSource)

        when:
        def result = executor(source).start(verdict(settings))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.NO_RESULT
        result.reason().raw() == 'diff-scope settings break its settings schema'
        0 * source.current()

        where:
        settings << [
            ['max-changed-lines': 0],
            ['max-changed-lines': 'ten'],
            [other: 1]
        ]
    }

    def "FR3, FR11 of add-decision-arbiter: a run of any role but verdict is refused, and a poll has nothing to poll"() {
        given:
        def source = Mock(AttemptChangesSource)
        def transform = new ExecutorRequest(Role.TRANSFORM, new Workspace('.'), new Policy.ReadOnly(),
                RoleInputs.transform('x', []), ExecutorContractJson.settingsTree([:]), Bounds.none(), [], null)

        when:
        def wrongRole = executor(source).start(transform)
        def poll = executor(source).poll(verdict([:]), new PendingKey('k'))

        then: 'both are a request a repeat would meet again: refused, as the command built-in names it (D13)'
        wrongRole.reason().raw() == 'diff-scope answers verdict runs only, and was asked for a transform run'
        wrongRole.failureClass() == FailureClass.INFRASTRUCTURE
        wrongRole.infrastructureReason() == InfrastructureReason.REFUSED
        poll.reason().raw() == 'diff-scope is never pending, so there is nothing to poll'
        poll.failureClass() == FailureClass.INFRASTRUCTURE
        poll.infrastructureReason() == InfrastructureReason.REFUSED
        0 * source._
    }

    def "NFR-R2: the describe declares role verdict alone, the settings schema, no credential, no egress, no poll"() {
        when:
        def describe = executor(listing([])).describe()

        then:
        describe.roles() == [Role.VERDICT]
        !describe.capabilities().contains(Capability.POLL)
        describe.credentials().isEmpty()
        describe.egress().isEmpty()
        describe.settingsSchema() == DiffScopeSettings.schema()
        describe.version().raw() == 'built-in'
    }
}
