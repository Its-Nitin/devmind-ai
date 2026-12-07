import { Component, computed, input, output } from '@angular/core';
import { splitAnswer } from './answer-text';
import type { Answer, Citation } from './chat-api';
import { CitationChip } from './citation-chip';

/** Why there's no answer, in words; the reason codes come from `QaOutcome`. */
const REASONS: Readonly<Record<string, string>> = {
  NO_RELEVANT_EVIDENCE: 'Nothing found in this revision is close enough to the question to answer it.',
  MODEL_ABSTAINED: 'The model read the evidence and found it doesn’t answer the question.',
  NO_VALID_CITATIONS: 'The model’s answer cited no evidence it was given, so it isn’t shown.',
  MODEL_OUTPUT_INVALID: 'The model’s answer couldn’t be validated, so it isn’t shown.',
};

/**
 * One answer (FE-6, presentational). The text is split on `[E3]` markers into text and {@link CitationChip}s and
 * rendered as text, never as HTML (SEC-9, FE-12). Abstention and evidence-only get their own states (FE-10).
 */
@Component({
  selector: 'dm-answer-view',
  imports: [CitationChip],
  template: `
    @let current = answer();
    @switch (current.mode) {
      @case ('INSUFFICIENT_EVIDENCE') {
        <div class="banner insufficient" role="status">
          <strong>Not enough evidence in this revision.</strong>
          <span>{{ reasonText() }}</span>
          @if (evidence().length > 0) {
            <span>The nearest evidence found:</span>
          }
        </div>
      }
      @case ('EVIDENCE_ONLY') {
        <div class="banner evidence-only" role="alert">
          <strong>No answer can be shown.</strong>
          <span>{{ reasonText() }} The evidence it saw is listed.</span>
        </div>
      }
    }

    @if (current.mode === 'ANSWERED') {
      <p class="text">
        @for (segment of segments(); track $index) {
          @if (segment.kind === 'citation') {
            <dm-citation-chip
              [citation]="segment.citation"
              [active]="segment.citation.evidenceId === activeId()"
              (openCitation)="openCitation.emit($event)"
            />
          } @else {
            <span>{{ segment.text }}</span>
          }
        }
      </p>
    } @else if (evidence().length > 0) {
      <ul class="evidence" aria-label="Evidence">
        @for (item of evidence(); track item.evidenceId) {
          <li>
            <dm-citation-chip
              [citation]="item"
              [active]="item.evidenceId === activeId()"
              (openCitation)="openCitation.emit($event)"
            />
          </li>
        }
      </ul>
    }

    @if (claims().length > 0) {
      <section aria-label="Claims">
        <h3>Claims</h3>
        <ul class="claims">
          @for (claim of claims(); track $index) {
            <li>
              <span>{{ claim.text }}</span>
              @for (citation of claim.citations; track citation.evidenceId) {
                <dm-citation-chip
                  [citation]="citation"
                  [active]="citation.evidenceId === activeId()"
                  (openCitation)="openCitation.emit($event)"
                />
              }
            </li>
          }
        </ul>
      </section>
    }

    @if (current.warnings.length > 0) {
      <ul class="warnings" aria-label="Warnings">
        @for (warning of current.warnings; track $index) {
          <li><span class="tag">Warning</span> {{ warning }}</li>
        }
      </ul>
    }
    @if (current.uncertainties.length > 0) {
      <section aria-label="Uncertainties">
        <h3>Uncertainties</h3>
        <ul>
          @for (item of current.uncertainties; track $index) {
            <li>{{ item }}</li>
          }
        </ul>
      </section>
    }
    @if (current.suggestedTests.length > 0) {
      <section aria-label="Suggested tests">
        <h3>Suggested tests</h3>
        <ul>
          @for (test of current.suggestedTests; track $index) {
            <li>
              <code>{{ test }}</code>
            </li>
          }
        </ul>
      </section>
    }

    <details class="diagnostics">
      <summary>Details</summary>
      <dl>
        <dt>Model</dt>
        <dd>{{ current.diagnostics.model ?? 'not called' }}</dd>
        <dt>Retrieval</dt>
        <dd>{{ current.diagnostics.retrievalMs }} ms</dd>
        <dt>Model time</dt>
        <dd>
          {{
            current.diagnostics.modelMs === null || current.diagnostics.modelMs === undefined
              ? '—'
              : current.diagnostics.modelMs + ' ms'
          }}
        </dd>
        <dt>Dropped citations</dt>
        <dd>{{ current.diagnostics.droppedCitations }}</dd>
      </dl>
    </details>
  `,
  styles: `
    :host {
      display: grid;
      gap: 0.5rem;
    }
    .text {
      margin: 0;
      line-height: 1.7;
      white-space: pre-wrap;
    }
    .banner {
      display: grid;
      gap: 0.25rem;
      padding: 0.5rem 0.75rem;
      border-radius: 4px;
      border-left: 4px solid;
    }
    .insufficient {
      border-color: #64748b;
      background: #f1f5f9;
    }
    .evidence-only {
      border-color: #d97706;
      background: #fffbeb;
    }
    .evidence {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem;
      list-style: none;
      padding: 0;
      margin: 0;
    }
    .tag {
      font-weight: 600;
    }
    h3 {
      font-size: 0.9rem;
      margin: 0.25rem 0;
    }
    ul {
      margin: 0;
    }
    .claims li {
      line-height: 1.7;
    }
    .diagnostics {
      font-size: 0.8rem;
      opacity: 0.8;
    }
    dl {
      display: grid;
      grid-template-columns: max-content 1fr;
      gap: 0 0.75rem;
      margin: 0.25rem 0 0;
    }
    dd {
      margin: 0;
    }
  `,
})
export class AnswerView {
  readonly answer = input.required<Answer>();
  /** The evidence ID open in the panel, to mark its chips. */
  readonly activeId = input<string | null>(null);
  readonly openCitation = output<Citation>();

  protected readonly segments = computed(() => {
    const answer = this.answer();
    return splitAnswer(answer.answer ?? '', answer.citations);
  });
  protected readonly evidence = computed(() => this.answer().evidence);
  /**
   * Each claim with its citations resolved. Models don't always put inline markers in the text (the first real
   * PetClinic answer had none), so the claims are where every citation can be opened.
   */
  protected readonly claims = computed(() => {
    const answer = this.answer();
    const byId = new Map(answer.citations.map((citation) => [citation.evidenceId, citation]));
    return answer.claims.map((claim) => ({
      text: claim.text,
      citations: claim.evidenceIds.flatMap((id) => {
        const citation = byId.get(id);
        return citation === undefined ? [] : [citation];
      }),
    }));
  });
  protected readonly reasonText = computed(() => {
    const reason = this.answer().reason;
    return reason === null || reason === undefined ? '' : (REASONS[reason] ?? '');
  });
}
