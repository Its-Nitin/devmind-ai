package com.devmind.evaluation.internal.report;

import com.devmind.evaluation.internal.domain.MarkdownReport;
import com.devmind.evaluation.internal.domain.RetrievalReport;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a report as {@code <UTC yyyyMMdd-HHmmss>-<config>.json} and {@code .md} (M3 step 5). An existing report is
 * never overwritten: reports are history (ADR-0011).
 */
@Profile("eval")
@Component
public class ReportFiles {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final JsonMapper json;

    public ReportFiles(JsonMapper json) {
        this.json = json.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build();
    }

    /** The files a report was written to. */
    public record Written(Path json, Path markdown) {}

    /**
     * Writes {@code report} to {@code directory}, creating it if needed.
     *
     * @throws UncheckedIOException if a file can't be written, or already exists
     */
    public Written write(Path directory, RetrievalReport report) {
        String base = STAMP.format(report.header().createdAt()) + "-"
                + report.header().configName();
        Path jsonFile = directory.resolve(base + ".json");
        Path markdownFile = directory.resolve(base + ".md");
        try {
            Files.createDirectories(directory);
            Files.writeString(
                    jsonFile,
                    json.writeValueAsString(report) + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW);
            Files.writeString(
                    markdownFile, MarkdownReport.render(report), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't write the report " + base, ex);
        }
        return new Written(jsonFile, markdownFile);
    }
}
