import { Component, effect, inject, input, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { ButtonDirective } from 'primeng/button';
import { ProgressSpinner } from 'primeng/progressspinner';
import { ChangedSymbolTable } from './changed-symbol-table';
import { FindingList } from './finding-list';
import type { GraphNode } from './impact-api';
import { ImpactGraph } from './impact-graph';
import { RecommendedTestList } from './recommended-test-list';
import { ReportStore } from './report-store';
import { ReportSummary } from './report-summary';
import { codeLink, shortSha } from './report-view';

/**
 * `/projects/:projectId/analyses/:analysisId`: the change-impact report. Summary, changed symbols, findings, tests to
 * run and the impact graph; every symbol links to its lines in the base or head revision's explorer.
 */
@Component({
  selector: 'dm-report-page',
  imports: [
    RouterLink,
    ButtonDirective,
    ProgressSpinner,
    ReportSummary,
    ChangedSymbolTable,
    FindingList,
    RecommendedTestList,
    ImpactGraph,
  ],
  template: `
    <nav class="crumbs" aria-label="Breadcrumb">
      <a [routerLink]="['/projects', projectId()]">Project</a>
      <span aria-hidden="true">/</span>
      <span>Analysis</span>
      @if (store.analysis(); as a) {
        <code>{{ short(a.baseRevision) }}…{{ short(a.headRevision) }}</code>
      }
      <a class="new" [routerLink]="['/projects', projectId(), 'analyses', 'new']">Analyze another change</a>
    </nav>

    @switch (store.state()) {
      @case ('loading') {
        <div class="state" role="status">
          <p-progress-spinner strokeWidth="6" [style]="{ width: '1.5rem', height: '1.5rem' }" aria-hidden="true" />
          <span>Loading the analysis…</span>
        </div>
      }
      @case ('pending') {
        <div class="state" role="status" aria-live="polite">
          <p-progress-spinner strokeWidth="6" [style]="{ width: '1.5rem', height: '1.5rem' }" aria-hidden="true" />
          <span
            >The analysis is {{ store.analysis()?.status === 'RUNNING' ? 'running' : 'queued' }}. The report shows up
            when it’s done.</span
          >
        </div>
      }
      @case ('not-found') {
        <p class="state" role="alert">This analysis doesn’t exist, or isn’t yours.</p>
      }
      @case ('failed') {
        <p class="state" role="alert">
          The analysis failed.
          <a [routerLink]="['/projects', projectId(), 'analyses', 'new']">Start it again</a>.
        </p>
      }
      @case ('error') {
        <div class="state" role="alert">
          <span>The analysis could not be loaded.</span>
          <button pButton type="button" [outlined]="true" (click)="retry()">Try again</button>
        </div>
      }
      @default {
        @if (store.analysis(); as a) {
          <section aria-labelledby="summary-heading">
            <h3 id="summary-heading">Summary</h3>
            <dm-report-summary [analysis]="a" />
          </section>

          <section aria-labelledby="changed-heading">
            <h3 id="changed-heading">Changed symbols</h3>
            <dm-changed-symbol-table [symbols]="a.changedSymbols" [projectId]="projectId()" [analysis]="a" />
          </section>

          <section aria-labelledby="findings-heading">
            <h3 id="findings-heading">Findings</h3>
            <p class="hint">
              VERIFIED findings come from deterministic rules over the code; INFERRED ones from the model, and need a
              check.
            </p>
            @switch (store.findingsState()) {
              @case ('ready') {
                <dm-finding-list [groups]="store.findingGroups()" [projectId]="projectId()" [analysis]="a" />
              }
              @case ('error') {
                <div class="state" role="alert">
                  <span>The findings could not be loaded.</span>
                  <button pButton type="button" [outlined]="true" (click)="store.loadFindings()">Try again</button>
                </div>
              }
              @default {
                <p class="state" role="status">Loading the findings…</p>
              }
            }
          </section>

          <section aria-labelledby="tests-heading">
            <h3 id="tests-heading">Tests to run</h3>
            <dm-recommended-test-list [tests]="a.recommendedTests" [projectId]="projectId()" [analysis]="a" />
          </section>

          <section aria-labelledby="graph-heading">
            <h3 id="graph-heading">Impact graph</h3>
            @switch (store.graphState()) {
              @case ('ready') {
                @if (store.graph(); as graph) {
                  <dm-impact-graph [graph]="graph" (openNode)="openNode($event)" />
                }
              }
              @case ('error') {
                <div class="state" role="alert">
                  <span>The graph could not be loaded.</span>
                  <button pButton type="button" [outlined]="true" (click)="store.loadGraph()">Try again</button>
                </div>
              }
              @default {
                <p class="state" role="status">Loading the graph…</p>
              }
            }
          </section>
        }
      }
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 1.25rem;
    }
    .crumbs {
      display: flex;
      gap: 0.5rem;
      align-items: center;
    }
    .new {
      margin-left: auto;
    }
    .state {
      display: flex;
      gap: 0.75rem;
      align-items: center;
    }
    section {
      display: grid;
      gap: 0.5rem;
    }
    h3 {
      margin: 0;
    }
    .hint {
      margin: 0;
      font-size: 0.9rem;
      opacity: 0.8;
    }
  `,
})
export class ReportPage {
  // Route parameters, bound by the router (withComponentInputBinding).
  readonly projectId = input.required<string>();
  readonly analysisId = input.required<string>();

  protected readonly store = inject(ReportStore);
  readonly #router = inject(Router);

  constructor() {
    effect(() => {
      const analysisId = this.analysisId();
      untracked(() => {
        this.store.open(analysisId);
      });
    });
  }

  protected retry(): void {
    this.store.open(this.analysisId());
  }

  protected openNode(node: GraphNode): void {
    const analysis = this.store.analysis();
    if (analysis !== null) {
      const link = codeLink(this.projectId(), analysis, node.side, node.path, node.startLine, node.endLine);
      void this.#router.navigate(link.commands, { queryParams: link.queryParams });
    }
  }

  protected short(sha: string): string {
    return shortSha(sha);
  }
}
