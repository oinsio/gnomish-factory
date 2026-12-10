package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.condition.ConditionWiring;
import com.github.oinsio.gnomish.app.port.git.HostGitRounds;
import com.github.oinsio.gnomish.app.port.git.RunRound;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The optional seams of a {@link ManualRunAssembly} as one value (design D18 of
 * add-subscription-limit-gate: a seventh seam, and no eighth parameter of the assembly's copy
 * constructor): each wither of the assembly builds it from that assembly's seams with one member
 * changed.
 */
// A plain class, not a record, for the reason ManualRunAssembly's class comment gives: PIT's Gregor
// engine RUN_ERRORs (crashes its minion JVM) when mutating a record here — the JVMTI
// RedefineClasses restriction on record classes (hcoles/pitest#1285), test-independent, not a real
// coverage gap. This value is never compared or hashed.
// Null-marked explicitly (JSpecify): this module carries no package-info.
@NullMarked
final class ManualRunSeams {

    final @Nullable EngineEventListener extraListener;
    final @Nullable SandboxRunPieces sandbox;
    final HostGitRounds hostGitPush;
    final @Nullable RunRound hostRun;
    final @Nullable PipelineSource pipelineSource;
    final @Nullable DecisionLog decisionLog;
    final ConditionWiring conditions;

    ManualRunSeams(
            @Nullable EngineEventListener extraListener,
            @Nullable SandboxRunPieces sandbox,
            HostGitRounds hostGitPush,
            @Nullable RunRound hostRun,
            @Nullable PipelineSource pipelineSource,
            @Nullable DecisionLog decisionLog,
            ConditionWiring conditions) {
        this.extraListener = extraListener;
        this.sandbox = sandbox;
        this.hostGitPush = hostGitPush;
        this.hostRun = hostRun;
        this.pipelineSource = pipelineSource;
        this.decisionLog = decisionLog;
        this.conditions = conditions;
    }
}
