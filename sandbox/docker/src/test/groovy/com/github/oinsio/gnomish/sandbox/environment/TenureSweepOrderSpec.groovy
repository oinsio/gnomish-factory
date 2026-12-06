package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.git.ProjectScope
import com.github.oinsio.gnomish.app.sandboxlifecycle.BoxOwnership
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipListing
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepInstance
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal
import java.time.Duration
import java.time.Instant

/**
 * FR12, NFR-R3, design D15 as amended 2026-11-30 of harden-verification-integrity (ADR 0021,
 * decisions 5 and 7), on real threads: the production sweep pass ({@link SandboxLifecycleSweep}
 * judged by the production {@link BoxOwnership}) runs while a slot is held between its claim and
 * each step of its box's creation. {@code TenureOrderSpec} pins the read side alone; this spec runs
 * the whole pass — the listing, the classification from the labels, the ownership read after the
 * listing, the decision matrix and its actions — and reads back what the host saw.
 *
 * <p>The slot claims through the production claim writer and creates its box through the production
 * creation owner over the scripted daemon, held by {@link TenureGatedDaemon}; the order is made by
 * the gates, never assumed ({@code testing.md}, "A scheduling order is never a premise"). The pass's
 * host answers its listings from the objects the scripted daemon holds at that moment, in-flight
 * helpers included, each listed with the labels its creation carried and an age far past any
 * minimum, so ownership — not youth — is what protects it.
 */
class TenureSweepOrderSpec extends TenureWorld {

    static final Instant NOW = Instant.parse('2026-08-07T12:00:00Z')
    static final Instant OLD = NOW - Duration.ofDays(30)
    static final def THRESHOLDS = new SandboxLifecycleThresholds(Duration.ZERO, Duration.ofDays(7), Duration.ofHours(24))

    // Scenario: sandbox/sandbox-lifecycle / A box is registered before it exists
    def "D15: a sweep pass that lists while the slot is between its claim and each creation step leaves every object it saw owned and untouched"() {
        given: 'the slot is held before its first command, before the volume, during the seed clone, and before the container'
        def holds = [
            daemon.gate { List<String> args ->
                args == DockerCommands.inspectImageConfig('gnomish/img')
            },
            daemon.gate { List<String> args ->
                args.take(2) == ['volume', 'create']
            },
            daemon.gate { List<String> args ->
                args.take(2) == ['run', '--rm'] &&
                ScriptedDockerObjects.labels(args)[FactoryDockerLabels.ROLE_LABEL] == ObjectRole.SEED_HELPER.label()
            },
            daemon.gate { List<String> args ->
                args.take(2) == ['run', '-d'] && args.any {
                    it.startsWith(FactoryDockerLabels.CONTAINER_PREFIX)
                }
            }
        ]
        def box = roundBox()
        def slot = TenureGatedDaemon.slot(BOUND_SECONDS) {
            tracker.claim(REF, StampFixture.INSTANCE.value())
            box.materialize('gnomish/t', null)
        }

        when: 'a sweep pass runs at each hold, then the slot goes on'
        List<Map> passes = holds.collect { hold ->
            hold.whileHeld {
                sweepPass()
            }
        }
        slot.join()

        then: 'nothing existed at the first hold, and every later pass saw objects of the box being created'
        passes[0].listed.isEmpty()
        passes.drop(1).every { !it.listed.isEmpty() }
        passes[2].listed.values().any {
            it[FactoryDockerLabels.ROLE_LABEL] == ObjectRole.SEED_HELPER.label()
        }

        and: 'every object a pass saw carries the epoch the book the pass read afterwards still holds'
        passes.every { pass ->
            pass.listed.values().every {
                it[FactoryDockerLabels.EPOCH_LABEL] == EPOCH.token().toString()
            } &&
            new TenurePass(pass.listed, pass.tenuresAfter).unheld().isEmpty()
        }

        and: 'each verdict the pass gave is checked-alive by this instance live tenure, for an object it saw'
        passes.every { pass ->
            pass.verdicts.every { SweepVerdict v ->
                v.category() == SweepVerdictCategory.CHECKED_ALIVE &&
                v.reason() == OwnershipVerdict.OWNED_BY_TENURE.reason() &&
                pass.listed.containsKey(v.objectName())
            }
        }
        passes.drop(1).every { !it.verdicts.isEmpty() }

        and: 'and untouched: no stop, no removal, no disposal, and no tracker listing was needed'
        passes.every {
            it.acts.isEmpty() && it.disposed.isEmpty() && it.trackerListings == 0
        }
        docker.objects.stampsOf(KEY).keySet().containsAll(passes[3].listed.keySet().findAll {
            !it.startsWith('helper-')
        })
    }

