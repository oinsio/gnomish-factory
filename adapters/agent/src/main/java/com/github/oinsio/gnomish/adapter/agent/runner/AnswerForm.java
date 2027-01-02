package com.github.oinsio.gnomish.adapter.agent.runner;

import com.fasterxml.jackson.databind.node.TextNode;
import com.github.oinsio.gnomish.app.describe.ProgramChannel;
import java.util.List;
import java.util.stream.Collectors;

/**
 * How a dialect's agent hands over its answer in one role (FR19 of extract-agent-round-runner,
 * design D15 part 1): the one declaration every consumer switches over — the runner (it writes a
 * schema-enforced answer to the round's answer path, or reads the file the agent wrote), the stage
 * half's policy (a pinpoint write allowance on the answer path only for the file form), and the
 * round prompt (the instruction is the form's own words, never the vendor-neutral builder's).
 *
 * <p>Implements FR19 of extract-agent-round-runner; FR5, FR13 of add-signal-transitions.
 */
public sealed interface AnswerForm {

    /**
     * What makes a finding of one round recognisable in the next one, in the words every form tells its
     * agent. The factory compares the rule, the file and the symbol as written (design D10 of
     * add-signal-transitions).
     */
    String SAME_FINDING = """
            Give one kind of defect one rule identifier and keep it the same in every round; \
            take it from your instructions when they name one. Write the file as its path from \
            the repository root, with forward slashes, and the symbol as its full name, such \
            as "Foo.load".\
            """;

    /**
     * The words that tell the agent of a {@code transform} round how to answer in this form: how to
     * ask for a human decision and, when the stage may give any, how to give a signal. The round prompt carries
     * them as they are.
     *
     * @param signals the names the round's request offers as {@code roleInputs.signals}; empty when
     *     the stage may give none
     * @return the instruction; never blank
     */
    String instruction(List<String> signals);

    /**
     * {@code signals} as an instruction lists them: each name as the JSON string an answer spells it
     * with, so a name's own characters cannot end it.
     *
     * @param signals the names; never null
     * @return the names in order, separated by commas
     */
    static String quoted(List<String> signals) {
        return signals.stream().map(name -> TextNode.valueOf(name).toString()).collect(Collectors.joining(", "));
    }

    /**
     * A schema-enforced dialect's words for a {@code transform} round's final reply. The dialect owns
     * them whole, since they name the fields of its own schema.
     */
    @FunctionalInterface
    interface ReplyInstruction {

        /**
         * The words for a round whose request offers {@code signals}.
         *
         * @param signals the names the reply may give; empty when the stage may give none
         * @return the instruction; never blank, naming no answer file path
         */
        String of(List<String> signals);
    }

    /**
     * The CLI is handed the answer's schema and returns a validated object as its final reply; the
     * runner writes the contract answer the dialect derived from it to the round's answer path, and
     * the agent is granted no write under the task's envelope directory.
     *
     * @param words the dialect's words for answering through the final structured reply; never blank
     */
    record SchemaEnforced(ReplyInstruction words) implements AnswerForm {

        /** Refuses blank words. */
        public SchemaEnforced {
            if (words.of(List.of()).isBlank()) {
                throw new IllegalArgumentException("a schema-enforced answer form needs its instruction");
            }
        }

        @Override
        public String instruction(List<String> signals) {
            return words.of(signals);
        }
    }

    /**
     * The agent writes the answer file itself, at the path {@code GNOMISH_ANSWER_FILE} names, under a
     * pinpoint write allowance for that one path.
     */
    record AgentFile() implements AnswerForm {

        /** The file form's instruction; the variable is named by its one owner, {@link ProgramChannel}. */
        static final String INSTRUCTION = """
                === Asking a human ===
                If you need a human decision before you can proceed, write a JSON \
                object of the form {"kind": "decision-request", "question": "...", \
                "options": ["...", "..."]} to the path in the $%s \
                environment variable and finish your turn. Leave that file untouched \
                if you do not need to ask anything.
                """.formatted(ProgramChannel.ANSWER_FILE_VARIABLE);

        @Override
        public String instruction(List<String> signals) {
            return signals.isEmpty() ? INSTRUCTION : INSTRUCTION + givingASignal(signals);
        }

        /** How one of {@code signals} is given. */
        private static String givingASignal(List<String> signals) {
            return """

                    === Giving a signal ===
                    If your instructions ask you to say how this stage ended, write a JSON \
                    object of the form {"kind": "signal", "name": "..."} to that same path \
                    instead, with one of these names: %s. No other name is accepted. The \
                    object may also carry "findings", a SARIF 2.1.0 log. Each of its results \
                    has a "ruleId", which is a short identifier of the kind of defect, a \
                    "level", which is "error" for a defect that must be fixed and "warning" or \
                    "note" otherwise, and a "message" with its "text". Its "locations" hold one \
                    entry: the file is "physicalLocation"."artifactLocation"."uri", and the \
                    symbol is "fullyQualifiedName" of the first of its "logicalLocations". %s \
                    Write a question or a signal, never both, and leave the file untouched when \
                    you need neither.
                    """.formatted(quoted(signals), SAME_FINDING);
        }
    }
}
