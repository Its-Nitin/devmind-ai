import { Component, input } from '@angular/core';
import type { Basis } from './impact-api';

/** What each basis means, as the badge's tooltip and accessible description. */
const MEANINGS: Readonly<Record<Basis, string>> = {
  VERIFIED: 'Computed from the code by a deterministic rule.',
  INFERRED: 'Suggested by the language model from the evidence; check it before acting on it.',
};

/**
 * The VERIFIED or INFERRED label of a finding (FE-11: the word itself, never colour alone). Presentational (FE-6).
 */
@Component({
  selector: 'dm-basis-badge',
  template: `<span
    class="badge"
    [class.verified]="basis() === 'VERIFIED'"
    [class.inferred]="basis() === 'INFERRED'"
    [title]="meaning()"
    >{{ basis() }}</span
  >`,
  styles: `
    .badge {
      display: inline-block;
      padding: 0.05rem 0.4rem;
      border-radius: 0.25rem;
      border: 1px solid currentColor;
      font-size: 0.75rem;
      font-weight: 600;
      letter-spacing: 0.03em;
    }
    .verified {
      color: #166534;
      background: #dcfce7;
    }
    .inferred {
      color: #6b21a8;
      background: #f3e8ff;
      border-style: dashed;
    }
  `,
})
export class BasisBadge {
  readonly basis = input.required<Basis>();

  protected meaning(): string {
    return MEANINGS[this.basis()];
  }
}
