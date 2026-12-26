import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Analysis, AnalysisStatus, Finding, Graph, ImpactApi, POLL_INTERVAL_MS } from './impact-api';
import { ReportStore } from './report-store';

function analysis(status: AnalysisStatus): Analysis {
  return {
    analysisId: 'a-1',
    status,
    baseRef: 'main~1',
    headRef: 'main',
    baseRevision: 'b'.repeat(40),
    headRevision: 'h'.repeat(40),
    createdAt: '2026-12-26T09:00:00Z',
    finishedAt: null,
    durationMillis: null,
    aiAnalysis: null,
    files: [],
    changedSymbols: [],
    recommendedTests: [],
    untested: [],
    impactedSymbols: 0,
    impactTruncated: false,
    findings: { verified: 0, inferred: 0 },
    unknowns: [],
    warnings: [],
  };
}

const FINDINGS: Finding[] = [
  {
    title: 'minor',
    severity: 'LOW',
    basis: 'VERIFIED',
    category: 'TEST_GAP',
    confidence: 'HIGH',
    rationale: 'r',
    evidence: [],
    recommendedChecks: [],
  },
  {
    title: 'major',
    severity: 'HIGH',
    basis: 'INFERRED',
    category: 'DATA_INTEGRITY',
    confidence: 'LOW',
    rationale: 'r',
    evidence: [],
    recommendedChecks: [],
  },
];

const GRAPH: Graph = { nodes: [], edges: [], truncated: false };

describe('ReportStore', () => {
  let store: ReportStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), ImpactApi, ReportStore],
    });
    store = TestBed.inject(ReportStore);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    backend.verify();
    vi.useRealTimers();
  });

  async function settle(): Promise<void> {
    await vi.advanceTimersByTimeAsync(0);
  }

  it('polls a queued analysis until it succeeds, then loads its findings and graph', async () => {
    store.open('a-1');
    vi.advanceTimersByTime(0);
    backend.expectOne('/api/analyses/a-1').flush(analysis('QUEUED'));
    expect(store.state()).toBe('pending');

    vi.advanceTimersByTime(POLL_INTERVAL_MS);
    backend.expectOne('/api/analyses/a-1').flush(analysis('RUNNING'));
    expect(store.state()).toBe('pending');
    expect(store.analysis()?.status).toBe('RUNNING');

    vi.advanceTimersByTime(POLL_INTERVAL_MS);
    backend.expectOne('/api/analyses/a-1').flush(analysis('SUCCEEDED'));
    expect(store.state()).toBe('ready');
    backend.expectOne('/api/analyses/a-1/findings').flush(FINDINGS);
    backend.expectOne('/api/analyses/a-1/graph').flush(GRAPH);
    await settle();

    expect(store.findingsState()).toBe('ready');
    expect(store.findingGroups().map((g) => g.severity)).toEqual(['HIGH', 'LOW']);
    expect(store.graphState()).toBe('ready');
    expect(store.graph()).toEqual(GRAPH);

    vi.advanceTimersByTime(POLL_INTERVAL_MS * 3);
    backend.expectNone('/api/analyses/a-1'); // a finished analysis isn't polled again
  });

  it('shows a failed analysis without loading findings or the graph', () => {
    store.open('a-1');
    vi.advanceTimersByTime(0);
    backend.expectOne('/api/analyses/a-1').flush(analysis('FAILED'));

    expect(store.state()).toBe('failed');
    backend.expectNone('/api/analyses/a-1/findings');
  });

  it('shows a missing or foreign analysis as not found', () => {
    store.open('a-1');
    vi.advanceTimersByTime(0);
    backend
      .expectOne('/api/analyses/a-1')
      .flush({ code: 'analysis-not-found' }, { status: 404, statusText: 'Not Found' });

    expect(store.state()).toBe('not-found');
  });

  it('shows any other failure as an error', () => {
    store.open('a-1');
    vi.advanceTimersByTime(0);
    backend.expectOne('/api/analyses/a-1').flush(null, { status: 500, statusText: 'Server Error' });

    expect(store.state()).toBe('error');
  });

  it('keeps the report when only the graph fails, and loads it again on retry', async () => {
    store.open('a-1');
    vi.advanceTimersByTime(0);
    backend.expectOne('/api/analyses/a-1').flush(analysis('SUCCEEDED'));
    backend.expectOne('/api/analyses/a-1/findings').flush([]);
    backend.expectOne('/api/analyses/a-1/graph').flush(null, { status: 500, statusText: 'Server Error' });
    await settle();

    expect(store.state()).toBe('ready');
    expect(store.graphState()).toBe('error');

    const retried = store.loadGraph();
    backend.expectOne('/api/analyses/a-1/graph').flush(GRAPH);
    await retried;
    expect(store.graphState()).toBe('ready');
  });
});
