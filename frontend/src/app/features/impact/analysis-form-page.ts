import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormField, FormRoot, form, maxLength, required, validate } from '@angular/forms/signals';
import { Router, RouterLink } from '@angular/router';
import { ButtonDirective } from 'primeng/button';
import { InputText } from 'primeng/inputtext';
import { ProgressBar } from 'primeng/progressbar';
import { ProgressSpinner } from 'primeng/progressspinner';
import { AnalysisFormStore } from './analysis-form-store';
import { shortSha } from './report-view';

/** What a failed analysis job's error code means for the user; unknown codes fall back to the code itself. */
const FAILURES: Readonly<Record<string, string>> = {
  'analysis-not-found': 'The analysis was removed, together with one of its revisions.',
  'revision-not-found': 'One of the revisions is no longer indexed.',
  'analysis-revision-changed': 'A commit was indexed again since the analysis was queued. Start it again.',
  'analysis-failed': 'The analysis failed with an unexpected error.',
  'lease-lost': 'The analysis worker stopped before finishing.',
};

/**
 * `/projects/:projectId/analyses/new`: pick base and head among the READY revisions (or type any ref the server can
 * resolve), queue the analysis, follow its job, then open the report.
 */
@Component({
  selector: 'dm-analysis-form-page',
  imports: [DatePipe, RouterLink, FormRoot, FormField, ButtonDirective, InputText, ProgressBar, ProgressSpinner],
  template: `
    <nav class="crumbs" aria-label="Breadcrumb">
      <a [routerLink]="['/projects', projectId()]">Project</a>
      <span aria-hidden="true">/</span>
      <span>Analyze a change</span>
    </nav>

    <h2>Analyze a change</h2>
    <p class="hint">
      Compares two indexed revisions: what changed, what depends on it, which tests to run, and the risks. Both
      revisions must be indexed; index a commit from the project page first.
    </p>

    @if (store.loading()) {
      <div class="state" role="status">
        <p-progress-spinner strokeWidth="6" [style]="{ width: '1.5rem', height: '1.5rem' }" aria-hidden="true" />
        <span>Loading the revisions…</span>
      </div>
    } @else if (store.error(); as error) {
      <div class="state" role="alert">
        <span>{{ error }}</span>
        <button pButton type="button" [outlined]="true" (click)="reload()">Try again</button>
      </div>
    } @else {
      @if (store.revisions().length < 2) {
        <p class="state" role="status">
          Fewer than two revisions are indexed. Index the base and head commits on the
          <a [routerLink]="['/projects', projectId()]">project page</a>, or type refs below.
        </p>
      }
      <form [formRoot]="refsForm" class="refs" aria-label="Revisions to compare">
        <div class="field">
          <label for="analysis-base">Base (before the change)</label>
          <input
            pInputText
            id="analysis-base"
            list="analysis-revisions"
            autocomplete="off"
            [formField]="refsForm.base"
            [attr.aria-invalid]="refsForm.base().touched() && refsForm.base().invalid()"
            aria-describedby="analysis-base-errors"
          />
          <div id="analysis-base-errors" class="field-errors">
            @if (refsForm.base().touched()) {
              @for (error of refsForm.base().errors(); track error.kind) {
                <small>{{ error.message }}</small>
              }
            }
          </div>
        </div>
        <div class="field">
          <label for="analysis-head">Head (after the change)</label>
          <input
            pInputText
            id="analysis-head"
            list="analysis-revisions"
            autocomplete="off"
            [formField]="refsForm.head"
            [attr.aria-invalid]="refsForm.head().touched() && refsForm.head().invalid()"
            aria-describedby="analysis-head-errors"
          />
          <div id="analysis-head-errors" class="field-errors">
            @if (refsForm.head().touched()) {
              @for (error of refsForm.head().errors(); track error.kind) {
                <small>{{ error.message }}</small>
              }
            }
          </div>
        </div>
        <datalist id="analysis-revisions">
          @for (revision of store.revisions(); track revision.commitSha) {
            <option [value]="revision.commitSha">
              {{ short(revision.commitSha) }} · indexed {{ revision.readyAt ?? revision.createdAt | date: 'medium' }}
            </option>
          }
        </datalist>
        <div class="actions">
          <button pButton type="submit" [disabled]="store.submitting() || running()">
            {{ store.submitting() ? 'Starting…' : 'Analyze' }}
          </button>
        </div>
      </form>

      @if (store.started(); as started) {
        <div class="job" role="status" aria-live="polite">
          @if (started.job; as job) {
            @switch (job.status) {
              @case ('QUEUED') {
                <span>The analysis is queued…</span>
                <p-progress-bar mode="indeterminate" [style]="{ height: '0.5rem' }" />
              }
              @case ('RUNNING') {
                <span>
                  Analyzing{{ job.progress.phase ? ': ' + job.progress.phase : '' }} ({{ job.progress.done }} /
                  {{ job.progress.total }})
                </span>
                <p-progress-bar [value]="percent()" [showValue]="false" [style]="{ height: '0.5rem' }" />
              }
              @case ('SUCCEEDED') {
                <span>The analysis finished. Opening the report…</span>
              }
              @default {
                <span class="failed">The analysis failed: {{ failure() }}</span>
                <a [routerLink]="['/projects', projectId(), 'analyses', started.analysisId]">Open the report</a>
              }
            }
          } @else if (store.jobLost()) {
            <span>Lost track of the analysis job.</span>
            <a [routerLink]="['/projects', projectId(), 'analyses', started.analysisId]">Open the report</a>
          } @else {
            <span>The analysis is queued…</span>
          }
        </div>
      }
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 0.75rem;
      max-width: 48rem;
    }
    .crumbs,
    .state {
      display: flex;
      gap: 0.5rem;
      align-items: center;
    }
    h2 {
      margin: 0;
    }
    .hint {
      margin: 0;
      opacity: 0.8;
    }
    .refs {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 1rem;
    }
    .field {
      display: grid;
      gap: 0.35rem;
    }
    .field input {
      font-family: monospace;
    }
    .field-errors small {
      color: var(--p-red-600, #b00);
    }
    .actions {
      grid-column: 1 / -1;
    }
    .job {
      display: grid;
      gap: 0.4rem;
    }
    .failed {
      color: var(--p-red-600, #b00);
    }
  `,
})
export class AnalysisFormPage {
  /** Bound from the route (`withComponentInputBinding`). */
  readonly projectId = input.required<string>();

