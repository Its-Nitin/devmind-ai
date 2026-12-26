import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BasisBadge } from './basis-badge';
import type { Analysis, FindingEvidence } from './impact-api';
import { CodeLink, FindingGroup, codeLink, shortKey } from './report-view';

/** How a finding's category reads. */
const CATEGORIES: Readonly<Record<string, string>> = {
  API_COMPATIBILITY: 'API compatibility',
  BROKEN_REFERENCE: 'Broken reference',
  TEST_GAP: 'Test gap',
  SECURITY: 'Security',
  DATA_INTEGRITY: 'Data integrity',
  API_CONTRACT: 'API contract',
  BLAST_RADIUS: 'Blast radius',
};

/**
 * Findings grouped by severity (FE-6, presentational). Each shows its VERIFIED/INFERRED badge, and expands to its
 * rationale, the checks it suggests, and links to its evidence lines.
 */
@Component({
  selector: 'dm-finding-list',
  imports: [RouterLink, BasisBadge],
  template: `
    @for (group of groups(); track group.severity) {
      <section class="group" [attr.aria-labelledby]="'severity-' + group.severity">
        <h4 [id]="'severity-' + group.severity">{{ severityLabel(group.severity) }} ({{ group.findings.length }})</h4>
        <ul class="findings">
          @for (finding of group.findings; track $index) {
            <li>
              <details>
                <summary>
                  <dm-basis-badge [basis]="finding.basis" />
                  <span class="category">{{ category(finding.category) }}</span>
                  <span class="title">{{ finding.title }}</span>
                  <span class="confidence">confidence {{ finding.confidence.toLowerCase() }}</span>
                </summary>
                <div class="body">
                  <p class="rationale">{{ finding.rationale }}</p>
                  @if (finding.recommendedChecks.length > 0) {
                    <p class="label">Checks</p>
                    <ul>
                      @for (check of finding.recommendedChecks; track $index) {
                        <li>{{ check }}</li>
                      }
                    </ul>
                  }
                  @if (finding.evidence.length > 0) {
                    <p class="label">Evidence</p>
                    <ul class="evidence">
                      @for (item of finding.evidence; track $index) {
                        @let link = evidenceLink(item);
                        <li>
                          <a [routerLink]="link.commands" [queryParams]="link.queryParams">
                            <code>{{ item.path }}</code> lines {{ item.startLine }}–{{ item.endLine }}
                          </a>
                          <span class="side">({{ item.side.toLowerCase() }})</span>
                          @if (item.symbolKey) {
                            <code class="symbol" [title]="item.symbolKey">{{ short(item.symbolKey) }}</code>
                          }
                        </li>
                      }
                    </ul>
                  }
                </div>
              </details>
            </li>
          }
        </ul>
      </section>
    } @empty {
      <p class="empty">No findings: the rules and the model found no risk in this change.</p>
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 0.75rem;
    }
    h4 {
      margin: 0 0 0.25rem;
    }
    .findings {
      list-style: none;
      padding: 0;
      margin: 0;
      display: grid;
      gap: 0.35rem;
    }
    summary {
      cursor: pointer;
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      align-items: baseline;
    }
    .category,
    .confidence,
    .side {
      font-size: 0.85rem;
      opacity: 0.75;
    }
    .title {
      font-weight: 600;
    }
    .body {
      padding: 0.25rem 0 0.5rem 1.25rem;
    }
    .label {
      font-weight: 600;
      margin: 0.5rem 0 0.15rem;
    }
    .rationale {
      white-space: pre-wrap;
      margin: 0.25rem 0;
    }
    .evidence code {
      word-break: break-all;
    }
  `,
})
export class FindingList {
  readonly groups = input.required<readonly FindingGroup[]>();
  readonly projectId = input.required<string>();
  readonly analysis = input.required<Pick<Analysis, 'baseRevision' | 'headRevision'>>();

  protected severityLabel(severity: string): string {
    return `${severity.charAt(0)}${severity.slice(1).toLowerCase()} severity`;
  }

  protected category(category: string): string {
    return CATEGORIES[category] ?? category;
  }

  protected evidenceLink(evidence: FindingEvidence): CodeLink {
    return codeLink(
      this.projectId(),
      this.analysis(),
      evidence.side,
      evidence.path,
      evidence.startLine,
      evidence.endLine,
    );
  }

  protected short(symbolKey: string): string {
    return shortKey(symbolKey);
  }
}
