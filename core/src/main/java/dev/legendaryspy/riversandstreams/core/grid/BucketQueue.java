package dev.legendaryspy.riversandstreams.core.grid;

import java.util.Arrays;

/**
 * Monotone priority queue over small integer keys with FIFO order inside a key. Pops never go below the last popped
 * key (keys pushed lower are clamped up), which is exactly the priority-flood access pattern. O(1) push and pop.
 * FIFO within a level makes flat areas resolve in breadth-first order, which gives deterministic, straight drainage.
 */
public final class BucketQueue {
    private final int minKey;
    private final int[] head, tail, next;
    private int current, size;

    /** @param capacity number of distinct items (item ids must be in [0, capacity)) */
    public BucketQueue(int minKey, int maxKey, int capacity) {
        this.minKey = minKey;
        int levels = maxKey - minKey + 1;
        head = new int[levels];
        tail = new int[levels];
        next = new int[capacity];
        Arrays.fill(head, -1);
        current = 0;
    }

    /** Push an item; an item may be in the queue only once at a time. */
    public void push(int item, int key) {
        int k = Math.max(key - minKey, current);
        next[item] = -1;
        if (head[k] < 0) head[k] = item; else next[tail[k]] = item;
        tail[k] = item;
        size++;
    }

    public boolean isEmpty() { return size == 0; }

    /** Restart an empty queue at a lower (or any) key. */
    public void reset(int key) {
        if (size != 0) throw new IllegalStateException("queue not empty");
        current = key - minKey;
    }

    /** Key of the item returned by the last {@link #pop()}. */
    public int currentKey() { return current + minKey; }

    public int pop() {
        while (head[current] < 0) current++;
        int item = head[current];
        head[current] = next[item];
        size--;
        return item;
    }
}
