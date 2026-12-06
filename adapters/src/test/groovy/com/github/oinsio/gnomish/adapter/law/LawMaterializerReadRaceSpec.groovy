package com.github.oinsio.gnomish.adapter.law

import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import spock.lang.Specification

/**
 * FR1 of harden-verification-integrity (design D8 as amended 2026-12-04, D10; lock-scope.md): two
 * first seals of one run race on real threads. The reading is published once with no lock held
 * across the read, so both reads are in flight at once — each source read waits on a barrier only the
 * other thread can pass, which a lock held across the read would turn into a timeout — and both
 * environments receive the one published reading, never the loser's own.
 */
class LawMaterializerReadRaceSpec extends Specification {

    private static final long BOUND_SECONDS = 10

    def "FR1: two first seals read the tree concurrently and both write the one published reading"() {
        given: 'a source each of whose first two reads waits for the other, and answers with its own number'
        def bothReading = new CyclicBarrier(2)
        def reads = new AtomicInteger()
        def source = Stub(LawSource) {
            list('') >> [
                new LawEntry('law.txt', LawEntry.Kind.FILE)
            ]
            read('law.txt') >> {
                int number = reads.incrementAndGet()
                if (number <= 2) {
                    bothReading.await(BOUND_SECONDS, TimeUnit.SECONDS)
                }
                new LawSource.Text("reading ${number}".toString())
            }
        }
        def materializer = new LawMaterializer(source)
        def first = recording()
        def second = recording()

        when: 'both seal at once, each on its own thread'
        def one = CompletableFuture.runAsync {
            materializer.seal(first.environment)
        }
        def two = CompletableFuture.runAsync {
            materializer.seal(second.environment)
        }
        one.get(BOUND_SECONDS, TimeUnit.SECONDS)
        two.get(BOUND_SECONDS, TimeUnit.SECONDS)

        then: 'both read — neither waited for the other under a lock — and one reading reached both'
        reads.get() == 2
        first.text() == second.text()
        first.text() in ['reading 1', 'reading 2']

        when: 'a third environment of the run is sealed afterwards'
        def third = recording()
        materializer.seal(third.environment)

        then: 'it reads nothing and receives the published reading'
        reads.get() == 2
        third.text() == first.text()
    }

    /** An environment double that keeps the tree it was sealed with. */
    private RecordingEnvironment recording() {
        def holder = new RecordingEnvironment()
        holder.environment = Stub(TaskExecutionEnvironment) {
            sealTree(_) >> { SealedTree sealed ->
                holder.tree = sealed
                new LawDir('/law')
            }
        }
        holder
    }

    private static final class RecordingEnvironment {

        volatile SealedTree tree
        TaskExecutionEnvironment environment

        String text() {
            new String(tree.content('law.txt'), StandardCharsets.UTF_8)
        }
    }
}
