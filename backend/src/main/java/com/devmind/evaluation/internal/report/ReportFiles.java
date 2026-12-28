package com.devmind.evaluation.internal.report;

import com.devmind.evaluation.internal.domain.ImpactMarkdownReport;
import com.devmind.evaluation.internal.domain.ImpactReport;
import com.devmind.evaluation.internal.domain.ImpactReviewFile;
import com.devmind.evaluation.internal.domain.MarkdownReport;
import com.devmind.evaluation.internal.domain.QaMarkdownReport;
import com.devmind.evaluation.internal.domain.QaReport;
import com.devmind.evaluation.internal.domain.RetrievalReport;
import com.devmind.evaluation.internal.domain.ReviewFile;
import com.devmind.impact.AnalysisReportView;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

/**
 * Writes a report as {@code <UTC yyyyMMdd-HHmmss>-<config>.json} and {@code .md} (M3 step 5), and a QA report's
 * review file next to them as {@code .review.yaml} (M4 step 8). An existing file is never overwritten: reports are
 * history (ADR-0011), and a review file may hold an hour of scoring.
 */
@Profile("eval")
@Component
public class ReportFiles {

    /** Suffix of a QA report's review file. */
    public static final String REVIEW_SUFFIX = ".review.yaml";

    /** Suffix of the review summary written next to it. */
    public static final String REVIEW_SUMMARY_SUFFIX = ".review.md";

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final JsonMapper json;

    /** Unknown keys fail, so a misspelt {@code factaul} can't silently count as not reviewed. */
    private final YAMLMapper yaml = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
            .build();

    public ReportFiles(JsonMapper json) {
        this.json = json.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build();
    }

    /**
     * The files a report was written to.
     *
     * @param review the review file to fill in; null for a retrieval report
     */
    public record Written(
            Path json, Path markdown, @Nullable Path review) {}

    /**
     * Writes {@code report} to {@code directory}, creating it if needed.
     *
     * @throws UncheckedIOException if a file can't be written, or already exists
     */
    public Written write(Path directory, RetrievalReport report) {
        String base = base(report.header().createdAt(), report.header().configName());
        return write(directory, base, report, MarkdownReport.render(report), null);
    }

    /**
     * Writes {@code report}, and a review file with every answered question and empty scores, to {@code directory}.
     *
     * @throws UncheckedIOException if a file can't be written, or already exists
     */
    public Written write(Path directory, QaReport report) {
        String base = base(report.header().createdAt(), report.header().configName());
        ReviewFile review = ReviewFile.skeleton(base + ".json", report);
        return write(directory, base, report, QaMarkdownReport.render(report), review);
    }

    /**
     * Writes an impact {@code report}, and a review file with every finding of {@code findingsByCase} and empty
     * answers, to {@code directory} (M5 step 12).
     *
     * @throws UncheckedIOException if a file can't be written, or already exists
     */
    public Written write(
            Path directory, ImpactReport report, Map<String, List<AnalysisReportView.Finding>> findingsByCase) {
        String base = base(report.header().createdAt(), report.header().configName());
        ImpactReviewFile review = ImpactReviewFile.skeleton(base + ".json", findingsByCase);
        return write(directory, base, report, ImpactMarkdownReport.render(report), review);
    }

    /**
     * Reads an impact review file.
     *
     * @throws UncheckedIOException if it can't be read
     * @throws tools.jackson.core.JacksonException if it isn't an impact review file in YAML
     */
    public ImpactReviewFile readImpactReview(Path file) {
        try {
            return yaml.readValue(Files.readString(file, StandardCharsets.UTF_8), ImpactReviewFile.class);
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't read the review file " + file, ex);
        }
    }

    /**
     * Reads a review file.
     *
     * @throws UncheckedIOException if it can't be read
     * @throws tools.jackson.core.JacksonException if it isn't a review file in YAML
     */
    public ReviewFile readReview(Path file) {
        try {
            return yaml.readValue(Files.readString(file, StandardCharsets.UTF_8), ReviewFile.class);
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't read the review file " + file, ex);
        }
    }

    /**
     * Reads a JSON report as a tree.
     *
     * @throws UncheckedIOException if it can't be read
     */
    public JsonNode readReport(Path file) {
        try {
            return json.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't read the report " + file, ex);
        }
    }

    /**
     * Writes {@code markdown} as a new file.
     *
     * @throws UncheckedIOException if it can't be written, or already exists
     */
    public void writeNew(Path file, String markdown) {
        try {
            Files.writeString(file, markdown, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't write " + file, ex);
        }
    }

    private Written write(Path directory, String base, Object report, String markdown, @Nullable Object review) {
        Path jsonFile = directory.resolve(base + ".json");
        Path markdownFile = directory.resolve(base + ".md");
        Path reviewFile = review == null ? null : directory.resolve(base + REVIEW_SUFFIX);
        try {
            Files.createDirectories(directory);
            Files.writeString(
                    jsonFile,
                    json.writeValueAsString(report) + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW);
            Files.writeString(markdownFile, markdown, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            if (reviewFile != null) {
                Files.writeString(
                        reviewFile,
                        yaml.writeValueAsString(review),
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE_NEW);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't write the report " + base, ex);
        }
        return new Written(jsonFile, markdownFile, reviewFile);
    }

    private static String base(Instant createdAt, String configName) {
        return STAMP.format(createdAt) + "-" + configName;
    }
}
