import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { FindingList } from './finding-list';
import type { Finding } from './impact-api';
import { groupBySeverity } from './report-view';

const ANALYSIS = { baseRevision: 'b'.repeat(40), headRevision: 'h'.repeat(40) };

function finding(title: string, severity: Finding['severity'], basis: Finding['basis']): Finding {
  return {
    title,
    severity,
    basis,
    category: basis === 'VERIFIED' ? 'API_COMPATIBILITY' : 'DATA_INTEGRITY',
    confidence: 'MEDIUM',
    rationale: '<b>not markup</b>',
    evidence: [
      { side: 'BASE', path: 'src/main/java/com/x/A.java', startLine: 4, endLine: 8, symbolKey: 'com.x.A#f()' },
    ],
    recommendedChecks: ['Run AT'],
  };
}

describe('FindingList', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
  });

  function render(findings: Finding[]): HTMLElement {
    const fixture = TestBed.createComponent(FindingList);
    fixture.componentRef.setInput('groups', groupBySeverity(findings));
    fixture.componentRef.setInput('projectId', 'p-1');
    fixture.componentRef.setInput('analysis', ANALYSIS);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('labels every finding VERIFIED or INFERRED in words, not colour alone (FE-11)', () => {
    const element = render([finding('signature', 'HIGH', 'VERIFIED'), finding('orphans', 'HIGH', 'INFERRED')]);

    const badges = [...element.querySelectorAll('dm-basis-badge .badge')].map((b) => b.textContent.trim());
    expect(badges).toEqual(['VERIFIED', 'INFERRED']);
    expect(element.querySelector('dm-basis-badge .badge')?.getAttribute('title')).toContain('deterministic');
  });

  it('groups findings under severity headings, most severe first', () => {
    const element = render([finding('minor', 'LOW', 'VERIFIED'), finding('major', 'HIGH', 'INFERRED')]);

    const headings = [...element.querySelectorAll('h4')].map((h) => h.textContent.trim());
    expect(headings).toEqual(['High severity (1)', 'Low severity (1)']);
    const titles = [...element.querySelectorAll('.title')].map((t) => t.textContent.trim());
    expect(titles).toEqual(['major', 'minor']);
  });

  it('renders the rationale as text and links evidence to its lines in the right revision', () => {
    const element = render([finding('signature', 'MEDIUM', 'VERIFIED')]);

    expect(element.querySelector('.rationale b')).toBeNull();
    expect(element.querySelector('.rationale')?.textContent).toBe('<b>not markup</b>');
    const href = element.querySelector('.evidence a')?.getAttribute('href') ?? '';
    expect(href).toBe(
      `/projects/p-1/revisions/${'b'.repeat(40)}?path=src%2Fmain%2Fjava%2Fcom%2Fx%2FA.java&from=4&to=8`,
    );
  });

  it('says so when there are no findings', () => {
    const element = render([]);

    expect(element.querySelector('.empty')?.textContent).toContain('No findings');
  });
});
