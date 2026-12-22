package dev.legendaryspy.riversandstreams.core.concurrent;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

/** Data-parallel loops that are safe to start from the game's worker threads: the caller only ever runs its own items. */
public final class Parallel {
    private Parallel() {}

    /** Runs {@code task} for 0..n-1 on the caller plus helpers from {@code executor}, and returns when all are done. */
    public static void forEach(Executor executor, int n, IntConsumer task) {
        if (n == 1) { task.accept(0); return; }
        AtomicInteger next = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(n);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable worker = () -> {
            for (int i; (i = next.getAndIncrement()) < n; ) {
                try {
                    if (failure.get() == null) task.accept(i);
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                } finally {
                    done.countDown();
                }
            }
        };
        try {
            for (int h = Math.min(n, Runtime.getRuntime().availableProcessors()) - 1; h > 0; h--) executor.execute(worker);
        } catch (RejectedExecutionException e) {
            // Executor is shutting down: the caller does the rest.
        }
        worker.run();
        await(done);
        if (failure.get() != null) throw new IllegalStateException("parallel task failed", failure.get());
    }

    /** Waits without running anything else; an interrupt is kept for the caller, as with {@code join}. */
    static void await(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
