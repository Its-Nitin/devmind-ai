import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ChatApi, ChatResponse, Citation } from './chat-api';
import { CONTEXT_LINES, ChatStore } from './chat-store';

const SHA = 'a'.repeat(40);
const E1: Citation = { evidenceId: 'E1', path: 'src/Owner.java', startLine: 4, endLine: 9 };
const E2: Citation = { evidenceId: 'E2', path: 'src/Pet.java', startLine: 30, endLine: 31 };

function chatResponse(overrides: Partial<ChatResponse> = {}): ChatResponse {
  return {
    conversationId: 'c-1',
    revision: SHA,
    mode: 'ANSWERED',
    reason: null,
    answer: 'Loaded by id [E1].',
    claims: [{ text: 'Loaded by id.', evidenceIds: ['E1'] }],
    citations: [E1],
    evidence: [],
    uncertainties: [],
    suggestedTests: [],
    warnings: [],
    diagnostics: { retrievalMs: 12, modelMs: 3400, droppedCitations: 0, model: 'fake' },
    ...overrides,
  };
}

describe('ChatStore', () => {
  let store: ChatStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ChatApi, ChatStore],
    });
    store = TestBed.inject(ChatStore);
    backend = TestBed.inject(HttpTestingController);
    store.start('p-1', 'abcdef1');
  });

  afterEach(() => {
    backend.verify();
  });

  it('asks, shows the answer, and lists its citations in the panel', async () => {
    const done = store.ask('  Where are owners loaded?  ');

    expect(store.pending()).toBe(true);
    expect(store.messages()).toEqual([{ kind: 'question', id: 0, text: 'Where are owners loaded?' }]);
    const request = backend.expectOne('/api/projects/p-1/chat');
    expect(request.request.body).toEqual({ question: 'Where are owners loaded?', revision: 'abcdef1' });
    request.flush(chatResponse());
    await done;

    expect(store.pending()).toBe(false);
    expect(store.conversationId()).toBe('c-1');
    expect(store.messages()[1]).toMatchObject({ kind: 'answer', revision: SHA });
    expect(store.panel()).toEqual([E1]);
  });

  it('continues the conversation it got back', async () => {
    const first = store.ask('One?');
    backend.expectOne('/api/projects/p-1/chat').flush(chatResponse());
    await first;

    const second = store.ask('Two?');
    const request = backend.expectOne('/api/projects/p-1/chat');
    expect(request.request.body).toEqual({ question: 'Two?', revision: 'abcdef1', conversationId: 'c-1' });
    request.flush(chatResponse());
    await second;
  });

  it('ignores a question while one is pending, and a blank one', async () => {
    const first = store.ask('One?');
    void store.ask('Two?');
    void store.ask('   ');

    backend.expectOne('/api/projects/p-1/chat').flush(chatResponse());
    await first;
    expect(store.messages().filter((entry) => entry.kind === 'question')).toHaveLength(1);
  });

  it('lists the evidence instead of citations when there is no answer', async () => {
    const done = store.ask('Email?');
    backend
      .expectOne('/api/projects/p-1/chat')
      .flush(chatResponse({ mode: 'INSUFFICIENT_EVIDENCE', answer: null, citations: [], evidence: [E2] }));
    await done;

    expect(store.panel()).toEqual([E2]);
  });

  it('keeps the evidence of a model-unavailable answer', async () => {
    const done = store.ask('Where?');
    backend.expectOne('/api/projects/p-1/chat').flush(
      {
        type: 'https://devmind.dev/problems/model-unavailable',
        title: 'Service Unavailable',
        status: 503,
        detail: 'The chat model is unavailable right now.',
        code: 'model-unavailable',
        revision: SHA,
        evidence: [{ ...E1, revisionSha: SHA }, { bogus: true }],
      },
      { status: 503, statusText: 'Service Unavailable' },
    );
    await done;

    expect(store.messages()[1]).toMatchObject({
      kind: 'unavailable',
      detail: 'The chat model is unavailable right now.',
    });
    expect(store.panel()).toHaveLength(1);
    expect(store.panel()[0]?.evidenceId).toBe('E1');
    expect(store.error()).toBeNull();
  });

  it('records any other failure', async () => {
    const done = store.ask('Where?');
    backend.expectOne('/api/projects/p-1/chat').flush(
      {
        type: 'https://devmind.dev/problems/revision-not-ready',
        title: 'Conflict',
        status: 409,
        detail: 'The revision is not ready.',
        code: 'revision-not-ready',
      },
      { status: 409, statusText: 'Conflict' },
    );
    await done;

    expect(store.error()).toBe('The revision is not ready.');
    expect(store.messages()[1]).toMatchObject({ kind: 'failed' });
    expect(store.pending()).toBe(false);
  });

  it('opens a citation with its lines in context, clamped to the first line', async () => {
    const done = store.openCitation(E1, [E1, E2]);

    expect(store.open()).toMatchObject({ citation: E1, loading: true });
    const request = backend.expectOne((r) => r.url === `/api/projects/p-1/revisions/abcdef1/file`);
    expect(request.request.params.get('path')).toBe('src/Owner.java');
    expect(request.request.params.get('from')).toBe('1');
    expect(request.request.params.get('to')).toBe(String(9 + CONTEXT_LINES));
    request.flush({
      commitSha: SHA,
      path: 'src/Owner.java',
      language: 'java',
      lineCount: 40,
      from: 1,
      to: 19,
      content: 'x',
    });
    await done;

    expect(store.open()).toMatchObject({ citation: E1, loading: false, failed: false });
    expect(store.panel()).toEqual([E1, E2]);
  });

  it('shows the last citation opened when an earlier read finishes later', async () => {
    const first = store.openCitation(E1, [E1, E2]);
    const second = store.openCitation(E2, [E1, E2]);
    const requests = backend.match((r) => r.url.endsWith('/file'));
    requests[1]?.flush({
      commitSha: SHA,
      path: 'src/Pet.java',
      language: 'java',
      lineCount: 50,
      from: 20,
      to: 41,
      content: 'y',
    });
    requests[0]?.flush({
      commitSha: SHA,
      path: 'src/Owner.java',
      language: 'java',
      lineCount: 40,
      from: 1,
      to: 19,
      content: 'x',
    });
    await Promise.all([first, second]);

    expect(store.open()?.citation).toEqual(E2);
    expect(store.open()?.slice?.path).toBe('src/Pet.java');
  });
});
