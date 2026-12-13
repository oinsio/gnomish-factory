package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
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
          "version": 1, "taskId": "T-1", "title": "t", "body": "b",
          "createdAt": "2026-09-05T09:00:00Z", "baseCommit": "abc123",
          "decisions": [], "outcome": null, "lastEscalation": ${escalation}
          ${cursor == null ? '' : ', "egressCursor": ' + cursor}
        }
        """
    }

    private static String stateJson(String cursor = null, int version = 1) {
        """
        {
          "version": ${version},
          "position": { "type": "atStage", "stage": "build" },
          "attemptsUsed": 0, "attempts": [],
          "totals": { "byRole": {}, "cost": { "priced": 0, "unpricedTokens": {}, "complete": true }, "rounds": 0 }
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
        denials.recorded(tip(task, state)) == [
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
        denials.recorded(tip(taskJson(), stateJson())).isEmpty()
    }

    // FR4: a shape the contract quarantines carries nothing this factory trusts
    def "a quarantining shape answers nothing at all"() {
        expect:
        denials.recorded(tip(taskJson('5'), stateJson(null, 2))).isEmpty()
    }

    def "a tip with no envelopes at all answers nothing"() {
        expect:
        denials.recorded(tip(null, null)).isEmpty()
    }
}
