import { TestBed } from '@angular/core/testing';
import { AnswerView } from './answer-view';
import type { Answer, Citation } from './chat-api';

const E1: Citation = { evidenceId: 'E1', path: 'src/Owner.java', startLine: 4, endLine: 9 };
const E2: Citation = { evidenceId: 'E2', path: 'src/Pet.java', startLine: 1, endLine: 2 };

function answer(overrides: Partial<Answer>): Answer {
  return {
    mode: 'ANSWERED',
    reason: null,
    answer: 'Loaded by id [E1].',
    claims: [{ text: 'Loaded by id.', evidenceIds: ['E1'] }],
    citations: [E1],
    evidence: [],
    uncertainties: [],
    suggestedTests: [],
    warnings: [],
    diagnostics: { retrievalMs: 12, modelMs: 3400, droppedCitations: 1, model: 'qwen2.5-coder:7b' },
    ...overrides,
  };
}

function render(value: Answer): { element: HTMLElement; opened: Citation[] } {
  const fixture = TestBed.createComponent(AnswerView);
  fixture.componentRef.setInput('answer', value);
  const opened: Citation[] = [];
  fixture.componentInstance.openCitation.subscribe((citation) => opened.push(citation));
  fixture.detectChanges();
  return { element: fixture.nativeElement as HTMLElement, opened };
}

describe('AnswerView', () => {
  it('renders the answer as text with a chip per known marker, and unknown markers as text', () => {
    const { element } = render(answer({ answer: 'See [E1] and [E5] <b>x</b>.' }));

    const chips = [...element.querySelectorAll('.text dm-citation-chip button')].map((b) => b.textContent.trim());
    expect(chips).toEqual(['E1 · Owner.java:4–9']);
    expect(element.querySelector('.text')?.textContent).toContain('[E5] <b>x</b>.');
    expect(element.querySelector('.text b')).toBeNull();
  });

  it('lists each claim with chips for its citations, even when the text has no markers', () => {
    const { element, opened } = render(
      answer({
        answer: 'No inline markers here.',
        claims: [
          { text: 'Owners load by id.', evidenceIds: ['E1'] },
          { text: 'Pets too.', evidenceIds: ['E2', 'E1'] },
        ],
        citations: [E1, E2],
      }),
    );

    expect(element.querySelectorAll('.text dm-citation-chip')).toHaveLength(0);
    const claims = [...element.querySelectorAll('.claims li')];
    expect(claims.map((claim) => claim.querySelectorAll('dm-citation-chip').length)).toEqual([1, 2]);
    claims[1]?.querySelector<HTMLButtonElement>('dm-citation-chip button')?.click();
    expect(opened).toEqual([E2]);
  });

  it('opens a citation when its chip is clicked', () => {
    const { element, opened } = render(answer({}));

    element.querySelector<HTMLButtonElement>('dm-citation-chip button')?.click();

    expect(opened).toEqual([E1]);
  });

  it('makes chips native buttons, so Tab reaches them and Enter or Space activates them (FE-11)', () => {
    const { element } = render(answer({}));

    const chip = element.querySelector<HTMLButtonElement>('dm-citation-chip button');
    expect(chip?.type).toBe('button');
    expect(chip?.disabled).toBe(false);
    expect(chip?.tabIndex).toBe(0);
    expect(chip?.getAttribute('aria-label')).toBe('Evidence E1: src/Owner.java, lines 4 to 9');
  });

  it('shows the insufficient-evidence state with the nearest evidence', () => {
    const { element, opened } = render(
      answer({
        mode: 'INSUFFICIENT_EVIDENCE',
        reason: 'NO_RELEVANT_EVIDENCE',
        answer: null,
        citations: [],
        evidence: [E1, E2],
      }),
    );

    const banner = element.querySelector('.banner.insufficient');
    expect(banner?.textContent).toContain('Not enough evidence in this revision.');
    expect(banner?.textContent).toContain('Nothing found in this revision is close enough');
    expect(element.querySelector('.text')).toBeNull();
    element.querySelectorAll<HTMLButtonElement>('.evidence button')[1]?.click();
    expect(opened).toEqual([E2]);
  });

  it('shows the evidence-only state as a warning with the evidence list', () => {
    const { element } = render(
      answer({
        mode: 'EVIDENCE_ONLY',
        reason: 'NO_VALID_CITATIONS',
        answer: null,
        citations: [],
        evidence: [E1],
        warnings: ['The model’s answer cited no evidence it was given, so it isn’t shown.'],
      }),
    );

    expect(element.querySelector('.banner.evidence-only')?.getAttribute('role')).toBe('alert');
    expect(element.querySelector('.banner.evidence-only')?.textContent).toContain('No answer can be shown.');
    expect(element.querySelectorAll('.evidence li')).toHaveLength(1);
    expect(element.querySelector('.warnings')?.textContent).toContain('cited no evidence');
  });

  it('lists uncertainties and suggested tests, and the diagnostics', () => {
    const { element } = render(
      answer({ uncertainties: ['Unverified: caching'], suggestedTests: ['OwnerControllerTests'] }),
    );

    expect(element.querySelector('[aria-label="Uncertainties"]')?.textContent).toContain('Unverified: caching');
    expect(element.querySelector('[aria-label="Suggested tests"]')?.textContent).toContain('OwnerControllerTests');
    const details = element.querySelector('.diagnostics')?.textContent ?? '';
    expect(details).toContain('qwen2.5-coder:7b');
    expect(details).toContain('3400 ms');
  });

  it('says no model was called for a gated abstention', () => {
    const { element } = render(
      answer({
        mode: 'INSUFFICIENT_EVIDENCE',
        reason: 'NO_RELEVANT_EVIDENCE',
        answer: null,
        citations: [],
        diagnostics: { retrievalMs: 9, modelMs: null, droppedCitations: 0, model: null },
      }),
    );

    expect(element.querySelector('.diagnostics')?.textContent).toContain('not called');
  });
});
