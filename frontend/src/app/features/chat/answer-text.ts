import type { Citation } from './chat-api';

/** A run of plain text, or an inline `[E3]` marker that names one of the answer's citations. */
export type AnswerSegment =
  { readonly kind: 'text'; readonly text: string } | { readonly kind: 'citation'; readonly citation: Citation };

/** The server's inline marker shape (`CitationValidator`): `[E` and one to three digits `]`, case-sensitive. */
const MARKER = /\[(E\d{1,3})\]/g;

/**
 * Splits answer text into text and citation segments. A marker naming no citation stays plain text, so nothing that
 * looks like a citation is ever shown without evidence behind it. Pure string work: the text is rendered as text,
 * never as HTML (SEC-9).
 */
export function splitAnswer(text: string, citations: readonly Citation[]): AnswerSegment[] {
  const byId = new Map(citations.map((citation) => [citation.evidenceId, citation]));
  const segments: AnswerSegment[] = [];
  let plain = '';
  let last = 0;
  for (const match of text.matchAll(MARKER)) {
    const citation = byId.get(match[1] ?? '');
    plain += text.slice(last, match.index);
    last = match.index + match[0].length;
    if (citation === undefined) {
      plain += match[0];
    } else {
      if (plain !== '') {
        segments.push({ kind: 'text', text: plain });
        plain = '';
      }
      segments.push({ kind: 'citation', citation });
    }
  }
  plain += text.slice(last);
  if (plain !== '') {
    segments.push({ kind: 'text', text: plain });
  }
  return segments;
}

/** A citation's file name without its directories, e.g. `OwnerController.java`. */
export function fileName(path: string): string {
  return path.slice(path.lastIndexOf('/') + 1);
}

/** `E2 · OwnerController.java:41–58`, or `:41` for a single line. */
export function citationLabel(citation: Citation): string {
  const lines =
    citation.startLine === citation.endLine
      ? String(citation.startLine)
      : `${String(citation.startLine)}–${String(citation.endLine)}`;
  return `${citation.evidenceId} · ${fileName(citation.path)}:${lines}`;
}
