import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Analysis, ChangedSymbol } from './impact-api';
import { CodeLink, codeLink, shortKey } from './report-view';

/** How each change type reads. */
const CHANGES: Readonly<Record<ChangedSymbol['changeType'], string>> = {
  ADDED: 'added',
  MODIFIED: 'modified',
  DELETED: 'deleted',
  SIGNATURE_CHANGED: 'signature changed',
};

/**
 * The changed symbols (FE-6, presentational), each linked to its lines: in the head revision, or in the base for a
 * deleted one (the API gives the side).
 */
@Component({
  selector: 'dm-changed-symbol-table',
  imports: [RouterLink],
  template: `
    @if (symbols().length === 0) {
      <p class="empty">No Java symbol changed.</p>
    } @else {
      <table>
        <caption class="visually-hidden">
          Changed symbols
        </caption>
        <thead>
          <tr>
            <th scope="col">Symbol</th>
            <th scope="col">Change</th>
            <th scope="col">Kind</th>
            <th scope="col">Lines</th>
          </tr>
        </thead>
        <tbody>
          @for (symbol of symbols(); track symbol.side + symbol.symbolKey) {
            @let link = symbolLink(symbol);
            <tr>
              <th scope="row">
                <a [routerLink]="link.commands" [queryParams]="link.queryParams" [title]="symbol.symbolKey">
                  <code>{{ short(symbol.symbolKey) }}</code>
                </a>
                @if (symbol.test) {
                  <span class="tag">test</span>
                }
                @if (symbol.previousKey) {
                  <div class="previous">
                    was <code>{{ short(symbol.previousKey) }}</code>
                  </div>
                }
              </th>
              <td>{{ change(symbol) }}</td>
              <td>{{ symbol.kind.toLowerCase() }}</td>
              <td>
                <code class="path">{{ symbol.path }}</code>
                {{ symbol.startLine }}–{{ symbol.endLine }} ({{ symbol.side.toLowerCase() }})
              </td>
            </tr>
          }
        </tbody>
      </table>
    }
  `,
  styles: `
    .visually-hidden {
      position: absolute;
      width: 1px;
      height: 1px;
      overflow: hidden;
      clip-path: inset(50%);
      white-space: nowrap;
    }
    table {
      border-collapse: collapse;
      width: 100%;
    }
    th,
    td {
      text-align: left;
      padding: 0.3rem 0.5rem;
      border-bottom: 1px solid var(--p-content-border-color, #ddd);
      vertical-align: top;
    }
    th[scope='row'] {
      font-weight: normal;
    }
    code {
      word-break: break-all;
    }
    .path {
      font-size: 0.85rem;
    }
    .tag {
      margin-left: 0.4rem;
      font-size: 0.75rem;
      border: 1px solid currentColor;
      border-radius: 0.25rem;
      padding: 0 0.25rem;
    }
    .previous {
      font-size: 0.85rem;
      opacity: 0.75;
    }
  `,
})
export class ChangedSymbolTable {
  readonly symbols = input.required<readonly ChangedSymbol[]>();
  readonly projectId = input.required<string>();
  readonly analysis = input.required<Pick<Analysis, 'baseRevision' | 'headRevision'>>();

  protected symbolLink(symbol: ChangedSymbol): CodeLink {
    return codeLink(this.projectId(), this.analysis(), symbol.side, symbol.path, symbol.startLine, symbol.endLine);
  }

  protected change(symbol: ChangedSymbol): string {
    return CHANGES[symbol.changeType];
  }

  protected short(symbolKey: string): string {
    return shortKey(symbolKey);
  }
}
