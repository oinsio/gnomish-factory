package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.state.TaskOutcomeDto
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.nio.file.Path

/** The media and the assertions the {@code run --resume} specs of a changed law share. */
trait MismatchResumes {

    abstract Path getTempDir()

    ContinuationMedium mediumOf(String name) {
        name == 'host' ? new HostContinuationMedium(tempDir.resolve('host')) : new ContainerContinuationMedium(tempDir.resolve('container'))
    }

    /** The one commit of a bare return: the park cleared, the position kept, a human's visit with nothing spent in it. */
    boolean returned(BranchHistory history, String commit, TaskState recorded) {
        def state = history.state(commit)
        assert history.subject(commit) == 'gnomish: task resumed'
        assert history.outcome(commit) == null
        assert state.position() == recorded.position()
        assert state.visit().number() == recorded.visit().number() + 1
        assert state.visit().opening() == VisitOpening.RESUMED
        assert state.attemptsUsed() == 0
        assert state.transitions().task() == 0
        assert state.transitions().lifetime() == recorded.transitions().lifetime()
        true
    }

    EscalationReport reportOf(ResumeEnd end) {
        assert end.stop instanceof RunParkedException
        ((end.stop as RunParkedException).outcome() as TaskOutcome.Escalated).report()
    }

    EscalationReport parkedReport(BranchHistory history) {
        assert history.outcome(history.tip()) instanceof TaskOutcomeDto.Escalated
        history.record(history.tip()).lastEscalation()
    }

    /** The stage whose round opened: the host's run ends parked by that round, the container's aborted in it. */
    String stageRun(ResumeEnd end) {
        if (end.stop instanceof AbortedException) {
            return (end.stop as AbortedException).outcome().failedAt().stage()
        }
        def escalated = (end.stop as RunParkedException).outcome() as TaskOutcome.Escalated
        assert !(escalated.report() instanceof EscalationReport.PipelineMismatch)
        (escalated.finalState().position() as Position.AtStage).name()
    }

    /**
     * Two plain resumes over one tip, each dying as the engine opens a round: the second is the second
     * recovery pass, which writes no commit (NFR-R2 of add-signal-transitions). Answers the stage of the round.
     */
    String resumedTwiceToTheRound(ContinuationMedium m, BranchHistory history, String taskId, PipelineDefinition law) {
        def passes = (0..1).collect {
            try {
                m.resumeKilledAt(ResumeKill.BEFORE_ROUND, taskId, law, 'plain-round', null)
                assert false: 'the resume opened no round'
            } catch (RoundKills.KilledBeforeRound killed) {
                [
                    killed.stage,
                    history.commits()
                ]
            }
        }
        assert passes[1] == passes[0]: 'the second recovery pass was not a no-op'
        passes[0][0]
    }
}
