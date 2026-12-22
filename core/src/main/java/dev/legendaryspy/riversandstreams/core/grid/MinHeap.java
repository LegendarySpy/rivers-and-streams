package dev.legendaryspy.riversandstreams.core.grid;

import java.util.Arrays;

/** Binary min-heap of int items keyed by float, without boxing. Equal keys pop in no particular order. */
public final class MinHeap {
    private int[] items;
    private float[] keys;
    private int size;

    public MinHeap(int capacity) {
        items = new int[Math.max(capacity, 4)];
        keys = new float[items.length];
    }

    public boolean isEmpty() { return size == 0; }

    public float peekKey() { return keys[0]; }

    public void push(int item, float key) {
        if (size == items.length) {
            items = Arrays.copyOf(items, size * 2);
            keys = Arrays.copyOf(keys, size * 2);
        }
        int i = size++;
        while (i > 0) {
            int parent = (i - 1) >>> 1;
            if (keys[parent] <= key) break;
            items[i] = items[parent];
            keys[i] = keys[parent];
            i = parent;
        }
        items[i] = item;
        keys[i] = key;
    }

    public int pop() {
        int top = items[0];
        int item = items[--size];
        float key = keys[size];
        int i = 0;
        while (true) {
            int child = 2 * i + 1;
            if (child >= size) break;
            if (child + 1 < size && keys[child + 1] < keys[child]) child++;
            if (keys[child] >= key) break;
            items[i] = items[child];
            keys[i] = keys[child];
            i = child;
        }
        items[i] = item;
        keys[i] = key;
        return top;
    }
}
