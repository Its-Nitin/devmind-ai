import { Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CodeViewer, LineRange } from '../../shared/code-viewer/code-viewer';
import { citationLabel } from './answer-text';
import type { Citation } from './chat-api';
import type { OpenEvidence } from './chat-store';

/**
 * The evidence of the answer last opened (FE-6, presentational): a list of citations and, for the one picked, exactly
 * the cited lines highlighted in their context, with a deep link into the explorer.
 */
@Component({
  selector: 'dm-evidence-panel',
  imports: [RouterLink, CodeViewer],
  template: `
    <h2 id="evidence-heading">Evidence</h2>
    @if (items().length === 0) {
      <p class="empty">Citations of an answer show up here. Pick one to see the cited lines.</p>
    } @else {
      <ul class="items" aria-labelledby="evidence-heading">
        @for (item of items(); track item.evidenceId) {
          <li>
            <button
              type="button"
              class="item"
              [class.active]="item.evidenceId === open()?.citation?.evidenceId"
              [attr.aria-pressed]="item.evidenceId === open()?.citation?.evidenceId"
              (click)="selectCitation.emit(item)"
            >
              <span class="label">{{ label(item) }}</span>
              @if (item.symbol) {
                <code class="symbol">{{ item.symbol }}</code>
              }
            </button>
          </li>
        }
      </ul>
    }

    @if (open(); as current) {
      <section class="code" aria-label="Cited lines">
        <h3>
          <code>{{ current.citation.path }}</code>
          <span class="lines">lines {{ current.citation.startLine }}–{{ current.citation.endLine }}</span>
        </h3>
        <a
          [routerLink]="['/projects', projectId(), 'revisions', sha()]"
          [queryParams]="{
            path: current.citation.path,
            from: current.citation.startLine,
            to: current.citation.endLine,
          }"
          >Open in explorer</a
        >
        @if (current.loading) {
          <p role="status">Loading the cited lines…</p>
        } @else if (current.slice; as slice) {
          <div class="viewer">
            <dm-code-viewer
              [content]="slice.content"
              [language]="slice.language"
              [firstLine]="slice.from"
              [highlight]="highlight()"
              [label]="'Cited lines of ' + current.citation.path"
            />
          </div>
        } @else if (current.failed) {
          <p role="alert">The cited lines could not be loaded.</p>
        }
      </section>
    }
  `,
  styles: `
    :host {
      display: grid;
      align-content: start;
      gap: 0.75rem;
      min-width: 0;
    }
    h2 {
      font-size: 1rem;
      margin: 0;
    }
    h3 {
      font-size: 0.9rem;
      margin: 0;
      display: flex;
      gap: 0.5rem;
      align-items: baseline;
      word-break: break-all;
    }
    .empty,
    .lines {
      opacity: 0.75;
      font-size: 0.85rem;
    }
    .items {
      list-style: none;
      padding: 0;
      margin: 0;
      display: grid;
      gap: 0.25rem;
      max-height: 14rem;
      overflow: auto;
    }
    .item {
      display: grid;
      width: 100%;
      text-align: left;
      font: inherit;
      font-size: 0.85rem;
      padding: 0.25rem 0.5rem;
      border: 1px solid var(--p-content-border-color, #ddd);
      border-radius: 4px;
      background: transparent;
      cursor: pointer;
    }
    .item.active {
      border-color: var(--p-primary-color, #1d4ed8);
      background: var(--p-primary-50, #eff6ff);
    }
    .item:focus-visible {
      outline: 2px solid var(--p-primary-color, #1d4ed8);
    }
    .label {
      font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
    }
    .symbol {
      font-size: 0.75rem;
      opacity: 0.75;
      word-break: break-all;
    }
    .code {
      display: grid;
      gap: 0.5rem;
    }
    .viewer {
      height: 50vh;
    }
  `,
})
export class EvidencePanel {
  readonly items = input.required<readonly Citation[]>();
  readonly open = input<OpenEvidence | null>(null);
  readonly projectId = input.required<string>();
  /** The full commit SHA the citations belong to. */
  readonly sha = input.required<string>();
  readonly selectCitation = output<Citation>();

  protected readonly highlight = computed<LineRange | null>(() => {
    const citation = this.open()?.citation;
    return citation === undefined ? null : { from: citation.startLine, to: citation.endLine };
  });

  protected label(citation: Citation): string {
    return citationLabel(citation);
  }
}
