import { Component, computed, input } from '@angular/core';
import type { Analysis, Unknown } from './impact-api';
import { shortKey, shortSha } from './report-view';

/** What each kind of unknown means, before its detail. */
const UNKNOWNS: Readonly<Record<Unknown['kind'], string>> = {
  EXCLUDED_FILES: 'Files left out of the index',
  IMPACT_TRUNCATED: 'Impact traversal stopped at its limits',
  HTTP_MAPPING_NOT_INDEXED: 'HTTP endpoints not linked to their callers',
};

/** What the model's part of the analysis came to. */
const AI: Readonly<Record<NonNullable<Analysis['aiAnalysis']>, string>> = {
  COMPLETED: 'completed',
  SKIPPED: 'skipped (nothing to explain)',
  UNAVAILABLE: 'unavailable: only VERIFIED findings',
};

/**
 * The report's summary (FE-6, presentational): the commits, the counts, and, prominently, what the analysis could
 * not see. A clean report with unknowns is not a clean change.
 */
@Component({
  selector: 'dm-report-summary',
  template: `
    @let a = analysis();
    <dl class="facts">
      <div>
        <dt>Base</dt>
        <dd>
          <code [title]="a.baseRevision">{{ short(a.baseRevision) }}</code>
          @if (a.baseRef !== a.baseRevision) {
            <span class="ref">({{ a.baseRef }})</span>
          }
        </dd>
      </div>
      <div>
        <dt>Head</dt>
        <dd>
          <code [title]="a.headRevision">{{ short(a.headRevision) }}</code>
          @if (a.headRef !== a.headRevision) {
            <span class="ref">({{ a.headRef }})</span>
          }
        </dd>
      </div>
      <div>
        <dt>Files changed</dt>
        <dd>{{ a.files.length }}</dd>
      </div>
      <div>
        <dt>Symbols changed</dt>
        <dd>{{ a.changedSymbols.length }}</dd>
      </div>
      <div>
        <dt>Symbols impacted</dt>
        <dd>{{ a.impactedSymbols }}{{ a.impactTruncated ? '+' : '' }}</dd>
      </div>
      <div>
        <dt>Tests to run</dt>
        <dd>{{ a.recommendedTests.length }}</dd>
      </div>
      <div>
        <dt>Findings</dt>
        <dd>{{ a.findings.verified }} verified, {{ a.findings.inferred }} inferred</dd>
      </div>
      <div>
        <dt>Model</dt>
        <dd>{{ ai() }}</dd>
      </div>
      @if (seconds(); as s) {
        <div>
          <dt>Took</dt>
          <dd>{{ s }}</dd>
        </div>
      }
    </dl>

    <section class="unknowns" aria-labelledby="unknowns-heading">
      <h4 id="unknowns-heading">What this analysis could not see</h4>
      <ul>
        @for (unknown of a.unknowns; track $index) {
          <li>
            <strong>{{ unknownLabel(unknown) }}:</strong> {{ unknown.detail }}
          </li>
        }
        <li>
          <strong>Frontend not analyzed:</strong> only Java sources are parsed. TypeScript, templates, SQL and
          configuration changes don't appear as changed or impacted symbols.
        </li>
      </ul>
    </section>

    @if (a.warnings.length > 0) {
      <section aria-labelledby="warnings-heading">
        <h4 id="warnings-heading">Warnings</h4>
        <ul>
          @for (warning of a.warnings; track $index) {
            <li>{{ warning }}</li>
          }
        </ul>
      </section>
    }

    @if (a.untested.length > 0) {
      <section aria-labelledby="untested-heading">
        <h4 id="untested-heading">Changed, and no test reaches it</h4>
        <ul class="untested">
          @for (key of a.untested; track key) {
            <li>
              <code [title]="key">{{ shortKey(key) }}</code>
            </li>
          }
        </ul>
      </section>
    }

    @if (a.files.length > 0) {
      <details>
        <summary>Files ({{ a.files.length }})</summary>
        <ul class="files">
          @for (file of a.files; track file.path) {
            <li>
              <span class="kind">{{ file.kind.toLowerCase() }}</span>
              <code>{{ file.path }}</code>
              @if (file.previousPath) {
                <span
                  >from <code>{{ file.previousPath }}</code></span
                >
              }
              <span class="hunks">{{ file.hunks }} {{ file.hunks === 1 ? 'hunk' : 'hunks' }}</span>
            </li>
          }
        </ul>
      </details>
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 0.75rem;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(11rem, 1fr));
      gap: 0.5rem 1rem;
      margin: 0;
    }
    dt {
      font-size: 0.8rem;
      opacity: 0.75;
    }
    dd {
      margin: 0;
      font-weight: 600;
    }
    .ref,
    .kind,
    .hunks {
      font-weight: normal;
      font-size: 0.85rem;
      opacity: 0.75;
    }
    h4 {
      margin: 0 0 0.25rem;
    }
    ul {
      margin: 0;
    }
    .unknowns {
      border: 1px solid #b45309;
      border-left-width: 0.35rem;
      background: #fffbeb;
      color: #111827;
      padding: 0.5rem 0.75rem;
      border-radius: 0.25rem;
    }
    code {
      word-break: break-all;
    }
    .files li {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
      align-items: baseline;
    }
  `,
})
export class ReportSummary {
  readonly analysis = input.required<Analysis>();

  protected readonly ai = computed(() => {
    const status = this.analysis().aiAnalysis;
    return status === null || status === undefined ? '—' : AI[status];
  });

  protected readonly seconds = computed(() => {
    const ms = this.analysis().durationMillis;
    return ms === null || ms === undefined ? null : `${(ms / 1000).toFixed(1)} s`;
  });

  protected unknownLabel(unknown: Unknown): string {
    return UNKNOWNS[unknown.kind];
  }

  protected short(sha: string): string {
    return shortSha(sha);
  }

  protected shortKey(key: string): string {
    return shortKey(key);
  }
}
