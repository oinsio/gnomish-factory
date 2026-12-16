package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import groovy.transform.Immutable

/**
 * What a task branch records, read the way an operator reads it: the commits of {@code
 * gnomish/<task>} at the origin, oldest first, by subject, and the {@code state.json} a commit
 * carries, parsed by the real state mapper. {@link OperatorReportTruthSpec} compares every line the
 * factory logged and every ledger line it wrote with this record, never with a value the wiring built
 * (NFR-O1 of fix-untruthful-operator-reports).
 */
final class BranchRecord {

    private static final String SERVICE = 'gnomish: '
    private static final List<String> TERMINAL = [
        'escalated',
        'completed',
        'paused',
        'aborted'
    ]

    /** One commit of the branch. */
    @Immutable
    static class Commit {
        String sha
        String subject

        /** The word a lifecycle subject ends with ({@code gnomish: task escalated}, {@code gnomish: cleanup}). */
        String word() {
            subject.substring(subject.lastIndexOf(' ') + 1)
        }
    }

    private final Closure<String> git
    private final List<Commit> commits

    private BranchRecord(Closure<String> git, List<Commit> commits) {
        this.git = git
        this.commits = commits
    }

    /**
     * The branch {@code gnomish/<taskId>} as the origin holds it now; {@code git} runs a read-only
     * git command in the origin and returns its output ({@code BareGitRepoFixture.gitOutput}).
     */
    static BranchRecord of(Closure<String> git, String taskId) {
        def lines = git('log', '--reverse', '--topo-order', '--format=%H %s', "gnomish/$taskId").readLines()
        new BranchRecord(git, lines.collect {
            new Commit(sha: it.substring(0, it.indexOf(' ')), subject: it.substring(it.indexOf(' ') + 1))
        })
    }

    /** The factory's lifecycle commits, oldest first: every service commit but the rounds and their snapshots. */
    List<Commit> lifecycle() {
        commits.findAll {
            it.subject.startsWith(SERVICE) && !it.subject.startsWith(SERVICE + 'round ') && !it.subject.startsWith(SERVICE + 'snapshot ')
        }
    }

    /** The round commits, oldest first ({@code gnomish: round <stage>#<round>}). */
    List<Commit> rounds() {
        commits.findAll {
            it.subject.startsWith(SERVICE + 'round ')
        }
    }

    /** The commits that close a pickup's run with its outcome, oldest first. */
    List<Commit> terminals() {
        lifecycle().findAll {
            it.subject.startsWith(SERVICE + 'task ') && it.word() in TERMINAL
        }
    }

    /** The state {@code commit} records, read through the real state mapper. */
    TaskState stateAt(Commit commit) {
        def json = git('show', "${commit.sha}:${EnvelopePaths.STATE_JSON_PATH}")
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    /** A position as an operator reads it on a line: the stage, {@code awaitingApproval(<stage>)}, or {@code pipelineEnd}. */
    static String positionWord(Position position) {
        switch (position) {
            case Position.AtStage:
                return (position as Position.AtStage).name()
            case Position.AwaitingApproval:
                return "awaitingApproval(${(position as Position.AwaitingApproval).stage()})"
            default:
                return 'pipelineEnd'
        }
    }
}
