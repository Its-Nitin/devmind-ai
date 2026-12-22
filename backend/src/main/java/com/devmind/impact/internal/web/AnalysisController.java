package com.devmind.impact.internal.web;

import com.devmind.identity.CurrentUser;
import com.devmind.impact.AnalysisId;
import com.devmind.impact.AnalysisRef;
import com.devmind.impact.internal.application.AnalysisService;
import com.devmind.impact.internal.domain.Basis;
import com.devmind.impact.internal.domain.Severity;
import com.devmind.impact.internal.web.AnalysisResponses.AnalysisFindingResponse;
import com.devmind.impact.internal.web.AnalysisResponses.AnalysisGraphResponse;
import com.devmind.impact.internal.web.AnalysisResponses.AnalysisResponse;
import com.devmind.impact.internal.web.AnalysisResponses.AnalysisStartedResponse;
import com.devmind.project.ProjectId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

/** Change-impact analyses (M5 step 9; ARCH-9: validate, call one service method, map). */
@RestController
@Tag(name = "Impact")
class AnalysisController {

    private static final String NOT_FOUND = "No such analysis, or not yours (code: analysis-not-found)";

    private final AnalysisService analyses;
    private final CurrentUser currentUser;

    AnalysisController(AnalysisService analyses, CurrentUser currentUser) {
        this.analyses = analyses;
        this.currentUser = currentUser;
    }

    /**
     * @param baseRef the commit before the change: a SHA, or a prefix of at least 7 characters
     * @param headRef the commit after it
     */
    record StartAnalysisRequest(
            @NotBlank @Size(max = 200) String baseRef,
            @NotBlank @Size(max = 200) String headRef) {}

    @PostMapping("/api/projects/{projectId}/analyses")
    @Operation(
            summary = "Analyze the change between two indexed revisions",
            description = "Queues an analysis of base…head: changed symbols, what depends on them, the tests to run, "
                    + "and VERIFIED and INFERRED findings. Both revisions must be indexed (READY); this never "
                    + "starts indexing. Asking again for the same pair returns the same analysis while its job "
                    + "is queued, running or done.")
    @ApiResponse(
            responseCode = "202",
            description = "Queued, or already queued or done for this pair",
            headers =
                    @Header(
                            name = "Location",
                            description = "Path of the job to poll",
                            schema = @Schema(type = "string", format = "uri-reference")))
    @ApiResponse(
            responseCode = "404",
            description = "No such project or revision (code: project-not-found, " + "revision-not-found)")
    @ApiResponse(
            responseCode = "409",
            description = "A revision can't be analyzed as it is (code: revision-not-ready, revision-ambiguous, "
                    + "revision-outdated)")
    ResponseEntity<AnalysisStartedResponse> startAnalysis(
            @PathVariable UUID projectId, @Valid @RequestBody StartAnalysisRequest request) {
        AnalysisRef analysis =
                analyses.submit(currentUser.id(), new ProjectId(projectId), request.baseRef(), request.headRef());
        URI location = UriComponentsBuilder.fromPath("/api/jobs/{jobId}")
                .buildAndExpand(analysis.jobId().value())
                .toUri();
        return ResponseEntity.accepted()
                .location(location)
                .body(new AnalysisStartedResponse(
                        analysis.id().value(), analysis.jobId().value(), analysis.status()));
    }

    @GetMapping("/api/analyses/{analysisId}")
    @Operation(
            summary = "Get an analysis and its report",
            description = "Status, changed symbols, recommended tests, unknowns and warnings. The report's lists are "
                    + "empty until the analysis has SUCCEEDED; findings and the graph have their own endpoints.")
    @ApiResponse(responseCode = "404", description = NOT_FOUND)
    AnalysisResponse getAnalysis(@PathVariable UUID analysisId) {
        return AnalysisResponse.of(analyses.report(currentUser.id(), new AnalysisId(analysisId)));
    }

    @GetMapping("/api/analyses/{analysisId}/findings")
    @Operation(
            summary = "List an analysis's findings",
            description = "VERIFIED findings rule by rule, then INFERRED ones by severity. An analysis has a "
                    + "bounded number of findings, so the list isn't paged.")
    @ApiResponse(responseCode = "404", description = NOT_FOUND)
    List<AnalysisFindingResponse> getFindings(
            @PathVariable UUID analysisId,
            @Parameter(description = "Only VERIFIED or only INFERRED findings")
                    @RequestParam(required = false)
                    @Nullable
                    Basis basis,
            @Parameter(description = "Only findings of this severity") @RequestParam(required = false) @Nullable
                    Severity severity) {
        return analyses.findings(currentUser.id(), new AnalysisId(analysisId), basis, severity).stream()
                .map(AnalysisFindingResponse::of)
                .toList();
    }

    @GetMapping("/api/analyses/{analysisId}/graph")
    @Operation(
            summary = "Get an analysis's impact graph",
            description = "The changed symbols, then what depends on them nearest first, with the index edges of "
                    + "their impact paths. Capped at devmind.impact.graph-max-nodes nodes (150); truncated is true "
                    + "when nodes were left out.")
    @ApiResponse(responseCode = "404", description = NOT_FOUND)
    AnalysisGraphResponse getGraph(@PathVariable UUID analysisId) {
        return AnalysisGraphResponse.of(analyses.graph(currentUser.id(), new AnalysisId(analysisId)));
    }
}
