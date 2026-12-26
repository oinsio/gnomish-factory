package com.github.oinsio.gnomish.domain.pipeline;

/**
 * A stage's declared exit (glossary "Exit"; design D2 of add-signal-transitions): where a pass with
 * no signal leads from a side stage, a declared stage ({@link ToStage}) or the end of the pipeline
 * ({@link End}). A main-line stage declares none; its exit is the next stage of the main line.
 *
 * <p>{@link #fromWire(String)} is the one reader of the manifest's {@code exit:} word and {@link
 * #wire()} spells it back, so the word {@link #END} lives in one place. That a named stage is
 * declared is the load checks' concern.
 *
 * <p>Implements FR2 of add-signal-transitions.
 */
public sealed interface StageExit {

    /** The word of {@code exit: end}. */
    String END = "end";

    /** The word a manifest's {@code exit:} spells this exit with. */
    String wire();

    /**
     * The exit {@code word} names: {@link End} for {@link #END}, compared exactly, else the stage
     * of that name.
     *
     * @param word a manifest's {@code exit:} value; never null
     * @return the exit
     */
    static StageExit fromWire(String word) {
        return END.equals(word) ? new End() : new ToStage(word);
    }

    /**
     * An exit to a declared stage.
     *
     * @param stage the name of the stage a pass with no signal leads to
     */
    record ToStage(String stage) implements StageExit {
        @Override
        public String wire() {
            return stage;
        }
    }

    /** The exit to the end of the pipeline. */
    record End() implements StageExit {
        @Override
        public String wire() {
            return END;
        }
    }
}
