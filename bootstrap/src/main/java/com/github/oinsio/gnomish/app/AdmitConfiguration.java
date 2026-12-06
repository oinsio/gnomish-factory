package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.GitOperatorAdmission;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmissionGit;
import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Binds the write half of {@code gnomish admit} to its git realization (design D27 of
 * harden-verification-integrity), over the process's one git runner — so the admission's ref
 * transaction and push serialize per clone with every other git command of the process — and its
 * one time source. The admission holds no claim, so it takes no tenure record: it is built apart
 * from the task-git bundle, whose writers stamp the process's book.
 *
 * <p>Implements FR22 of harden-verification-integrity.
 */
@Configuration
public class AdmitConfiguration {

    /**
     * The admission's write half.
     *
     * @param gitProcessRunner the process's one git runner
     * @param instantSource the process's one time source
     * @return the admission's write half
     */
    @Bean
    OperatorAdmissionGit operatorAdmissionGit(GitProcessRunner gitProcessRunner, InstantSource instantSource) {
        return new GitOperatorAdmission(gitProcessRunner, instantSource);
    }
}
