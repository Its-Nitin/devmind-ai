import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AnalysisFormStore } from './analysis-form-store';
import { ImpactApi, Job, POLL_INTERVAL_MS, Revision, RevisionPage } from './impact-api';

function page(...revisions: [string, Revision['status']][]): RevisionPage {
  const content: Revision[] = revisions.map(([sha, status]) => ({
    commitSha: sha,
    status,
    createdAt: '2026-12-26T09:00:00Z',
    readyAt: status === 'READY' ? '2026-12-26T09:01:00Z' : null,
    stats: null,
  }));
  return { content, page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 } };
}

function job(status: Job['status'], done = 0, phase: string | null = null): Job {
  return {
    jobId: 'j-1',
    type: 'ANALYSIS',
    status,
    progress: { phase, done, total: 7 },
    attempts: 1,
    errorCode: status === 'FAILED' ? 'analysis-revision-changed' : null,
    createdAt: '2026-12-26T09:00:00Z',
    updatedAt: '2026-12-26T09:00:00Z',
  };
}

describe('AnalysisFormStore', () => {
  let store: AnalysisFormStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ImpactApi, AnalysisFormStore],
    });
    store = TestBed.inject(AnalysisFormStore);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    backend.verify();
    vi.useRealTimers();
  });

  async function load(revisions: RevisionPage): Promise<void> {
    const done = store.load('p-1');
    backend.expectOne((r) => r.url === '/api/projects/p-1/revisions').flush(revisions);
    await done;
  }

  it('offers only READY revisions, newest first', async () => {
    await load(page(['c3', 'INDEXING'], ['c2', 'READY'], ['c1', 'FAILED'], ['c0', 'READY']));

    expect(store.revisions().map((r) => r.commitSha)).toEqual(['c2', 'c0']);
    expect(store.error()).toBeNull();
  });

  it('says so when the revisions cannot be loaded', async () => {
    const done = store.load('p-1');
    backend
      .expectOne((r) => r.url === '/api/projects/p-1/revisions')
      .flush(null, { status: 500, statusText: 'Server Error' });
    await done;

    expect(store.error()).toContain('could not be loaded');
  });

  it('queues the analysis and follows its job until it ends', async () => {
    await load(page(['c1', 'READY'], ['c0', 'READY']));

    const started = store.start('c0', 'c1');
    const request = backend.expectOne('/api/projects/p-1/analyses');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ baseRef: 'c0', headRef: 'c1' });
    request.flush({ analysisId: 'a-1', jobId: 'j-1', status: 'QUEUED' }, { status: 202, statusText: 'Accepted' });
    expect(await started).toBe(true);
    expect(store.started()).toEqual({ analysisId: 'a-1', job: null });

    vi.advanceTimersByTime(0);
    backend.expectOne('/api/jobs/j-1').flush(job('RUNNING', 2, 'traversal'));
    expect(store.started()?.job?.progress.phase).toBe('traversal');

    vi.advanceTimersByTime(POLL_INTERVAL_MS);
    backend.expectOne('/api/jobs/j-1').flush(job('SUCCEEDED', 7));
    expect(store.started()?.job?.status).toBe('SUCCEEDED');

    vi.advanceTimersByTime(POLL_INTERVAL_MS * 2);
    backend.expectNone('/api/jobs/j-1');
  });

  it('reports a refused submit as not started (the toast gives the reason)', async () => {
    await load(page(['c1', 'READY']));

    const started = store.start('c0', 'c1');
    backend
      .expectOne('/api/projects/p-1/analyses')
      .flush({ code: 'revision-not-ready' }, { status: 409, statusText: 'Conflict' });

    expect(await started).toBe(false);
    expect(store.started()).toBeNull();
    expect(store.submitting()).toBe(false);
  });

  it('marks the job as lost when polling it fails', async () => {
    await load(page(['c1', 'READY'], ['c0', 'READY']));
    const started = store.start('c0', 'c1');
    backend.expectOne('/api/projects/p-1/analyses').flush({ analysisId: 'a-1', jobId: 'j-1', status: 'QUEUED' });
    await started;

    vi.advanceTimersByTime(0);
    backend.expectOne('/api/jobs/j-1').flush(null, { status: 500, statusText: 'Server Error' });

    expect(store.jobLost()).toBe(true);
    expect(store.started()?.analysisId).toBe('a-1');
  });
});
