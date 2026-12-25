package com.github.oinsio.gnomish.gittransfer

import spock.lang.Specification

/**
 * FR3 of fix-torn-pair-read (design D2): the reporting fetch is the plain origin fetch that also
 * prints, on standard output, what it did to each ref. It adds the two report flags, and for several
 * refspecs {@code --atomic}, and nothing else, so the reporting form cannot lose a hardening flag
 * that the plain form has. The plain form takes one refspec, so a pair always comes with its report.
 * The plain form's whole argv is pinned by {@link GitTransferSpec}.
 */
class GitTransferReportingFetchSpec extends Specification {

    private static final Refspec BRANCH = new Refspec('+gnomish/T-1:refs/remotes/origin/gnomish/T-1')
    private static final Refspec REGISTER = new Refspec('+refs/gnomish-factory/T-1:refs/gnomish-factory/T-1')

    private static final List<String> REPORT_FLAGS = ['--porcelain', '--verbose']

    // FR3 of fix-torn-pair-read.
    def "FR3: the reporting fetch is the plain fetch plus the two report flags, before the terminator: #more.size() further refspec(s)"() {
        when:
        def plain = GitTransfer.fetch(TransferSource.ORIGIN, BRANCH)
        def reporting = GitTransfer.reportingFetch(TransferSource.ORIGIN, BRANCH, more as Refspec[])

        then: 'the plain form reports nothing'
        plain.argv().intersect(REPORT_FLAGS) == []

        and: 'the reporting form carries each flag once, as an option of fetch and not as a refspec'
        def options = reporting.argv().subList(
                reporting.argv().indexOf('fetch'), reporting.argv().indexOf('--end-of-options'))
        REPORT_FLAGS.every { options.count(it) == 1 }

        and: 'it is atomic exactly when there is more than one ref to land together'
        options.count('--atomic') == (more.empty ? 0 : 1)

        and: 'without these flags it is the plain form, in argv and in environment'
        reporting.argv() - REPORT_FLAGS - '--atomic' == plain.argv() + more*.value()
        reporting.environment() == plain.environment()

        where:
        more << [[], [REGISTER]]
    }

    // FR3 of fix-torn-pair-read.
    def "FR3: a reporting fetch refuses a missing input outright"() {
        when:
        construct()

        then:
        thrown(NullPointerException)

        where:
        construct << [
            { GitTransfer.reportingFetch(null, BRANCH) },
            { GitTransfer.reportingFetch(TransferSource.ORIGIN, null) },
            {
                GitTransfer.reportingFetch(TransferSource.ORIGIN, BRANCH, (Refspec) null)
            },
        ]
    }
}
