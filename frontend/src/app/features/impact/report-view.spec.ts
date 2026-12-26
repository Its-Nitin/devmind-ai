import type { Finding } from './impact-api';
import { codeLink, groupBySeverity, shortKey } from './report-view';

function finding(title: string, severity: Finding['severity'], basis: Finding['basis'] = 'VERIFIED'): Finding {
  return {
    title,
    severity,
    basis,
    category: 'TEST_GAP',
    confidence: 'HIGH',
    rationale: 'r',
    evidence: [],
    recommendedChecks: [],
  };
}

describe('groupBySeverity', () => {
  it('groups most severe first, keeps the API order within a group, and leaves out empty groups', () => {
    const groups = groupBySeverity([
      finding('low verified', 'LOW'),
      finding('high verified', 'HIGH'),
      finding('low inferred', 'LOW', 'INFERRED'),
      finding('high inferred', 'HIGH', 'INFERRED'),
    ]);

    expect(groups.map((g) => g.severity)).toEqual(['HIGH', 'LOW']);
    expect(groups[0]?.findings.map((f) => f.title)).toEqual(['high verified', 'high inferred']);
    expect(groups[1]?.findings.map((f) => f.title)).toEqual(['low verified', 'low inferred']);
  });

  it('gives no groups for no findings', () => {
    expect(groupBySeverity([])).toEqual([]);
  });
});

describe('codeLink', () => {
  const analysis = { baseRevision: 'b'.repeat(40), headRevision: 'h'.repeat(40) };

  it('opens head lines in the head revision and base lines in the base revision', () => {
    expect(codeLink('p-1', analysis, 'HEAD', 'src/A.java', 3, 9)).toEqual({
      commands: ['/projects', 'p-1', 'revisions', 'h'.repeat(40)],
      queryParams: { path: 'src/A.java', from: 3, to: 9 },
    });
    expect(codeLink('p-1', analysis, 'BASE', 'src/A.java', 3, 9).commands[3]).toBe('b'.repeat(40));
  });
});

describe('shortKey', () => {
  it('drops the package of the type and keeps the member', () => {
    expect(shortKey('com.x.Owner#getPets(int)')).toBe('Owner#getPets(int)');
    expect(shortKey('com.x.Owner')).toBe('Owner');
    expect(shortKey('com.x.Owner#name')).toBe('Owner#name');
    expect(shortKey('Plain')).toBe('Plain');
  });
});
