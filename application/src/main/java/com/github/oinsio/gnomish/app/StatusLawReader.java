package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.status.StatusLawReading;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Reads the law of one task for {@code gnomish status <task>}, as a manual resume would find it: the
 * tip of the ref the task is pinned to, in the clone as it is (design D21 of
 * add-signal-transitions). {@link ManualResumeLawBinding} names the ref and {@link
 * PipelineSource#bindTaskTier} reads it. Nothing is fetched and nothing is written.
 *
 * <p>A law that cannot be read is an answer here, never a failure of the command, because the report
 * still shows every fact the task's record holds. The answer carries one line saying why, and that
 * line is the only trace: nothing is logged. Only the failures the port names are turned into it, so
 * a defect of the factory still ends the command as a defect.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
final class StatusLawReader {

    private final PipelineSource pipelineSource;

    /**
     * @param pipelineSource where a pipeline definition is read from; never null
     */
    StatusLawReader(PipelineSource pipelineSource) {
        this.pipelineSource = pipelineSource;
    }

    /**
     * Reads the law the task is pinned to.
     *
     * @param cloneDir the registered clone the pinned ref is resolved in; never null
     * @param record the task's record, which holds the pin and the base commit; never null
     * @return the law and the commit it was read at, or why it was not read; never null
     */
    StatusLawReading read(Path cloneDir, TaskRecord record) {
        LawBinding binding = ManualResumeLawBinding.of(cloneDir, record.pin(), record.baseCommit());
        BoundTaskTier law;
        try {
            law = pipelineSource.bindTaskTier(binding);
        } catch (UsageException unresolved) {
            // The port's refusal of a ref that names no commit; the sentence is the factory's own.
            return new StatusLawReading.NotRead(UntrustedText.factory(String.valueOf(unresolved.getMessage())));
        } catch (GitObjectsException | IOException unreadable) {
            return new StatusLawReading.NotRead(UntrustedText.subprocess("the law could not be read: " + unreadable));
        }
        return switch (law.outcome()) {
            case LoadOutcome.Loaded(var definition) -> new StatusLawReading.AtCommit(definition, law.lawCommit());
            case LoadOutcome.Invalid(List<ConfigError> errors) -> invalid(law.lawCommit(), errors);
        };
    }

    /** How many problems the law has, and the first of them: the reason is one line. */
    private static StatusLawReading invalid(ObjectId lawCommit, List<ConfigError> errors) {
        String count = errors.size() == 1 ? "1 problem" : errors.size() + " problems";
        return new StatusLawReading.NotRead(UntrustedText.factory("the pipeline does not load at " + lawCommit.hex()
                + ": " + count + ", the first: " + errors.getFirst().render().forLog()));
    }
}
