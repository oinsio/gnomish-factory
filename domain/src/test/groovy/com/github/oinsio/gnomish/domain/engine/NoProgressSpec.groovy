package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The no-progress exit (design D10 as amended in task 9.1 of add-signal-transitions; rows 13 and 14 of
 * its state table): a rule whose last three firings since the human's last act, the one in hand
 * included, each carry one fingerprint at level {@code error} is refused with the findings that repeat.
 *
 * <p>The features ask {@link Advancement#positionOn} over a recorded series, and the last ones run the
 * engine, live and from the record.
 *
 * <p>Implements FR14 of add-signal-transitions (task 9.1a).
 */
class NoProgressSpec extends SignalledPassSpecBase {

    static final Signal UNCLEAR = new Signal('unclear')
    static final RuleRef REVISION = new RuleRef('review', NEEDS_REVISION)
    static final RuleRef OTHER = new RuleRef('review', UNCLEAR)

    /** review gives needs-revision (the stage, the arbiter or a human) and unclear to implement. */
    static PipelineDefinition reviewed(Integer limit = null, TransitionLimits configured = TransitionLimits.DEFAULTS) {
        def review = stage('review')
        law([
            stage('implement'),
            new StageDefinition(review.name(), review.purpose(), [], [], review.executor(), review.instructionsRef(), review.verify(),
            LIMITS, review.advancement(), false, null, [
                new TransitionRule(NEEDS_REVISION, 'implement', SignalSource.values() as Set, limit == null ? OptionalInt.empty() : OptionalInt.of(limit), Optional.of('send it back')),
                new TransitionRule(UNCLEAR, 'implement', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ], [], configured)
    }

    static VerdictAnswer.Result found(String rule, ResultLevel level = ResultLevel.ERROR, String message = "${rule} once more") {
        new VerdictAnswer.Result(level, new Finding(message, 'src/Foo.java:12', null), FindingFingerprint.of(Optional.ofNullable(rule), Optional.of('src/Foo.java'), Optional.of('Foo.load')))
    }

    /** The defect a firing carries when the spec does not care which. */
    static final VerdictAnswer.Result DEFECT = found('missing-null-check')

    /** A blocking finding that names no rule, so nothing recognises it in the next firing. */
    static final VerdictAnswer.Result UNNAMED = new VerdictAnswer.Result(ResultLevel.ERROR, new Finding('reads badly', null, null), Optional.empty())

    static StageVisit fired(int number, List<VerdictAnswer.Result> findings, RuleRef rule = REVISION) {
        new StageVisit(number, VisitOpening.SIGNALLED, Optional.of(new EntryReason(rule, SignalSource.STAGE)), OptionalInt.empty(), findings)
    }

    /** The firings taken since the last human act, one visit each, oldest first; an entry that is a visit already is kept. */
    static TransitionCounts series(List firings) {
        def visits = firings.withIndex().collect { firing, index ->
            firing instanceof StageVisit ? firing : fired(2 * (index + 1), firing)
        }
        TransitionCounts.recorded(visits, visits.size())
    }

    static PositionChoice fires(List earlier, List<VerdictAnswer.Result> inHand, PipelineDefinition definition = reviewed()) {
        Advancement.positionOn(definition, 'review', NEEDS_REVISION, SignalSource.STAGE, series(earlier), inHand)
    }

    static PositionChoice noProgress(List<VerdictAnswer.Result> repeated) {
        new PositionChoice.Refused(REVISION, PositionChoice.Limit.NO_PROGRESS, 3, repeated)
    }

    static final PositionChoice TAKEN = new PositionChoice.Chosen(new Position.AtStage('implement'), new EntryReason(REVISION, SignalSource.STAGE))

    // Scenario: pipeline/stage-transitions / The third firing with the same blocking finding parks
    def "FR14: the third firing in a row with one blocking fingerprint is refused, naming the finding as the firing in hand words it"() {
        given:
        def reworded = found('missing-null-check', ResultLevel.ERROR, 'load can still answer null')

        expect: 'two firings are followed, the third is not, though the limit is five'
        fires([], [DEFECT]) == TAKEN
        fires([[DEFECT]], [DEFECT]) == TAKEN
        fires([[DEFECT], [DEFECT]], [
            found('new'),
            reworded,
            UNNAMED
        ]) == noProgress([reworded])
    }

    // Scenario: pipeline/stage-transitions / A finding that disappears for one firing does not park
    def "FR14: the transition is taken when #what"() {
        expect:
        fires(earlier, inHand) == TAKEN

        where:
        what | earlier | inHand
        'the second of three firings does not carry the finding' | [[DEFECT], [found('other')]] | [DEFECT]
        'the first of three firings does not carry the finding' | [[found('other')], [DEFECT]] | [DEFECT]
        'the firing in hand does not carry the finding' | [[DEFECT], [DEFECT]] | [found('other')]
        'the firing in hand carries nothing' | [[DEFECT], [DEFECT]] | []
        'three defects take turns, two of them in each firing' | [
            [found('a'), found('b')],
            [found('b'), found('c')]
        ] | [found('a'), found('c')]
        'three firings carried it and a clean one followed' | [[DEFECT], [DEFECT], []] | [DEFECT]
        'the repeated finding names no rule' | [[UNNAMED], [UNNAMED]] | [UNNAMED]
    }

    def "FR14: every finding that repeats is named, in the order the firing in hand gave them"() {
        expect:
        fires([
            [
                found('a'),
                found('b'),
                found('c')
            ],
            [found('b'), found('a')]
        ], [
            found('b'),
            found('new'),
            found('a')
        ]) == noProgress([found('b'), found('a')])
    }

    def "FR14: only the rule's last three firings are read, so a clean one before them does not hide the series"() {
        expect:
        fires([[], [DEFECT], [DEFECT]], [DEFECT]) == noProgress([DEFECT])
    }

    // Scenario: pipeline/stage-transitions / A warning-level finding does not park
    def "FR14: a fingerprint carried at level #level by the #place firing is not blocking there, and the transition is taken"() {
        given:
        def firings = (0..2).collect {
            [
                found('missing-null-check', place == 'every' || it == ['first', 'second', 'third'].indexOf(place) ? level : ResultLevel.ERROR)
            ]
        }

        expect:
        fires(firings.take(2), firings[2]) == TAKEN

        where:
        [level, place] << [
            [
                ResultLevel.WARNING,
                ResultLevel.NOTE,
                ResultLevel.NONE
            ],
            [
                'every',
                'first',
                'second',
                'third'
            ]
        ].combinations()
    }

    // Scenario: pipeline/stage-transitions / A fingerprint carried twice by one firing counts once
    def "FR14: a firing that carries one fingerprint at warning and at error counts once, as blocking"() {
        given:
        def twice = [
            found('missing-null-check', ResultLevel.WARNING),
            DEFECT
        ]

        expect: 'two such firings are two and no more'
        fires([twice], twice) == TAKEN

        and: 'the third blocks, and the report names every result that carries the fingerprint'
        fires([twice, twice.reverse()], twice) == noProgress(twice)
    }

    // Scenario: pipeline/stage-transitions / A firing a decision gave breaks the series
    def "FR14: a firing the arbiter gave carries no finding, so the next firings start the series anew"() {
        given:
        def byArbiter = new StageVisit(6, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVISION, SignalSource.ARBITER)), OptionalInt.of(1))

        expect:
        fires([[DEFECT], [DEFECT], byArbiter], [DEFECT]) == TAKEN
        fires([
            [DEFECT],
            [DEFECT],
            byArbiter,
            fired(8, [DEFECT])
        ], [DEFECT]) == TAKEN
        fires([
            [DEFECT],
            [DEFECT],
            byArbiter,
            fired(8, [DEFECT]),
            fired(10, [DEFECT])
        ], [DEFECT]) == noProgress([DEFECT])
    }

    def "FR14: the arbiter's own firing after two with the finding is followed, since a decision carries none"() {
        expect:
        Advancement.positionOn(reviewed(), 'review', NEEDS_REVISION, SignalSource.ARBITER, series([[DEFECT], [DEFECT]]), []) instanceof PositionChoice.Chosen
    }

    def "FR14: firings of another rule neither join the series nor break it"() {
        expect: 'two of three belong to the other rule'
        fires([
            fired(2, [DEFECT], OTHER),
            [DEFECT]
        ], [DEFECT]) == TAKEN

        and: 'one between two of the rule is passed over'
        fires([
            [DEFECT],
            fired(4, [], OTHER),
            fired(6, [DEFECT])
        ], [DEFECT]) == noProgress([DEFECT])
    }

    // Scenario: pipeline/stage-transitions / No progress is named when a limit is spent too
    def "FR14: no progress is named before a spent #limit limit"() {
        given:
        def earlier = [[DEFECT], [DEFECT]]

        expect:
        fires(earlier, [DEFECT], definition) == noProgress([DEFECT])

        and: 'with nothing repeated the limit is named, and the refusal carries no finding'
        fires(earlier, [found('other')], definition) == new PositionChoice.Refused(REVISION, limit, 2, [])

        where:
        limit | definition
        PositionChoice.Limit.RULE | reviewed(2)
        PositionChoice.Limit.TASK | reviewed(null, new TransitionLimits(5, 2))
    }

    /** implement passes with no signal between two firings of review, each of which carries {@code firings}' findings. */
    private void reviewsFind(List<List<VerdictAnswer.Result>> firings) {
        firings.eachWithIndex { findings, index ->
            if (index> 0) {
                passes([null] as String[])
            }
            executor.scripted << new ExecutionResult(new ExecutionResult.Completed(),
                    new ExecutionResult.SignalReply(UntrustedText.subprocess(NEEDS_REVISION.name()), findings),
                    ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'any', 0), []), [])
            checks.scripted << new Verdict.Pass(null, [])
        }
    }

    // Scenario: pipeline/stage-transitions / The third firing with the same blocking finding parks
    def "FR14: a review that finds one defect three times stops the task, and a pickup of the record raises the same stop and runs nothing"() {
        given:
        def reworded = found('missing-null-check', ResultLevel.ERROR, 'load can still answer null')
        reviewsFind([
            [DEFECT],
            [DEFECT, found('other')],
            [reworded, UNNAMED]
        ])

        when:
        def live = run(reviewed(), StartStates.at('review'))
        def recorded = persistence.entries.last().state

        then: 'the third round is committed with the refusal and all it found, nothing moved'
        (live as TaskOutcome.Escalated).report() == new EscalationReport.TransitionStopped(REVISION, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [
            fired(2, [DEFECT]),
            fired(4, [DEFECT, found('other')])
        ], [reworded])
        recorded.refusedTransition() == Optional.of(new RefusedSignal(new EntryReason(REVISION, SignalSource.STAGE), [reworded, UNNAMED]))
        recorded.position() == new Position.AtStage('review')
        recorded.visit().number() == 5
        recorded.transitions().task() == 2
        recorded.attempts()*.signal() == [
            Optional.of(NEEDS_REVISION)
        ]

        and: 'it is announced once with its reason'
        refused() == [
            new EngineEvent.TransitionRefused('TASK-1', noProgress([reworded]) as PositionChoice.Refused, SignalSource.STAGE)
        ]
        taken().size() == 2

        when:
        executor.requests.clear()
        listener.events.clear()
        def commits = persistence.entries.size()
        def pickups = [
            run(reviewed(), recorded),
            run(reviewed(), recorded)
        ]

        then:
        pickups == [live, live]
        executor.requests.isEmpty()
        refused().isEmpty()
        persistence.entries.size() == commits
    }
}
