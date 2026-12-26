import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { ImpactApi, Job, Revision } from './impact-api';

/** An analysis started from the form, and the latest state of its job (`null` until the first poll answers). */
export interface StartedAnalysis {
  readonly analysisId: string;
  readonly job: Job | null;
}

/**
 * The analysis form's state (FE-3): the project's READY revisions to pick from, and the analysis being watched. A
 * failed submit (409 revision-not-ready, 404, ...) is toasted by the error interceptor with the server's reason.
 */
@Injectable()
export class AnalysisFormStore {
  readonly #api = inject(ImpactApi);
  readonly #destroyRef = inject(DestroyRef);

  readonly #revisions = signal<readonly Revision[]>([]);
  readonly #loading = signal(false);
  readonly #error = signal<string | null>(null);
  readonly #submitting = signal(false);
  readonly #started = signal<StartedAnalysis | null>(null);
  readonly #jobLost = signal(false);
  #projectId = '';
  #polling: Subscription | null = null;

  /** READY revisions, newest first: only those can be analyzed. */
  readonly revisions = computed(() => this.#revisions().filter((revision) => revision.status === 'READY'));
  readonly loading = this.#loading.asReadonly();
  readonly error = this.#error.asReadonly();
  readonly submitting = this.#submitting.asReadonly();
  readonly started = this.#started.asReadonly();
  /** Whether polling the job failed, so its progress is no longer known (the report still is). */
  readonly jobLost = this.#jobLost.asReadonly();

  async load(projectId: string): Promise<void> {
    this.#projectId = projectId;
    this.#loading.set(true);
    this.#error.set(null);
    try {
      this.#revisions.set((await this.#api.listRevisions(projectId)).content);
    } catch {
      this.#error.set('The revisions of this project could not be loaded.');
    } finally {
      this.#loading.set(false);
    }
  }

  /** Queues the analysis of base…head and watches its job; resolves `true` once it's queued. */
  async start(baseRef: string, headRef: string): Promise<boolean> {
    this.#submitting.set(true);
    try {
      const { analysisId, jobId } = await this.#api.startAnalysis(this.#projectId, baseRef, headRef);
      this.#watch(analysisId, jobId);
      return true;
    } catch {
      return false; // toasted
    } finally {
      this.#submitting.set(false);
    }
  }

  #watch(analysisId: string, jobId: string): void {
    this.#polling?.unsubscribe();
    this.#started.set({ analysisId, job: null });
    this.#jobLost.set(false);
    this.#polling = this.#api
      .pollJob(jobId)
      .pipe(takeUntilDestroyed(this.#destroyRef))
      .subscribe({
        next: (job) => {
          this.#started.set({ analysisId, job });
        },
        error: () => {
          this.#jobLost.set(true);
        },
      });
  }
}
