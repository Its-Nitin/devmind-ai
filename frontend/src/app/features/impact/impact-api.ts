import { HttpClient, HttpContext } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, firstValueFrom, switchMap, takeWhile, timer } from 'rxjs';
import type { components } from '../../core/api/schema';
import { LOCALLY_HANDLED_STATUSES } from '../../core/http/error-interceptor';

export type Revision = components['schemas']['RevisionResponse'];
export type RevisionPage = components['schemas']['PagedModelRevisionResponse'];
export type Job = components['schemas']['JobResponse'];
export type AnalysisStarted = components['schemas']['AnalysisStartedResponse'];
export type Analysis = components['schemas']['AnalysisResponse'];
export type AnalysisStatus = Analysis['status'];
export type ChangedSymbol = components['schemas']['ChangedSymbolResponse'];
export type RecommendedTest = components['schemas']['RecommendedTestResponse'];
export type TestReason = components['schemas']['TestReasonResponse'];
export type Unknown = components['schemas']['UnknownResponse'];
export type Finding = components['schemas']['AnalysisFindingResponse'];
export type FindingEvidence = components['schemas']['FindingEvidenceResponse'];
export type Severity = Finding['severity'];
export type Basis = Finding['basis'];
export type Graph = components['schemas']['AnalysisGraphResponse'];
export type GraphNode = components['schemas']['GraphNodeResponse'];
export type GraphEdge = components['schemas']['GraphEdgeResponse'];
export type Side = GraphNode['side'];
export type SymbolKind = GraphNode['kind'];
export type Provenance = GraphEdge['provenance'];

/** How often a queued or running analysis (or its job) is polled. */
export const POLL_INTERVAL_MS = 1500;

/** A job in one of these states won't change again. */
export function isTerminalJob(status: Job['status']): boolean {
  return status === 'SUCCEEDED' || status === 'FAILED' || status === 'CANCELLED';
}

/** An analysis in one of these states won't change again. */
export function isTerminalAnalysis(status: AnalysisStatus): boolean {
  return status === 'SUCCEEDED' || status === 'FAILED';
}

/** A missing (or someone else's) analysis answers 404, which the report shows as a state of its own. */
const ANALYSIS_STATES = new HttpContext().set(LOCALLY_HANDLED_STATUSES, [404]);

/** The change-impact endpoints (FE-8), typed from the contract (FE-7). */
@Injectable()
export class ImpactApi {
  readonly #http = inject(HttpClient);

  /** The newest revisions first; the analysis form offers the READY ones. */
  listRevisions(projectId: string): Promise<RevisionPage> {
    return firstValueFrom(
      this.#http.get<RevisionPage>(`/api/projects/${projectId}/revisions`, { params: { size: 100 } }),
    );
  }

  /** Queues an analysis of base…head; asking again for the same pair returns the same analysis. */
  startAnalysis(projectId: string, baseRef: string, headRef: string): Promise<AnalysisStarted> {
    return firstValueFrom(
      this.#http.post<AnalysisStarted>(`/api/projects/${projectId}/analyses`, { baseRef, headRef }),
    );
  }

  /** The job, now and every {@link POLL_INTERVAL_MS} until it ends; the terminal state is the last value. */
  pollJob(jobId: string): Observable<Job> {
    return timer(0, POLL_INTERVAL_MS).pipe(
      switchMap(() => this.#http.get<Job>(`/api/jobs/${jobId}`)),
      takeWhile((job) => !isTerminalJob(job.status), true),
    );
  }

  /** The analysis and its report; 404 is left to the caller (not toasted). */
  getAnalysis(analysisId: string): Promise<Analysis> {
    return firstValueFrom(this.#http.get<Analysis>(`/api/analyses/${analysisId}`, { context: ANALYSIS_STATES }));
  }

  /** The analysis, now and every {@link POLL_INTERVAL_MS} until it has SUCCEEDED or FAILED. */
  pollAnalysis(analysisId: string): Observable<Analysis> {
    return timer(0, POLL_INTERVAL_MS).pipe(
      switchMap(() => this.#http.get<Analysis>(`/api/analyses/${analysisId}`, { context: ANALYSIS_STATES })),
      takeWhile((analysis) => !isTerminalAnalysis(analysis.status), true),
    );
  }

  getFindings(analysisId: string): Promise<Finding[]> {
    return firstValueFrom(this.#http.get<Finding[]>(`/api/analyses/${analysisId}/findings`));
  }

  getGraph(analysisId: string): Promise<Graph> {
    return firstValueFrom(this.#http.get<Graph>(`/api/analyses/${analysisId}/graph`));
  }
}
