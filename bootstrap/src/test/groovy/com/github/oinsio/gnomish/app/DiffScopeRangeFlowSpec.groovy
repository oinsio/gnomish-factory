package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.check.http.HttpRunContext
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import java.nio.file.Files
import java.nio.file.Path

/**
 * FR3, NFR-R2 of harden-verification-integrity (design D2 as amended 2026-12-04, items 4 and 5): the
 * {@code diff-scope} built-in's size cap on a git-mode host run on a real bare origin — no cap declared
 * passes any size, a declared cap fails naming the size and the cap — and the in-place run, which has no
 * attempt range, fails as infrastructure.
 */
class DiffScopeRangeFlowSpec extends DiffScopeFlowSpecBase {

    // Scenario: verification/sealed-assets / No cap declared
    def "FR3: with no cap declared, any number of changed lines outside the protected paths passes"() {
        given:
        globs = ['seed.txt']
        edit = { Path worktree ->
            Files.writeString(worktree.resolve('notes.txt'), ('line\n' * 5000))
        }

        when:
        def outcome = runHost()

        then:
        outcome instanceof TaskOutcome.Completed
        results().isEmpty()
    }

    // Scenario: verification/sealed-assets / Oversized diff
    def "FR3: an attempt diff above the declared cap fails naming the size and the cap"() {
        given:
        settings = ['max-changed-lines': 2]
        edit = { Path worktree ->
            Files.writeString(worktree.resolve('notes.txt'), 'a\nb\nc\nd\ne\n')
        }

        when:
        def outcome = runHost()

        then:
        !(outcome instanceof TaskOutcome.Completed)
        results()*.level() == [ResultLevel.ERROR]
        results()*.finding()*.message() == [
            'the attempt changes 5 lines, above the cap of 2 (max-changed-lines)'
        ]
    }

    // Scenario: verification/sealed-assets / A run with no attempt commit
    def "FR3: in an in-place run diff-scope answers failed with class infrastructure, naming the missing range"() {
        given:
        globs = ['seed.txt']
        def definition = pipeline()
        def binding = LawBinding.workingTree(clone)
        def assembly = newAssembly()
        def described = assembly.describe(new RunOrder(clone, null, definition, false), new DescribeMedium.Host(clone),
                [], RunLaw.open(binding)) as DescribedLaw
        def childEnv = assembly.checks.childEnv(assembly.sandboxProperties.envPassthrough(), definition, [])
        def port = ExecutorAdapterSelector.stageRounds(assembly, childEnv, LAW, described, definition,
                HttpRunContext.none(), RunLaw.open(binding).pinCheck()).port()
        def stage = definition.stages()[0]
        def check = stage.verify()[0] as VerifyCheck.Executor

        when:
        def result = port.execute(new StageExecutor.Request(FakeAgentSupport.defaultTaskContext(), stage,
                new DirectoryWorkspace(clone), 0, [], new EntryExplanation.NoReason(), check, CheckRef.of(0, check)))

        then:
        def failed = result.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().forLog().contains('no attempt range')
    }
}
