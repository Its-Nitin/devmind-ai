import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { Analysis, Finding, Graph, ImpactApi } from './impact-api';
import { groupBySeverity } from './report-view';

/** What the report page shows (FE-10). */
export type ReportState = 'loading' | 'not-found' | 'error' | 'pending' | 'failed' | 'ready';

/** A section loaded after the report: findings and the graph each load, fail and retry on their own. */
export type SectionState = 'idle' | 'loading' | 'error' | 'ready';

/**
 * The report page's state (FE-3). A queued or running analysis is polled until it ends; a SUCCEEDED one then loads
 * its findings and graph. Request failures other than 404 are already toasted by the error interceptor.
 */
@Injectable()
export class ReportStore {
  readonly #api = inject(ImpactApi);
  readonly #destroyRef = inject(DestroyRef);

  readonly #state = signal<ReportState>('loading');
  readonly #analysis = signal<Analysis | null>(null);
  readonly #findings = signal<readonly Finding[]>([]);
  readonly #findingsState = signal<SectionState>('idle');
  readonly #graph = signal<Graph | null>(null);
  readonly #graphState = signal<SectionState>('idle');
  #analysisId = '';
  #polling: Subscription | null = null;

  readonly state = this.#state.asReadonly();
  readonly analysis = this.#analysis.asReadonly();
  readonly findings = this.#findings.asReadonly();
  readonly findingsState = this.#findingsState.asReadonly();
  readonly findingGroups = computed(() => groupBySeverity(this.#findings()));
  readonly graph = this.#graph.asReadonly();
  readonly graphState = this.#graphState.asReadonly();

  /** Opens the analysis, polling it while it's queued or running. */
  open(analysisId: string): void {
    this.#analysisId = analysisId;
    this.#polling?.unsubscribe();
    this.#state.set('loading');
    this.#analysis.set(null);
    this.#findings.set([]);
    this.#findingsState.set('idle');
    this.#graph.set(null);
    this.#graphState.set('idle');
    this.#polling = this.#api
      .pollAnalysis(analysisId)
      .pipe(takeUntilDestroyed(this.#destroyRef))
      .subscribe({
        next: (analysis) => {
          this.#analysis.set(analysis);
          switch (analysis.status) {
            case 'SUCCEEDED':
              this.#state.set('ready');
              void this.loadFindings();
              void this.loadGraph();
              break;
            case 'FAILED':
              this.#state.set('failed');
              break;
            default:
              this.#state.set('pending');
          }
        },
        error: (error: unknown) => {
          this.#state.set(error instanceof HttpErrorResponse && error.status === 404 ? 'not-found' : 'error');
        },
      });
  }

  async loadFindings(): Promise<void> {
    this.#findingsState.set('loading');
    try {
      this.#findings.set(await this.#api.getFindings(this.#analysisId));
      this.#findingsState.set('ready');
    } catch {
      this.#findingsState.set('error');
    }
  }

  async loadGraph(): Promise<void> {
    this.#graphState.set('loading');
    try {
      this.#graph.set(await this.#api.getGraph(this.#analysisId));
      this.#graphState.set('ready');
    } catch {
      this.#graphState.set('error');
    }
  }
}
