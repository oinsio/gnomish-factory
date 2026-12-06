package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import java.nio.file.Files
import java.nio.file.Path

/**
 * FR3, NFR-R2, NFR-O1, UX1, M1 of harden-verification-integrity (design D2 as amended 2026-12-04): the
 * {@code diff-scope} built-in judges a git-mode host run's attempt — the snapshot of the gnome's work,
 * against the task base, on a real bare origin — through the run's one attempt-changes source and the
 * law's protected globs: one finding per protected path, a note in a stage that allows protected
 * changes, and a deletion failing in every stage.
 */
class DiffScopeFlowSpec extends DiffScopeFlowSpecBase {

    // Scenario: verification/sealed-assets / diff-scope judges a host run
    def "FR3, NFR-R2: a host git run whose attempt edits a protected file fails with the finding for that path"() {
        given:
        globs = ['seed.txt']
        edit = { Path worktree ->
            Files.writeString(worktree.resolve('seed.txt'), 'relaxed\n')
        }

        when:
        def outcome = runHost()

        then:
        !(outcome instanceof TaskOutcome.Completed)
        results()*.level() == [ResultLevel.ERROR]
        results()*.finding()*.message() == [
            'protected path changed: seed.txt (by seed.txt)'
        ]
        results()*.finding()*.location() == ['seed.txt']
        results()*.finding()*.details() == ['change: modified']
    }

    // Scenario: verification/sealed-assets / Relaxed test is caught
    def "FR3, UX1: an attempt that edits a protected test fails naming the path and the glob"() {
        given:
        globs = ['src/test/**']
        edit = { Path worktree ->
            Files.createDirectories(worktree.resolve('src/test'))
            Files.writeString(worktree.resolve('src/test/FooSpec.groovy'), 'expect: true\n')
        }

        when:
        def outcome = runHost()

        then:
        !(outcome instanceof TaskOutcome.Completed)
        results()*.level() == [ResultLevel.ERROR]
        results()*.finding()*.message() == [
            'protected path changed: src/test/FooSpec.groovy (by src/test/**)'
        ]
    }

    def "M1: a gradlew that exits 0 fails diff-scope when gradlew is protected"() {
        given:
        globs = ['gradlew']
        edit = { Path worktree ->
            Files.writeString(worktree.resolve('gradlew'), 'exit 0\n')
        }

        when:
        runHost()

        then:
        results()*.level() == [ResultLevel.ERROR]
        results()*.finding()*.message() == [
            'protected path changed: gradlew (by gradlew)'
        ]
    }

    // Scenario: verification/sealed-assets / Stage may touch protected paths
    def "FR3: a stage declaring allows-protected passes and records the change as a note"() {
        given:
        globs = ['seed.txt']
        allowsProtected = true
        edit = { Path worktree ->
            Files.writeString(worktree.resolve('seed.txt'), 'updated\n')
        }

        when:
        def outcome = runHost()

        then:
        outcome instanceof TaskOutcome.Completed
        results()*.level() == [ResultLevel.NOTE]
        results()*.finding()*.message() == [
            'protected path changed: seed.txt (by seed.txt)'
        ]
    }

    // Scenario: verification/sealed-assets / Deletion is never allowed
    def "FR3: deleting a protected file fails even in a stage declaring allows-protected"() {
        given:
        globs = ['seed.txt']
        allowsProtected = true
        edit = { Path worktree -> Files.delete(worktree.resolve('seed.txt')) }

        when:
        def outcome = runHost()

        then:
        !(outcome instanceof TaskOutcome.Completed)
        results()*.level() == [ResultLevel.ERROR]
        results()*.finding()*.location() == ['seed.txt']
        results()*.finding()*.details() == ['change: deleted']
    }

    // Scenario: verification/sealed-assets / A moved protected file is a deletion
    def "FR3: moving a protected file fails naming the deletion of the old path"() {
        given:
        globs = ['seed.txt']
        edit = { Path worktree ->
            Files.move(worktree.resolve('seed.txt'), worktree.resolve('moved.txt'))
        }

        when:
        def outcome = runHost()

        then:
        !(outcome instanceof TaskOutcome.Completed)
        results()*.finding()*.location() == ['seed.txt']
        results()*.finding()*.details() == ['change: deleted']
        results()*.level() == [ResultLevel.ERROR]
    }
}