  protected readonly store = inject(AnalysisFormStore);
  readonly #router = inject(Router);

  readonly #draft = signal({ base: '', head: '' });

  protected readonly refsForm = form(
    this.#draft,
    (path) => {
      required(path.base, { message: 'Enter the base commit.' });
      maxLength(path.base, 200, { message: 'Use at most 200 characters.' });
      required(path.head, { message: 'Enter the head commit.' });
      maxLength(path.head, 200, { message: 'Use at most 200 characters.' });
      validate(path.head, ({ value, valueOf }) =>
        value().trim() !== '' && value().trim() === valueOf(path.base).trim()
          ? { kind: 'same-ref', message: 'Pick a head that differs from the base.' }
          : undefined,
      );
    },
    {
      submission: {
        action: async (field) => {
          const { base, head } = field().value();
          await this.store.start(base.trim(), head.trim());
          return undefined;
        },
      },
    },
  );

  /** Whether the analysis just started is still queued or running. */
  protected readonly running = computed(() => {
    const started = this.store.started();
    if (started === null) {
      return false;
    }
    const status = started.job?.status;
    return status === undefined || status === 'QUEUED' || status === 'RUNNING';
  });

  protected readonly percent = computed(() => {
    const progress = this.store.started()?.job?.progress;
    return progress !== undefined && progress.total > 0 ? Math.round((progress.done * 100) / progress.total) : 0;
  });

  protected readonly failure = computed(() => {
    const code = this.store.started()?.job?.errorCode;
    if (code === null || code === undefined) {
      return 'the job was cancelled.';
    }
    return FAILURES[code] ?? `error ${code}.`;
  });

  constructor() {
    effect(() => {
      const projectId = this.projectId();
      untracked(() => void this.store.load(projectId));
    });
    // Offer the newest change by default: the second-newest READY revision as base, the newest as head.
    effect(() => {
      const [head, base] = this.store.revisions();
      untracked(() => {
        const draft = this.#draft();
        if (draft.base === '' && draft.head === '' && head !== undefined && base !== undefined) {
          this.#draft.set({ base: base.commitSha, head: head.commitSha });
        }
      });
    });
    effect(() => {
      const started = this.store.started();
      if (started?.job?.status === 'SUCCEEDED') {
        untracked(() => void this.#router.navigate(['/projects', this.projectId(), 'analyses', started.analysisId]));
      }
    });
  }

  protected reload(): void {
    void this.store.load(this.projectId());
  }

  protected short(sha: string): string {
    return shortSha(sha);
  }
}
