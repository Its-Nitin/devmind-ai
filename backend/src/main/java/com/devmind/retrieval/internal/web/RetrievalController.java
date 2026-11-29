package com.devmind.retrieval.internal.web;

import com.devmind.identity.CurrentUser;
import com.devmind.project.ProjectId;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.application.RetrievalDebugService;
import com.devmind.retrieval.internal.web.RetrievalResponses.RetrieveResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The retrieval debug endpoint (M3 step 4; ARCH-9: validate, call one service method, map). A read, but a POST: the
 * question is free text that doesn't belong in a URL or access log. Rate limits come in M6 (SEC-8).
 */
@RestController
@Tag(name = "Retrieval")
class RetrievalController {

    /** A full commit SHA, or a prefix of at least 7 characters. */
    private static final String SHA = "^[0-9a-f]{7,40}$";

    private final RetrievalDebugService retrieval;
    private final CurrentUser currentUser;

    RetrievalController(RetrievalDebugService retrieval, CurrentUser currentUser) {
        this.retrieval = retrieval;
        this.currentUser = currentUser;
    }

    /**
     * @param question the question, as a user would ask it
     * @param revision the commit to search: a full SHA, or a unique prefix of at least 7 characters
     * @param retrievers the retrievers to run; all configured ones when omitted
     */
    record RetrieveRequest(
            @NotBlank @Size(max = 2000) String question,
            @NotNull @Pattern(regexp = SHA) String revision,

            @Schema(nullable = true) @Nullable @Size(min = 1, max = 3)
            Set<@NotNull RetrieverName> retrievers) {}

    @PostMapping("/api/projects/{projectId}/retrieve")
    @Operation(
            summary = "Retrieve evidence for a question (debug)",
            description = "Runs hybrid retrieval on one indexed revision and returns the packed evidence with each "
                    + "retriever's ranks and timings. No model answers anything: this shows what a model would be "
                    + "given.")
    @ApiResponse(responseCode = "404", description = "No such project, or no such revision (code: revision-not-found)")
    @ApiResponse(
            responseCode = "409",
            description = "The revision isn't READY (code: revision-not-ready), the prefix matches several commits "
                    + "(code: revision-ambiguous), or it was indexed with another embedding model "
                    + "(code: revision-outdated)")
    @ApiResponse(
            responseCode = "503",
            description = "The embedding model can't be reached right now (code: embedding-unavailable, "
                    + "embedding-model-not-found)")
    RetrieveResponse retrieve(@PathVariable UUID projectId, @Valid @RequestBody RetrieveRequest request) {
        return RetrieveResponse.of(retrieval.retrieve(
                currentUser.id(),
                new ProjectId(projectId),
                request.revision(),
                request.question(),
                request.retrievers()));
    }
}
