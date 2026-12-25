package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.DeliveredRecord
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path

/**
 * The record behind a delivered tip that cannot be read (NFR-R2, UX2 of model-task-run-aggregate,
 * design D3 as amended 2026-12-20): {@link DeliveredBranchReader} answers the shape of the file,
 * and the shape is the one the classification of a tip names for the same text, because both go
 * through one fault mapping and one naming of the file.
 */
class DeliveredBranchReaderUnreadableSpec extends DeliveredBranchReaderSpecBase {

    /**
     * A registered Completed commit whose {@code file} is rewritten by {@code rewrite}: written and
     * registered by hand, since no factory writer of this release writes such a file.
     */
    private Path completedWith(String taskId, String file, Closure<String> rewrite) {
        repository.createTask(context(taskId), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        repository.apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        def worktree = registeredClone.worktrees().resolve(taskId)
        def written = worktree.resolve(".gnomish-task/${file}").toFile()
        written.text = rewrite(written.text)
        commitAll(worktree, "hand-written ${file}")
        registerTip(cloneDir, taskId)
        worktree
    }

    /** What the tip classification names for the same two texts, through its own reader and classifier. */
    private static BranchShape tipShapeOf(Path worktree) {
        def facts = new BranchTipFactsReader().factsFrom(
                Optional.of(UntrustedText.branchDocument(worktree.resolve('.gnomish-task/task.json').toFile().text)),
                Optional.of(UntrustedText.branchDocument(worktree.resolve('.gnomish-task/state.json').toFile().text)),
                false,
                new TipRelation.AtRegister())
        new BranchShapeClassifier().classify(facts)
    }

    // Scenario: git/git-task-persistence / A delivered task whose record cannot be read parks once
    def "UX2: a Completed commit whose task.json the version gate refuses answers UnsupportedVersion, as the tip read names it"() {
        given: 'a registered Completed commit whose task.json declares version 1'
        def worktree = completedWith('PROJ-7', 'task.json') { String text ->
            def changed = text.replaceFirst(/"version"\s*:\s*2/, '"version":1')
            assert changed != text
            changed
        }

        when:
        def record = reader.read(cloneDir, 'PROJ-7')

        then: 'the answer is the shape, in the words the classification of a tip uses'
        record == new DeliveredRecord.Unreadable(new BranchShape.UnsupportedVersion('task.json', 1, 2))
        record == new DeliveredRecord.Unreadable(tipShapeOf(worktree))
    }

    def "UX2: a Completed commit whose state.json does not parse answers Corrupt naming the file once, as the tip read names it"() {
        given: 'a registered Completed commit whose state.json is not a document'
        def worktree = completedWith('PROJ-8', 'state.json') { '{ not json' }

        when:
        def record = reader.read(cloneDir, 'PROJ-8')

        then: 'the shape is Corrupt, its diagnosis names state.json once, and it is the tip read\'s'
        record instanceof DeliveredRecord.Unreadable
        def shape = (record as DeliveredRecord.Unreadable).shape()
        shape instanceof BranchShape.Corrupt
        (shape as BranchShape.Corrupt).reason().startsWith('state.json: ')
        (shape as BranchShape.Corrupt).reason().count('state.json') == 1
        record == new DeliveredRecord.Unreadable(tipShapeOf(worktree))
    }
}
