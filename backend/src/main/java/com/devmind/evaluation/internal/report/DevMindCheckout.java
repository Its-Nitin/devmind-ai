package com.devmind.evaluation.internal.report;

import java.io.IOException;
import java.nio.file.Path;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.errors.RepositoryNotFoundException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Which DevMind code a run used: HEAD of the checkout, and whether it had uncommitted changes (ADR-0011). Read with
 * JGit in-process; no {@code git} CLI (SEC-4).
 */
@Profile("eval")
@Component
public class DevMindCheckout {

    /** The commit recorded when the runner isn't in a Git checkout. */
    public static final String UNKNOWN = "unknown";

    private static final Logger log = LoggerFactory.getLogger(DevMindCheckout.class);

    /**
     * HEAD and its state.
     *
     * @param commit 40 hex characters, or {@link #UNKNOWN}
     * @param dirty whether tracked or untracked (not ignored) files differ from HEAD; true when unknown
     */
    public record State(String commit, boolean dirty) {}

    /** Reads the checkout at {@code root}. */
    public State read(Path root) {
        try (Git git = Git.open(root.toFile())) {
            ObjectId head = git.getRepository().resolve(Constants.HEAD);
            if (head == null) {
                return new State(UNKNOWN, true);
            }
            return new State(head.name(), !git.status().call().isClean());
        } catch (RepositoryNotFoundException ex) {
            log.warn("{} isn't a Git checkout; the report records the DevMind commit as unknown", root);
            return new State(UNKNOWN, true);
        } catch (IOException | GitAPIException ex) {
            log.warn(
                    "Couldn't read the DevMind checkout at {} ({})",
                    root,
                    ex.getClass().getName());
            return new State(UNKNOWN, true);
        }
    }
}
