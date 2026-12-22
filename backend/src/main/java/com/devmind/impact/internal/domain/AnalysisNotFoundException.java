package com.devmind.impact.internal.domain;

import com.devmind.shared.NotFoundException;
import java.io.Serial;

/** No such analysis, or one of someone else's project: both look the same (API-8). */
public class AnalysisNotFoundException extends NotFoundException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AnalysisNotFoundException() {
        super("analysis-not-found", "Analysis not found.");
    }
}
