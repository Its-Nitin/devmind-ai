package com.devmind.impact.internal.application;

import java.util.Locale;

/** The phases of an analysis, in order (M5 step 9); the job reports each as its progress. */
enum AnalysisPhase {
    DIFF(0),
    CHANGED_SYMBOLS(1),
    TRAVERSAL(2),
    TESTS(3),
    VERIFIED_FINDINGS(4),
    INFERRED_FINDINGS(5),
    PERSIST(6);

    /** Phases in all; {@link #done()} of the last one is one less. */
    static final int COUNT = 7;

    private final int done;

    AnalysisPhase(int done) {
        this.done = done;
    }

    /** Phases finished when this one starts, as the job's progress {@code done}. */
    int done() {
        return done;
    }

    /** The progress phase name shown to the user, e.g. {@code changed-symbols}. */
    String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Told when each phase starts. */
    @FunctionalInterface
    interface Listener {

        /**
         * Called before {@code phase} starts.
         *
         * @throws LeaseLostException to stop the analysis: another attempt has taken over the job
         */
        void starting(AnalysisPhase phase);
    }

    /** Stops an analysis whose job lease was lost; nothing it computed is stored. */
    static final class LeaseLostException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        LeaseLostException() {
            super("The job lease was lost.");
        }
    }
}
