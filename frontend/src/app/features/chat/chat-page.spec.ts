import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ChatApi, ChatResponse } from './chat-api';
import { ChatPage } from './chat-page';
import { ChatStore } from './chat-store';

const SHA = 'a'.repeat(40);

function chatResponse(): ChatResponse {
  return {
    conversationId: 'c-1',
    revision: SHA,
    mode: 'ANSWERED',
    reason: null,
    answer: 'Loaded by id [E1].',
    claims: [{ text: 'Loaded by id.', evidenceIds: ['E1'] }],
    citations: [{ evidenceId: 'E1', path: 'src/Owner.java', startLine: 4, endLine: 9 }],
    evidence: [],
    uncertainties: [],
    suggestedTests: [],
    warnings: [],
    diagnostics: { retrievalMs: 12, modelMs: 3400, droppedCitations: 0, model: 'fake' },
  };
}

describe('ChatPage', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]), ChatApi, ChatStore],
    });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    backend.verify();
  });

  async function render(): Promise<{ element: HTMLElement; refresh: () => Promise<void> }> {
    const fixture = TestBed.createComponent(ChatPage);
    fixture.componentRef.setInput('projectId', 'p-1');
    fixture.componentRef.setInput('sha', 'abcdef1');
    await fixture.whenStable();
    return {
      element: fixture.nativeElement as HTMLElement,
      refresh: async () => {
        // Let the store's awaited HTTP promise settle, then render what it changed.
        await new Promise((resolve) => setTimeout(resolve, 0));
        fixture.detectChanges();
        await fixture.whenStable();
      },
    };
  }

  it('asks, disables the input while pending, and opens a citation in the evidence panel', async () => {
    const { element, refresh } = await render();
    const textarea = element.querySelector('textarea');
    if (textarea === null) {
      throw new Error('no question input');
    }

    // Ask
    textarea.value = 'Where are owners loaded?';
    textarea.dispatchEvent(new Event('input'));
    await refresh();
    element.querySelector<HTMLButtonElement>('button[type="submit"]')?.click();
    await refresh();
    expect(element.querySelector('.pending')?.textContent).toContain('Retrieving evidence…');
    expect(textarea.disabled).toBe(true);

    // The answer arrives
    backend.expectOne('/api/projects/p-1/chat').flush(chatResponse());
    await refresh();
    expect(element.querySelector('.pending')).toBeNull();
    expect(element.querySelector('dm-answer-view .text')?.textContent).toContain('Loaded by id');

    // A chip opens the panel at the cited lines
    element.querySelector<HTMLButtonElement>('dm-answer-view dm-citation-chip button')?.click();
    backend
      .expectOne((r) => r.url.endsWith('/file') && r.params.get('path') === 'src/Owner.java')
      .flush({
        commitSha: SHA,
        path: 'src/Owner.java',
        language: 'java',
        lineCount: 40,
        from: 1,
        to: 19,
        content: Array.from({ length: 19 }, (_, i) => `line ${String(i + 1)}`).join('\n'),
      });
    await refresh();
    TestBed.tick();

    const panel = element.querySelector('dm-evidence-panel');
    expect(panel?.querySelector('h3')?.textContent).toContain('lines 4–9');
    const highlighted = [...(panel?.querySelectorAll('.cm-line.dm-highlighted-line') ?? [])].map((l) => l.textContent);
    expect(highlighted).toEqual(['line 4', 'line 5', 'line 6', 'line 7', 'line 8', 'line 9']);
    const link = panel?.querySelector('a')?.getAttribute('href');
    expect(link).toBe(`/projects/p-1/revisions/${SHA}?path=src%2FOwner.java&from=4&to=9`);
    expect(element.querySelector('dm-citation-chip button')?.getAttribute('aria-pressed')).toBe('true');
  });

  it('shows a starting hint before the first question', async () => {
    const { element } = await render();

    expect(element.querySelector('.messages .empty')?.textContent).toContain('Ask about the code');
    expect(element.querySelector('dm-evidence-panel .empty')).not.toBeNull();
  });
});
