package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.TaskGit

/**
 * Where a {@code run --resume} of a {@link ContinuationMedium} dies, the same window on both media;
 * {@link RunKills}, {@link ReturnKills} and {@link RoundKills} realize them.
 */
enum ResumeKill {

    /** The run stopped, and its park is not on the branch. */
    BEFORE_PARK {
        @Override
        TaskGit host(TaskGit git) {
            RunKills.killedBeforeParkRecord(git)
        }

        @Override
        ContainerSupportFactory container(ContainerSupportFactory supports) {
            RunKills.killedBeforeParkRecord(supports)
        }
    },

    /** The return, with a reply or with none, or the approval of the gate is on the branch, and the engine has not judged it. */
    AFTER_RETURN {
        @Override
        TaskGit host(TaskGit git) {
            ReturnKills.killedAfterReturn(git)
        }

        @Override
        ContainerSupportFactory container(ContainerSupportFactory supports) {
            ReturnKills.killedAfterReturn(supports)
        }
    },

    /** Whatever the resume writes before a round is on the branch, and the next stage's round never opened. */
    BEFORE_ROUND {
        @Override
        TaskGit host(TaskGit git) {
            RoundKills.killedBeforeRound(git)
        }

        @Override
        ContainerSupportFactory container(ContainerSupportFactory supports) {
            RoundKills.killedBeforeRound(supports)
        }
    }

    abstract TaskGit host(TaskGit git)

    abstract ContainerSupportFactory container(ContainerSupportFactory supports)
}
