package com.github.oinsio.gnomish.board.json;

import java.util.List;

/**
 * The provider condition that holds a Ready row (FR9 of add-subscription-limit-gate), materialized
 * so a consumer needs no factory configuration to tell which limit holds the task: the executor, the
 * account it runs under, and the model families the condition covers — an empty list covers every
 * model. Present on an {@link EligibilityDto} only when its reason is {@code "held"}.
 *
 * <p>Implements FR9 of add-subscription-limit-gate.
 *
 * @param executor the registry name of the executor the condition holds
 * @param account the account the executor runs under
 * @param families the model families the condition covers; empty when it covers every model
 */
public record HeldConditionDto(String executor, String account, List<String> families) {

    public HeldConditionDto {
        families = List.copyOf(families);
    }
}
