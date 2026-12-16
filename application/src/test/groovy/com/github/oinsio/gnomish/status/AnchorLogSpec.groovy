package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification

/**
 * The operator plane's anchor vocabulary (FR2) and the one canonical task-summary renderer (FR3)
 * of harden-logging-observability; the summary line's own features are {@link AnchorLogSummarySpec}'s.
 * The start-anchor feature is also the banner half of UX1 — the
 * startup line naming instance, WIP limit, grace and intervals; the quiet-console half is
 * {@code HealthyServeCycleLogSpec}'s.
 *
 * <p>These are assertions about wording, not about plumbing: an anchor exists so an operator can
 * navigate a log file by it, so what the line says — and at which level it says it — is the whole
 * contract. The summary renderer is exercised across every outcome family precisely because the
 * design's promise is that one renderer serves all of them; a family rendered by a second code
 * path would show up here as a differing form.
 *
 * <p>This spec is NFR-O1's anchor-line and summary-content half: the change's own observability
 * is contract-tested through the shared log-capture idiom, not read off a rendered file.
 */
class AnchorLogSpec extends Specification {

    private LogCaptureSupport capture

    def setup() {
        capture = LogCaptureSupport.attach(AnchorLog)
    }

    def cleanup() {
        capture.detach()
    }

    // FR2: the claim anchor names the task and the occupancy the claim leaves behind
    def "the claim anchor names the task and states occupancy as a fraction"() {
        when:
        AnchorLog.claimAcquired('task-7', 1, 2)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage == 'claim acquired for task task-7: 1 of 2 slot(s) free'
    }

    // FR2, UX1: serve started names the configuration actually in effect — this is the banner half
    // of UX1, the one line a healthy hour of serve is allowed to print
    def "the serve start anchor names every configured value"() {
        when:
        AnchorLog.serveStarted(new AnchorLog.ServeConfig(
                        'factory-a1b2', 2, 3, Duration.ofSeconds(30), Duration.ofSeconds(45), false, null))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO

        and: 'the whole effective configuration is on the one line'
        String message = capture.list[0].formattedMessage
        message.contains('instance=factory-a1b2')
        message.contains('slots=2')
        message.contains('wipLimit=3')
        message.contains('idlePoll=PT30S')
        message.contains('sigtermGrace=PT45S')
    }

    // NFR-O2 of supervise-daemon-loops-and-embed-dashboard: the start anchor records whether the
    //     embedded dashboard is on and the page it writes — and says "none" when it writes none.
    def "NFR-O2: the serve start anchor records the dashboard switch and its page"() {
        when:
        AnchorLog.serveStarted(new AnchorLog.ServeConfig(
                        'factory-a1b2', 2, 3, Duration.ofSeconds(30), Duration.ofSeconds(45), dashboard, page))

        then:
        capture.list.size() == 1
        capture.list[0].formattedMessage.endsWith(expected)

        where:
        dashboard | page || expected
        true | Path.of('/srv/gf/dash.html') || ', dashboard=true, dashboardOut=/srv/gf/dash.html'
        false | null || ', dashboard=false, dashboardOut=none'
    }

    // FR2: the stopping anchor carries the wire-safe reason the snapshot also records
    def "the serve stopping anchor carries the reason"() {
        when:
        AnchorLog.serveStopping('signal')

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage == 'serve stopping: reason=signal'
    }
}
