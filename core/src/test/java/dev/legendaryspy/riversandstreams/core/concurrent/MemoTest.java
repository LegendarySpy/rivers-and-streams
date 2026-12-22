package dev.legendaryspy.riversandstreams.core.concurrent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

class MemoTest {
    /**
     * The game's world generation: chunk tasks queued on a ForkJoinPool, each needing the same nested memos. A wait that
     * runs other queued tasks meanwhile re-enters the memo above the frame computing the very entry it asks for.
     */
    @Test
    void waitingWorkerNeverRunsOtherTasks() throws Exception {
        for (int round = 0; round < 50; round++) {
            Memo<Integer, Integer> inner = new Memo<>(64, k -> { LockSupport.parkNanos(2_000_000); return k; });
            Memo<Integer, Integer> outer = new Memo<>(64, k -> inner.get(0) + inner.get(k + 1));
            ForkJoinPool game = new ForkJoinPool(4, ForkJoinPool.defaultForkJoinWorkerThreadFactory, null, true);
            try {
                // Queued from inside workers, as chunk steps queue their next steps, so they sit in the workers' own queues.
                List<CompletableFuture<List<CompletableFuture<Integer>>>> starters = new ArrayList<>();
                for (int s = 0; s < 4; s++) starters.add(CompletableFuture.supplyAsync(() -> {
                    List<CompletableFuture<Integer>> chunks = new ArrayList<>();
                    for (int i = 0; i < 16; i++) {
                        int k = i % 3;
                        chunks.add(CompletableFuture.supplyAsync(() -> outer.get(k), game));
                    }
                    outer.get(0);
                    return chunks;
                }, game));
                for (var starter : starters) {
                    List<CompletableFuture<Integer>> chunks = starter.get(5, TimeUnit.SECONDS);
                    for (int i = 0; i < chunks.size(); i++) assertEquals(i % 3 + 1, chunks.get(i).get(5, TimeUnit.SECONDS));
                }
            } finally {
                game.shutdownNow();
            }
        }
    }

    @Test
    void failureReachesTheCallerAndIsNotCached() {
        int[] calls = {0};
        Memo<Integer, Integer> memo = new Memo<>(4, k -> {
            if (calls[0]++ == 0) throw new IllegalStateException("first");
            return k;
        });
        assertThrows(RuntimeException.class, () -> memo.get(1));
        assertEquals(1, memo.get(1));
    }
}
