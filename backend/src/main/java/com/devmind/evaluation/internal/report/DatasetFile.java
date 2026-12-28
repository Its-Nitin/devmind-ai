package com.devmind.evaluation.internal.report;

import com.devmind.evaluation.internal.domain.Dataset;
import com.devmind.evaluation.internal.domain.ImpactDataset;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads a dataset file: its YAML, and the SHA-256 of its bytes that reports record (ADR-0011). */
@Profile("eval")
@Component
public class DatasetFile {

    /** Unknown keys fail, so a misspelt {@code mustAbstian} can't silently default to false. */
    private final YAMLMapper yaml = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    /**
     * A dataset and the hash of the bytes it was read from.
     *
     * @param sha256 64 lowercase hex characters
     */
    public record Loaded(Dataset dataset, String sha256) {}

    /**
     * An impact dataset and the hash of the bytes it was read from.
     *
     * @param sha256 64 lowercase hex characters
     */
    public record LoadedImpact(ImpactDataset dataset, String sha256) {}

    /**
     * Reads and parses {@code path}; doesn't validate the content (see {@code DatasetValidator}).
     *
     * @throws UncheckedIOException if the file can't be read
     * @throws tools.jackson.core.JacksonException if it isn't a dataset in YAML
     */
    public Loaded read(Path path) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't read the dataset " + path, ex);
        }
        return new Loaded(yaml.readValue(bytes, Dataset.class), sha256(bytes));
    }

    /**
     * Reads and parses an impact dataset (M5 step 12); doesn't validate the content (see {@code
     * ImpactDatasetValidator}).
     *
     * @throws UncheckedIOException if the file can't be read
     * @throws tools.jackson.core.JacksonException if it isn't an impact dataset in YAML
     */
    public LoadedImpact readImpact(Path path) {
        byte[] bytes = bytes(path);
        return new LoadedImpact(yaml.readValue(bytes, ImpactDataset.class), sha256(bytes));
    }

    private static byte[] bytes(Path path) {
        try {
            return Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new UncheckedIOException("Can't read the dataset " + path, ex);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("every Java platform must support SHA-256", ex);
        }
    }
}
