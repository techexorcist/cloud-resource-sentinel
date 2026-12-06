package com.cloudsentinel.service.scanner;

import java.util.ArrayList;
import java.util.List;

/**
 * Lets a scanner report a failure it handled itself, so the analyzer can count it
 * instead of treating an empty result as a clean scan. Scoped to the calling thread.
 */
public final class ScanFailures {

    private static final ThreadLocal<List<Exception>> CURRENT = new ThreadLocal<>();

    private ScanFailures() {}

    public static void begin() {
        CURRENT.set(new ArrayList<>());
    }

    /** No-op outside a {@link #begin()}/{@link #end()} pair. */
    public static void record(Exception e) {
        List<Exception> failures = CURRENT.get();
        if (failures != null) failures.add(e);
    }

    public static List<Exception> end() {
        List<Exception> failures = CURRENT.get();
        CURRENT.remove();
        return failures != null ? failures : List.of();
    }
}