    /** One production sweep pass on the spec's thread, its host answering from the scripted daemon now. */
    private Map sweepPass() {
        Map<String, Map<String, String>> listed = [:]
        List<SweepVerdict> verdicts = []
        List<String> disposed = []
        int trackerListings = 0
        def host = new RecordingDockerCli()
        host.onRun = { List<String> args -> answer(args, listed) }
        def ownership = new BoxOwnership(book, {
            trackerListings++
            []
        } as OwnershipListing, { StampFixture.INSTANCE } as SweepInstance)
        new SandboxLifecycleSweep(host, { String key ->
            disposed << key
        } as TaskEnvironmentDisposal,
        { SweepVerdict v -> verdicts << v } as SweepVerdictListener)
        .evaluate(new ProjectScope(ScriptedSandboxDocker.PROJECT, Optional.empty()), ownership, NOW, THRESHOLDS)
        def acts = host.runs.findAll {
            it[0] in ['stop', 'rm'] || (it[0] in ['volume', 'network'] && it[1] == 'rm')
        }
        [listed: listed, tenuresAfter: book.liveTenures(), verdicts: verdicts, acts: acts, disposed: disposed,
            trackerListings: trackerListings]
    }

    /** The host's answer: a listing from what the scripted daemon holds now, every object old and running. */
    private DockerResult answer(List<String> args, Map<String, Map<String, String>> listed) {
        def project = ScriptedSandboxDocker.PROJECT
        Map<List<String>, Closure<Boolean>> listings = [
            (DockerLifecycleCommands.listFactoryContainersWithLabels(project)): { String name ->
                !name.startsWith(FactoryDockerLabels.VOLUME_PREFIX) && !name.startsWith(FactoryDockerLabels.NETWORK_PREFIX)
            },
            (DockerLifecycleCommands.listFactoryVolumesWithLabels(project)) : { String name ->
                name.startsWith(FactoryDockerLabels.VOLUME_PREFIX)
            },
            (DockerLifecycleCommands.listFactoryNetworksWithLabels(project)): { String name ->
                name.startsWith(FactoryDockerLabels.NETWORK_PREFIX)
            }]
        def ofKind = listings[args]
        if (ofKind != null) {
            def now = [
                KEY,
                KEY + ObjectRoleClassifier.JUDGE_SUFFIX,
                KEY + ObjectRoleClassifier.VERIFICATION_SUFFIX
            ]
            .collectEntries {
                docker.objects.stampsOf(it)
            } + daemon.inFlightNow()
            def seen = now.findAll { ofKind(it.key) }
            listed.putAll(seen)
            return DockerResult.of(0, seen.collect { name, labels ->
                name + '\t' + labels.collect { k, v ->
                    "${k}=${v}"
                }.join(',') + '\n'
            }.join(''), '')
        }
        if (args[0] == 'inspect' && args.size() == 4 && args[2].contains('{{.Created}}')) {
            return DockerResult.of(0, "true 0001-01-01T00:00:00Z ${OLD} ${OLD}", '')
        }
        if (args[0] in ['volume', 'network'] && args[1] == 'inspect') {
            return DockerResult.of(0, OLD.toString(), '')
        }
        DockerResult.of(0, '', '')
    }
}
