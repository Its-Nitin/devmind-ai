import { Component, computed, input, output } from '@angular/core';
import { citationLabel } from './answer-text';
import type { Citation } from './chat-api';

/**
 * An inline citation, e.g. `E2 · OwnerController.java:41–58`. A native button, so Tab focuses it and Enter or Space
 * opens the evidence (FE-11). The label is text, never HTML (SEC-9).
 */
@Component({
  selector: 'dm-citation-chip',
  template: `
    <button
      type="button"
      class="chip"
      [class.active]="active()"
      [attr.aria-pressed]="active()"
      [attr.aria-label]="description()"
      [title]="citation().path"
      (click)="openCitation.emit(citation())"
    >
      {{ label() }}
    </button>
  `,
  styles: `
    .chip {
      display: inline;
      font: inherit;
      font-size: 0.8rem;
      font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
      padding: 0 0.35rem;
      margin: 0 0.1rem;
      border: 1px solid var(--p-primary-color, #3b82f6);
      border-radius: 0.75rem;
      background: transparent;
      color: var(--p-primary-color, #1d4ed8);
      cursor: pointer;
      white-space: nowrap;
    }
    .chip:hover,
    .chip.active {
      background: var(--p-primary-50, #eff6ff);
    }
    .chip:focus-visible {
      outline: 2px solid var(--p-primary-color, #1d4ed8);
      outline-offset: 1px;
    }
  `,
})
export class CitationChip {
  readonly citation = input.required<Citation>();
  /** Whether the evidence panel shows this citation. */
  readonly active = input(false);
  readonly openCitation = output<Citation>();

  protected readonly label = computed(() => citationLabel(this.citation()));
  protected readonly description = computed(() => {
    const citation = this.citation();
    return `Evidence ${citation.evidenceId}: ${citation.path}, lines ${String(citation.startLine)} to ${String(citation.endLine)}`;
  });
}
