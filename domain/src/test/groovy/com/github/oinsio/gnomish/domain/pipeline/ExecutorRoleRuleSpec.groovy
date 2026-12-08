package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import spock.lang.Specification

/**
 * FR13 of extract-agent-round-runner (design D12); FR1 of add-decision-arbiter: a {@code command}
 * block beside the stage's own is refused by the command built-in's owned roles, {@link
 * BuiltInExecutors#COMMAND_ROLES}, never by a second spelling — so a built-in that came to serve the
 * needed role would be admitted, and the refusal names the roles it serves. The located errors over
 * today's roles are {@code StageSanityRuleSpec}'s (judge) and {@code DecisionsSectionRuleSpec}'s
 * (decisions).
 */
class ExecutorRoleRuleSpec extends Specification {

    def "FR13, FR1: a command built-in serving #roles, needed for #needed, is #outcome"() {
        expect:
        ExecutorRoleRule.commandReason(roles, needed) == reason

        where:
        roles | needed || reason
        [ExecutorRole.TRANSFORM] | ExecutorRole.VERDICT || "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform'"
        [
            ExecutorRole.TRANSFORM,
            ExecutorRole.EFFECT
        ] | ExecutorRole.VERDICT || "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform', 'effect'"
        [
            ExecutorRole.TRANSFORM,
            ExecutorRole.VERDICT
        ] | ExecutorRole.VERDICT || null
        [
            ExecutorRole.TRANSFORM,
            ExecutorRole.VERDICT
        ] | ExecutorRole.DECISION || "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform', 'verdict'"
        [
            ExecutorRole.TRANSFORM,
            ExecutorRole.DECISION
        ] | ExecutorRole.DECISION || null

        outcome = reason == null ? 'admitted' : 'refused, naming its roles'
    }
}
