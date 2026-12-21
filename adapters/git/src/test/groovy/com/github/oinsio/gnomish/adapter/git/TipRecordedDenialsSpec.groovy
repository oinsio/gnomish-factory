package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR7 of fix-denial-attribution-durability; FR10, FR12 of fix-egress-denial-channel (design D10,
 * D13): the identities of the denials a branch tip records, and nothing else, whatever read
 * position an earlier contract wrote beside them. Driven over an in-memory tip so every branch
 * shape — including the quarantining ones no repository can be made to produce on demand — is a
 * plain input.
 */
class TipRecordedDenialsSpec extends Specification {

    def denials = new TipRecordedDenials()

    /** A history with no commit of its own: the tip alone answers. */
    static final TaskStateHistory NO_HISTORY = {
        -> Optional.of([])
    } as TaskStateHistory

    /** How often a history built by {@link #historyRecording} was read. */
    int historyReads

    /** A history whose one commit records a round whose record carries the denial numbered {@code at}. */
    private TaskStateHistory historyRecording(String at) { {

            ->
            historyReads++
            Optional.of([
                StateJsonMapper.toDto(StartStates.at('build').recordQualityFailure(AttemptRecords.of(0,
                AttemptRecord.Result.QUALITY_FAILURE, Instant.parse('2026-09-05T09:00:00Z'), [], ExecutorUsage.none(), [
                    new Denial(new Finding('egress denied: paste.example.com:443', null, null), new DenialIdentity(START, at))
                ], Stop.none()), ExecutorVersions.none()))
            ])
        } as TaskStateHistory
    }

    /** A tip of exactly the two envelope texts a scenario hands it. */
    private static BranchTipSource tip(String taskJson, String stateJson) {
        new BranchTipSource() {
                    @Override
                    Optional<UntrustedText> readAtRegister(String path) {
                        Optional.ofNullable(path.endsWith('task.json') ? taskJson : stateJson)
                                .map { UntrustedText.branchDocument(it) }
                    }

                    @Override
                    boolean registeredCleanup() {
                        false
                    }

                    @Override
                    TipRelation tipRelation() {
                        new TipRelation.AtRegister()
                    }
                }
    }

    /** A task.json whose cannotExecute escalation records one denial numbered {@code at}, and maybe a read position. */
    private static String taskJson(String at = null, String cursor = null) {
        String escalation = at == null ? 'null' : """
          { "type": "cannotExecute", "cause": "round timed out", "denials": [
            { "message": "egress denied: paste.example.com:443", "location": null, "details": null,
              "identity": { "source": "${START}", "at": "${at}" } } ] }
        """
        """
        {
          "version": 2, "taskId": "T-1", "title": "t", "body": "b",
          "createdAt": "2026-09-05T09:00:00Z", "baseCommit": "abc123",
          "decisions": [], "outcome": null, "lastEscalation": ${escalation}
          ${cursor == null ? '' : ', "egressCursor": ' + cursor}
        }
        """
    }

    private static String stateJson(String cursor = null, int version = 2) {
        """
        {
          "version": ${version},
          "position": { "type": "atStage", "stage": "build" },
          "attemptsUsed": 0, "attempts": [],
          "totals": { "byRole": {}, "cost": { "priced": 0, "unpricedTokens": {}, "complete": true }, "rounds": 0 },
          "visit": { "number": 1, "openedBy": "started" }
          ${cursor == null ? '' : ', "egressCursor": ' + cursor}
        }
        """
    }

    private static final String START = '0123456789abcdef0123456789abcdef'

    private static String cursor(String source, String position) {
        """{ "source": "${source}", "position": "${position}" }"""
    }

    // FR12, NFR-R2 of fix-egress-denial-channel: the tip answers its recorded identities only; a
    //     read position an earlier contract wrote, in either envelope, changes nothing
    def "a tip answers the identities it records, whatever read position its envelopes carry"() {
        expect:
        denials.recorded(tip(task, state), NO_HISTORY) == [
            new DenialIdentity(START, '5')
        ] as Set

        where:
        task | state
        taskJson('5', cursor('guard-1', '2026-09-05T10:05:00.000000001Z')) | stateJson(cursor('guard-1', '2026-09-05T10:00:00.000000001Z'))
        taskJson('5') | stateJson(cursor('guard-1', '2026-09-05T10:00:00.000000001Z'))
        taskJson('5', cursor('guard-1', '2026-09-05T10:05:00.000000001Z')) | stateJson()
        taskJson('5') | stateJson()
    }

    def "a tip with no recorded denials answers no identities"() {
        expect:
        denials.recorded(tip(taskJson(), stateJson()), NO_HISTORY).isEmpty()
    }

    // FR4: a shape the contract quarantines carries nothing this factory trusts
    def "a quarantining shape answers nothing at all"() {
        expect:
        denials.recorded(tip(taskJson('5'), stateJson(null, 1)), historyRecording('7')).isEmpty()
    }

    def "a tip with no envelopes at all answers nothing"() {
        expect:
        denials.recorded(tip(null, null), historyRecording('7')).isEmpty()
    }

    // FR17 of model-task-run-aggregate (design D20): a return empties the round list, so a denial
    //     the parked round recorded is no longer at the tip; a round record of the task's own
    //     history still carries it, and it counts as recorded beside the tip's own
    def "a round record of the task's history counts as recorded beside the tip's identities"() {
        expect:
        denials.recorded(tip(taskJson('5'), stateJson()), historyRecording('7')) == [
            new DenialIdentity(START, '5'),
            new DenialIdentity(START, '7')
        ] as Set
    }

    def "a history whose rounds record nothing adds nothing to the tip's identities"() {
        given:
        def history = {
            -> Optional.of([
                StateJsonMapper.readDto(UntrustedText.branchDocument(stateJson()))
            ])
        } as TaskStateHistory

        expect:
        denials.recorded(tip(taskJson('5'), stateJson()), history) == [
            new DenialIdentity(START, '5')
        ] as Set
    }

    // D20: best-effort — a history that cannot be listed, or whose read fails, leaves the tip's
    def "a history that #failure leaves the identities of the tip"() {
        expect:
        denials.recorded(tip(taskJson('5'), stateJson()), history) == [
            new DenialIdentity(START, '5')
        ] as Set

        where:
        failure | history
        'cannot be listed' | ({ -> Optional.empty() } as TaskStateHistory)
        'fails to read' | ({
            -> throw new IllegalStateException('git could not answer')
        } as TaskStateHistory)
    }

    // D20: the history is read only for a tip that carries state, never for a quarantining shape
    def "the history of a tip that carries no state is not read"() {
        when:
        def recorded = denials.recorded(tip(taskJson('5'), stateJson(null, 1)), historyRecording('7'))

        then:
        recorded.isEmpty()
        historyReads == 0
    }
}
