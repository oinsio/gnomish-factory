package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.PipelineStages;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import java.util.Set;
import java.util.TreeSet;

/**
 * The executors a factory's pipeline declares (design D6 of add-subscription-limit-gate): the one
 * input of the in-force rule that says which executors' conditions concern this factory. A condition
 * of an executor outside this set holds nothing here (FR6).
 *
 * <p>An executor is declared when the law names it anywhere a round or a check may run it: a
 * declaration of the {@code executors:} section, a stage's executor block, a {@code judge} check's
 * block and a {@code decisions:} section's block, each by the registry name it resolves to ({@link
 * StageDefinition.Executor#registryName()}, so an agent block is the built-in {@code claude}), and
 * every other check by the executor it names. A loaded law has passed {@code ExecutorReferenceRule},
 * so every {@code program} block names its declaration.
 *
 * <p>Built only from a law ({@link #of}), so no caller hands the in-force rule a set of its own;
 * immutable ({@code process-invariants.md}). A final class rather than a record: PIT cannot mutate a
 * record's methods reliably (hcoles/pitest#1285), and the derivation is the decision here.
 *
 * <p>Implements FR6 of add-subscription-limit-gate.
 */
public final class DeclaredExecutors {

    private final Set<String> names;

    private DeclaredExecutors(Set<String> names) {
        this.names = Set.copyOf(names);
    }

    /**
     * The executors {@code definition} declares.
     *
     * @param definition a loaded law; never null
     * @return the declared executors; never null
     */
    public static DeclaredExecutors of(PipelineDefinition definition) {
        Set<String> names = new TreeSet<>();
        definition.executors().stream().map(ExecutorDeclaration::name).forEach(names::add);
        for (StageDefinition stage : PipelineStages.all(definition)) {
            names.add(stage.executor().registryName());
            for (VerifyCheck check : stage.verify()) {
                VerifyCheck.Executor request =
                        switch (check) {
                            case VerifyCheck.Executor executor -> executor;
                            case VerifyCheck.Judge judge -> judge.asExecutorCheck();
                        };
                if (!request.executorName().isBlank()) {
                    names.add(request.executorName());
                }
            }
            DecisionsSection decisions = stage.decisions();
            if (decisions != null) {
                names.add(decisions.executor().registryName());
            }
        }
        return new DeclaredExecutors(names);
    }

    /**
     * Whether the pipeline declares {@code executor}.
     *
     * @param executor an executor name; never null
     * @return true when the name is declared
     */
    public boolean declares(String executor) {
        return names.contains(executor);
    }
}
