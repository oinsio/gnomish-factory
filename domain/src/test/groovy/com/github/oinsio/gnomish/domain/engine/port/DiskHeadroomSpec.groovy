package com.github.oinsio.gnomish.domain.engine.port

import spock.lang.Specification

/**
 * FR14, UX3 of harden-verification-integrity (design D17): a reading of the runtime's free space is
 * judged against the host's shares of its bytes and inodes, each rounded up; the refusal it makes
 * is the operator's line — the free and the required space and the command that shows what holds
 * it.
 */
class DiskHeadroomSpec extends Specification {

    static final DiskThresholds DEFAULTS = DiskThresholds.DEFAULTS

    def "the defaults are 10 % of bytes and 5 % of inodes"() {
        expect:
        DEFAULTS == new DiskThresholds(10, 5)
    }

    def "a share outside 0 to 100 is refused: #bytes, #inodes"() {
        when:
        new DiskThresholds(bytes, inodes)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains(String.valueOf(bytes < 0 || bytes> 100 ? bytes : inodes))

        where:
        bytes | inodes
        -1 | 5
        101 | 5
        10 | -1
        10 | 101
    }

    def "the edges 0 and 100 are shares like any other"() {
        expect:
        new DiskThresholds(0, 100).freeInodesPercent() == 100
        new DiskThresholds(100, 0).freeBytesPercent() == 100
    }

    def "the required space is the share of the total, rounded up: #total at #percent % needs #required"() {
        expect:
        new DiskHeadroom(0, total, 0, total, new DiskThresholds(percent, percent)).requiredBytes() == required
        new DiskHeadroom(0, total, 0, total, new DiskThresholds(percent, percent)).requiredInodes() == required

        where:
        total | percent || required
        1000 | 10 || 100
        1055 | 10 || 106
        1001 | 10 || 101
        99 | 5 || 5
        0 | 10 || 0
        Long.MAX_VALUE | 100 || Long.MAX_VALUE
        Long.MAX_VALUE | 10 || 922337203685477581L
    }

    def "a reading is sufficient only when both the bytes and the inodes free reach what is required: #why"() {
        given:
        def headroom = new DiskHeadroom(freeBytes, 1000, freeInodes, 1000, DEFAULTS)

        expect:
        headroom.sufficient() == sufficient

        where:
        why | freeBytes | freeInodes || sufficient
        'both exactly at the share' | 100 | 50 || true
        'bytes one under' | 99 | 50 || false
        'inodes one under' | 100 | 49 || false
        'both plenty' | 900 | 900 || true
    }

    def "a storage that reports no inodes has no inode share to fall under"() {
        expect:
        new DiskHeadroom(100, 1000, 0, 0, DEFAULTS).sufficient()
    }

    def "a negative count is no reading: #field"() {
        when:
        new DiskHeadroom(*values, DEFAULTS)

        then:
        thrown(IllegalArgumentException)

        where:
        field | values
        'free bytes' | [-1L, 0L, 0L, 0L]
        'total bytes' | [0L, -1L, 0L, 0L]
        'free inodes' | [0L, 0L, -1L, 0L]
        'total inodes' | [0L, 0L, 0L, -1L]
    }

    def "require passes a sufficient reading and refuses an insufficient one with the typed refusal"() {
        given:
        def low = new DiskHeadroom(99, 1000, 50, 1000, DEFAULTS)

        when:
        new DiskHeadroom(100, 1000, 50, 1000, DEFAULTS).require()

        then:
        notThrown(RuntimeDiskRefusedException)

        when:
        low.require()

        then:
        def refused = thrown(RuntimeDiskRefusedException)
        refused.headroom().is(low)
    }

    def "UX3: the refusal's line names the free and the required space and the command to run"() {
        given:
        long gib = 1024L * 1024 * 1024
        def headroom = new DiskHeadroom(5 * gib, 100 * gib, 30_000, 1_000_000, DEFAULTS)

        expect:
        new RuntimeDiskRefusedException(headroom).message ==
                'the container runtime has too little free space for a box: 5.0 GiB free of 100.0 GiB (10 % required,' +
                ' 10.0 GiB), 30000 inodes free of 1000000 (5 % required, 50000) — run `docker system df` to see what' +
                ' holds the space and remove what is not needed'
        RuntimeDiskRefusedException.COMMAND == 'docker system df'
    }
}
