import type { Analysis, Finding, Severity, Side } from './impact-api';

/** Severities from the most to the least severe; findings are grouped in this order. */
export const SEVERITIES: readonly Severity[] = ['HIGH', 'MEDIUM', 'LOW'];

/** Findings of one severity, in the order the API gave them (VERIFIED first, then INFERRED). */
export interface FindingGroup {
  readonly severity: Severity;
  readonly findings: readonly Finding[];
}

/** Groups findings by severity, most severe first; severities without findings are left out. */
export function groupBySeverity(findings: readonly Finding[]): FindingGroup[] {
  return SEVERITIES.map((severity) => ({
    severity,
    findings: findings.filter((finding) => finding.severity === severity),
  })).filter((group) => group.findings.length > 0);
}

/** Where a symbol or evidence lives: the explorer route and query of its lines in the base or head revision. */
export interface CodeLink {
  readonly commands: readonly string[];
  readonly queryParams: { readonly path: string; readonly from: number; readonly to: number };
}

/** The explorer link to lines `from`–`to` of `path`, in the revision on `side` of the analysis. */
export function codeLink(
  projectId: string,
  analysis: Pick<Analysis, 'baseRevision' | 'headRevision'>,
  side: Side,
  path: string,
  from: number,
  to: number,
): CodeLink {
  const sha = side === 'BASE' ? analysis.baseRevision : analysis.headRevision;
  return { commands: ['/projects', projectId, 'revisions', sha], queryParams: { path, from, to } };
}

/**
 * A symbol key without its package, for labels: `com.x.Owner#getPets(int)` → `Owner#getPets(int)`, `com.x.Owner` →
 * `Owner`. Parameter types are already simple names in the index's keys; the full key stays in tooltips and links.
 */
export function shortKey(symbolKey: string): string {
  const hash = symbolKey.indexOf('#');
  const type = hash < 0 ? symbolKey : symbolKey.slice(0, hash);
  const member = hash < 0 ? '' : symbolKey.slice(hash);
  return type.slice(type.lastIndexOf('.') + 1) + member;
}

/** The first characters of a commit SHA, as the rest of the app shows them. */
export function shortSha(sha: string): string {
  return sha.slice(0, 7);
}
