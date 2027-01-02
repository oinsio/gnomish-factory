package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * What the engine puts into its requests about the stage's entry (FR12, design D13 as amended, D16 of
 * add-signal-transitions): every stage round carries the reading of the current visit, a check round
 * carries none, and a record whose number names no decision stops the run before any round.
 */
class RoundEntryExplanationSpec extends SignalledPassSpecBase {

    private static final EntryReason REASON = new EntryReason(new RuleRef('review', NEEDS_REVISION), SignalSource.STAGE)

    def "FR12: the rounds of the visit a signal opened carry its reason, a failed round's successor included, and no other round does"() {
        given: 'review sends the task back once, and the next round of implement fails its check first'
        passes(null, 'needs-revision', null, null, null)
        checks.scripted[2] = new Verdict.Fail([
            new Finding('red', null, null)
        ])

        when:
        def outcome = run(LAW)

        then:
        outcome instanceof TaskOutcome.Completed
        stagesRun() == [
            'implement',
            'review',
            'implement',
            'implement',
            'review'
        ]
        def told = new EntryExplanation.BySignal(REASON, new EntryDecision.NotGiven(), [])
        def nothing = new EntryExplanation.NoReason()
        executor.requests*.entryExplanation() == [
            nothing,
            nothing,
            told,
            told,
            nothing
        ]

        and: 'a check judges the round, so it is told nothing'
        checks.requests*.entryExplanation() == [nothing] * 5
    }

    def "FR12: a visit whose number names no recorded decision ends the run on an error naming both, and no executor is asked"() {
        given: 'a law whose rule a human may fire, so nothing but the number is wrong'
        def implement = stage('implement')
        def byHuman = law([
            implement,
            new StageDefinition('review', 'purpose', [], [], implement.executor(), 'instructions.md', [], LIMITS, AdvancementMode.AUTO, false, null, [
                new TransitionRule(NEEDS_REVISION, 'implement', [SignalSource.HUMAN] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ])

        and: 'a state file edited by hand: the number points past the task\'s one decision'
        def edited = TaskState.atStart(LAW).with {
            new TaskState(it.position(), SignalledVisits.opened(3, new RuleRef('review', NEEDS_REVISION), SignalSource.HUMAN, 2), it.attemptsUsed(),
            it.attempts(), it.totals(), it.executorVersions(), it.pendingPolls(), it.consultsUsed(), it.transitions(), it.pendingSignal(), it.refusedTransition())
        }
        def context = new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [
            new Decision('A', 'review', 'someone', null, DecisionScope.TASK)
        ])

        when:
        new Engine().run(byHuman, context, edited, new FakeWorkspace(), ports)

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'visit 3 of task TASK-1 names decision #2 as the one that gave its signal, but the task records 1 decision(s)'
        executor.requests.isEmpty()
    }
}
