package dev.legendaryspy.riversandstreams.core.grid;

import java.util.Arrays;

/** Growable list of primitive ints. */
public final class IntList {
    private int[] a;
    private int n;

    public IntList() { this(16); }
    public IntList(int cap) { a = new int[Math.max(4, cap)]; }

    public void add(int v) { if (n == a.length) a = Arrays.copyOf(a, a.length * 2); a[n++] = v; }
    public int get(int i) { return a[i]; }
    public void set(int i, int v) { a[i] = v; }
    public int size() { return n; }
    public boolean isEmpty() { return n == 0; }
    public void clear() { n = 0; }
    public int last() { return a[n - 1]; }
    public int removeLast() { return a[--n]; }
    public int[] toArray() { return Arrays.copyOf(a, n); }
    public void reverse() { for (int i = 0, j = n - 1; i < j; i++, j--) { int t = a[i]; a[i] = a[j]; a[j] = t; } }
}
