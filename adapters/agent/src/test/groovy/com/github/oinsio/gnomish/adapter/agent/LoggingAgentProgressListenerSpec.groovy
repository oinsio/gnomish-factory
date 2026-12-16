package com.github.oinsio.gnomish.adapter.agent

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * LoggingAgentProgressListener: an AgentProgressListener adapter that logs one
 * structured line per AgentProgressEvent (task 8.1, design D10) — the round's own boundaries at
 * INFO, the per-tool-call detail at DEBUG (FR12 of harden-logging-observability). Each spec
 * captures the listener's own logger for the duration of one onProgress call and asserts on the
 * captured event's level and formatted message.
 *
 * Implements FR7, NFR-O1, UX1, D10 of add-agent-executor.
 */
class LoggingAgentProgressListenerSpec extends Specification {

    /**
     * Migrated to the shared helper (`.claude/rules/logging.md`) when task 5.4 touched this spec.
     * Pinned at DEBUG, which is where the per-tool-call line now lives.
     */
    private static List<ILoggingEvent> capture(Closure<Void> emit) {
        def logs = LogCaptureSupport.attach(LoggingAgentProgressListener, Level.DEBUG)
        try {
            emit()
            return List.copyOf(logs.list)
        } finally {
            logs.detach()
        }
    }

    // FR7, UX1: RoundStarted logs one INFO line naming the model (FR6 of
    //     extract-agent-round-runner: the event carries no session id, so the line names none)
    def "RoundStarted logs one INFO line naming the model and no session"() {
        given:
        def listener = new LoggingAgentProgressListener()

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundStarted(UntrustedText.agent('claude-fake-main-1')))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('round started')
        events[0].formattedMessage.contains('claude-fake-main-1')
        !events[0].formattedMessage.contains('session')
    }

    // FR7, UX1 + FR12 of harden-logging-observability: the tool call is still on the record, but
    //     at DEBUG — a single round makes dozens of them and none is a state change of the run.
    def "ToolStarted logs one DEBUG line naming the tool"() {
        given:
        def listener = new LoggingAgentProgressListener()

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.ToolStarted(UntrustedText.agent('Write')))
        }

        then:
        events.size() == 1
        events[0].level == Level.DEBUG
        events[0].formattedMessage.contains('tool started')
        events[0].formattedMessage.contains('Write')
    }

    // FR7, UX1: RoundFinished logs one INFO line naming the summary
    def "RoundFinished logs one INFO line naming the summary"() {
        given:
        def listener = new LoggingAgentProgressListener()

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundFinished([:], UntrustedText.agent('Stage complete: output.txt written.')))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('round finished')
        events[0].formattedMessage.contains('Stage complete: output.txt written.')

        and: 'FR6 of extract-agent-round-runner: no result subtype on the event, none on the line'
        !events[0].formattedMessage.contains('subtype')
    }

    // FR13, D9 of fix-untruthful-operator-reports (as amended): the round's tokens read in the one
    //     text form of usage — one compact entry per model, in model-id order — never the map's
    //     own notation
    def "FR13: RoundFinished names two models' tokens in the compact form, in model-id order"() {
        given:
        def listener = new LoggingAgentProgressListener()
        def tokens = ['zeta-model': new TokenUsage(5, 6, 7, 8), 'alpha-model': new TokenUsage(1, 2, 3, 4)]

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundFinished(tokens, UntrustedText.agent('done')))
        }

        then:
        events.size() == 1
        events[0].formattedMessage ==
                'round finished: tokens={alpha-model=1/2/3/4, zeta-model=5/6/7/8}, summary=done'
        !events[0].formattedMessage.contains('TokenUsage[')
        !events[0].formattedMessage.contains('tokensByModel=')
    }

    // FR13: a round that reported no tokens says so, never zeros or an empty map
    def "FR13: RoundFinished with no tokens names them unreported"() {
        given:
        def listener = new LoggingAgentProgressListener()

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundFinished([:], UntrustedText.agent('done')))
        }

        then:
        events.size() == 1
        events[0].formattedMessage == 'round finished: tokens=unreported, summary=done'
    }

    // FR7: RoundFinished with an empty summary still logs one INFO line
    def "RoundFinished with an empty summary still logs one INFO line"() {
        given:
        def listener = new LoggingAgentProgressListener()

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundFinished([:], UntrustedText.agent('')))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('round finished')
    }

    // FR6 of harden-logging-observability: every field here is the agent CLI's own text, so an
    //     agent that writes a newline and an ANSI escape into its summary would otherwise forge a
    //     second, attacker-authored line in the operator's log — one event must stay one line.
    def "FR6: an agent payload carrying newlines and ANSI escapes renders one inert line"() {
        given:
        def listener = new LoggingAgentProgressListener()
        def forged = "done\n2026-08-31 12:00:00 ERROR factory lost the task\u001B[31m red \u001B[0m\u2028tail"

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundFinished([:], UntrustedText.agent(forged)))
        }

        then: 'one event, one line — no line break of any flavour survives into the message'
        events.size() == 1
        !events[0].formattedMessage.contains('\n')
        !events[0].formattedMessage.contains('\r')
        !events[0].formattedMessage.contains('\u2028')

        and: 'the escape sequence is gone, so the forged text cannot colour or move a terminal'
        !events[0].formattedMessage.contains('\u001B')

        and: 'and the payload is still legible — neutralized, not dropped'
        events[0].formattedMessage.contains('factory lost the task')
    }

    // FR6: the same choke point guards the identity fields, not only the free-text summary
    def "FR6: a forged model or tool name cannot break out of its line"() {
        given:
        def listener = new LoggingAgentProgressListener()

        when:
        def events = capture {
            listener.onProgress(new AgentProgressEvent.RoundStarted(UntrustedText.agent("opus\nINFO forged\u001B[2J")))
            listener.onProgress(new AgentProgressEvent.ToolStarted(UntrustedText.agent("Bash\nWARN forged")))
        }

        then:
        events.size() == 2
        events.every {
            !it.formattedMessage.contains('\n') && !it.formattedMessage.contains('\u001B')
        }
    }
}
