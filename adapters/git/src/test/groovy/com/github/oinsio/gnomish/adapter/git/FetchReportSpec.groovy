package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR3, NFR-S1 of fix-torn-pair-read (design D2): what one fetch reported for one local ref. The
 * lines have the form git printed when design D2 was measured, on macOS and on Linux. {@link
 * ReportingFetchSpec} shows that real git prints this form under the transfer owner's own flags.
 */
class FetchReportSpec extends Specification {

    private static final String BRANCH = 'refs/remotes/origin/x'
    private static final String REGISTER = 'refs/gnomish-factory-fetched/x'
    private static final String OLD = '0275fabc37d240bb7e67dba9d615701134a46ce5'
    private static final String TIP = '3b9fd6dda3c8d565782b8403edbefdff6e706931'
    private static final String REGISTERED = '6de49ba19a567e1c69e5afac1bc5fe816fe36c7a'
    private static final String NO_ID = '0' * 40

    // FR3 of fix-torn-pair-read.
    def "FR3: the new id of each ref is taken from its own line: #change"() {
        given:
        def output = report(branchLine, registerLine)

        expect:
        FetchReport.landed(BRANCH, output) == Optional.of(branch)
        FetchReport.landed(REGISTER, output) == Optional.of(register)

        where:
        change | branchLine | registerLine || branch | register
        'both refs are new' | "* $NO_ID $TIP $BRANCH" | "* $NO_ID $REGISTERED $REGISTER" || TIP | REGISTERED
        'both refs are unchanged' | "= $TIP $TIP $BRANCH" | "= $REGISTERED $REGISTERED $REGISTER" || TIP | REGISTERED
        'both refs moved forward' | "  $OLD $TIP $BRANCH" | "  $OLD $REGISTERED $REGISTER" || TIP | REGISTERED
        'the branch was forced' | "+ $OLD $TIP $BRANCH" | "= $REGISTERED $REGISTERED $REGISTER" || TIP | REGISTERED
        'the values are updates of a tag' | "t $OLD $TIP $BRANCH" | "t $OLD $REGISTERED $REGISTER" || TIP | REGISTERED
    }

    // NFR-S1 of fix-torn-pair-read: the object ids of a SHA-256 repository are full ids too.
    def "NFR-S1: a SHA-256 id is a full id"() {
        given:
        def tip = 'ab' * 32

        expect:
        FetchReport.landed(BRANCH, report("* ${'0' * 64} $tip $BRANCH")) == Optional.of(tip)
    }

    // FR3 of fix-torn-pair-read: an observation needs exactly one line for the ref.
    def "FR3: nothing was observed when #reason"() {
        expect:
        FetchReport.landed(BRANCH, UntrustedText.subprocess(output)) == Optional.empty()

        where:
        reason | output
        'git printed nothing' | ''
        'only another ref was reported' | "* $NO_ID $REGISTERED $REGISTER\n"
        'the name asked for is only the end of the ref' | "* $NO_ID $TIP refs/keep/$BRANCH\n"
        'the name asked for is only the start of the ref' | "* $NO_ID $TIP $BRANCH/blocker\n"
        'the ref has two lines' | "  $OLD $TIP $BRANCH\n= $TIP $TIP $BRANCH\n"
        'the ref has a second line that is malformed' | "  $OLD $TIP $BRANCH\n= $BRANCH\n"
    }

    // NFR-S1 of fix-torn-pair-read: git's fetch documentation gives '!' to a ref that was rejected or
    //     failed to update and '-' to a pruned one. Neither line names a value the ref now holds.
    def "NFR-S1: a line that names no landed value is no observation: #reason"() {
        expect:
        FetchReport.landed(BRANCH, report(line)) == Optional.empty()

        where:
        reason | line
        'the update was rejected' | "! $OLD $TIP $BRANCH"
        'the ref was pruned' | "- $OLD $NO_ID $BRANCH"
        'a landed flag beside an all-zero id' | "* $NO_ID $NO_ID $BRANCH"
        'the flag is unknown' | "? $OLD $TIP $BRANCH"
        'the flag is missing' | "$OLD $TIP $BRANCH"
        'the old id is abbreviated' | "  ${OLD.take(7)} $TIP $BRANCH"
        'the new id is abbreviated' | "  $OLD ${TIP.take(7)} $BRANCH"
        'the new id is an option' | "  $OLD --upload-pack=x $BRANCH"
        'there is a field too many' | "  $OLD $TIP $TIP $BRANCH"
        'there is a field too few' | "  $TIP $BRANCH"
        'the line is indented' | "   $OLD $TIP $BRANCH"
    }

    private static UntrustedText report(CharSequence... lines) {
        UntrustedText.subprocess(lines.collect { it + '\n' }.join(''))
    }
}
