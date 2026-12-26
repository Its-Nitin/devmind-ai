import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Analysis, RecommendedTest, TestReason } from './impact-api';
import { CodeLink, codeLink, shortKey } from './report-view';

/** How each reason reads before its details. */
const REASONS: Readonly<Record<TestReason['kind'], string>> = {
  CHANGED_TEST: 'The test itself changed',
  REACHES: 'Reaches a changed symbol',
  NAMING_CONVENTION: 'Named after a changed type',
};

/**
 * The tests to run (FE-6, presentational), strongest first as the API orders them. Each links to its lines in head
 * and expands to every reason, with the path from the test to the change for REACHES (`Test#t() -CALLS-> …`).
 */
@Component({
  selector: 'dm-recommended-test-list',
  imports: [RouterLink],
  template: `
    @if (tests().length === 0) {
      <p class="empty">No test is known to exercise this change.</p>
    } @else {
      <ul class="tests">
        @for (test of tests(); track test.testSymbolKey) {
          @let link = testLink(test);
          <li>
            <div class="head">
              <span class="confidence">{{ test.confidence }}</span>
              <a [routerLink]="link.commands" [queryParams]="link.queryParams" [title]="test.testSymbolKey">
                <code>{{ short(test.testSymbolKey) }}</code>
              </a>
              @if (test.granularity === 'CLASS') {
                <span class="granularity">whole class</span>
              }
            </div>
            <details>
              <summary>
                Why: {{ reasonLabel(test.reasons[0]) }}
                @if (test.reasons.length > 1) {
                  (and {{ test.reasons.length - 1 }} more)
                }
              </summary>
              <ol class="reasons">
                @for (reason of test.reasons; track $index) {
                  <li>
                    <span>{{ reasonLabel(reason) }}, confidence {{ reason.confidence.toLowerCase() }}:</span>
                    <code class="path">{{ reason.description }}</code>
                  </li>
                }
              </ol>
            </details>
          </li>
        }
      </ul>
    }
  `,
  styles: `
    .tests {
      list-style: none;
      padding: 0;
      margin: 0;
      display: grid;
      gap: 0.5rem;
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      align-items: baseline;
    }
    .confidence {
      font-size: 0.75rem;
      font-weight: 600;
      border: 1px solid currentColor;
      border-radius: 0.25rem;
      padding: 0 0.3rem;
      min-width: 4.5rem;
      text-align: center;
    }
    .granularity {
      font-size: 0.85rem;
      opacity: 0.75;
    }
    summary {
      cursor: pointer;
      font-size: 0.9rem;
    }
    .reasons {
      margin: 0.25rem 0;
      display: grid;
      gap: 0.25rem;
    }
    .path {
      display: block;
      white-space: pre-wrap;
      word-break: break-all;
      font-size: 0.85rem;
    }
  `,
})
export class RecommendedTestList {
  readonly tests = input.required<readonly RecommendedTest[]>();
  readonly projectId = input.required<string>();
  readonly analysis = input.required<Pick<Analysis, 'baseRevision' | 'headRevision'>>();

  /** Recommended tests run against head, so their lines are head's. */
  protected testLink(test: RecommendedTest): CodeLink {
    return codeLink(this.projectId(), this.analysis(), 'HEAD', test.path, test.startLine, test.endLine);
  }

  protected reasonLabel(reason: TestReason | undefined): string {
    return reason === undefined ? 'no reason given' : REASONS[reason.kind];
  }

  protected short(symbolKey: string): string {
    return shortKey(symbolKey);
  }
}
