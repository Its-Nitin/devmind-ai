import { citationLabel, fileName, splitAnswer } from './answer-text';
import type { Citation } from './chat-api';

const E1: Citation = { evidenceId: 'E1', path: 'src/main/java/com/acme/Owner.java', startLine: 41, endLine: 58 };
const E2: Citation = { evidenceId: 'E2', path: 'README.md', startLine: 3, endLine: 3, symbol: null };

describe('splitAnswer', () => {
  it('splits the text on markers that name a citation', () => {
    expect(splitAnswer('Owners load by id [E1], see [E2].', [E1, E2])).toEqual([
      { kind: 'text', text: 'Owners load by id ' },
      { kind: 'citation', citation: E1 },
      { kind: 'text', text: ', see ' },
      { kind: 'citation', citation: E2 },
      { kind: 'text', text: '.' },
    ]);
  });

  it('keeps markers of unknown evidence as plain text', () => {
    expect(splitAnswer('A [E9] and [e1] and [E1][E77]', [E1])).toEqual([
      { kind: 'text', text: 'A [E9] and [e1] and ' },
      { kind: 'citation', citation: E1 },
      { kind: 'text', text: '[E77]' },
    ]);
  });

  it('handles markers at the edges and text without markers', () => {
    expect(splitAnswer('[E1]', [E1])).toEqual([{ kind: 'citation', citation: E1 }]);
    expect(splitAnswer('plain', [E1])).toEqual([{ kind: 'text', text: 'plain' }]);
    expect(splitAnswer('', [E1])).toEqual([]);
  });

  it('leaves markup as text for the template to render as text (SEC-9)', () => {
    expect(splitAnswer('<img src=x onerror=alert(1)> [E1]', [E1])[0]).toEqual({
      kind: 'text',
      text: '<img src=x onerror=alert(1)> ',
    });
  });
});

describe('citationLabel', () => {
  it('names the evidence, file and lines', () => {
    expect(citationLabel(E1)).toBe('E1 · Owner.java:41–58');
    expect(citationLabel(E2)).toBe('E2 · README.md:3');
    expect(fileName('a/b/C.java')).toBe('C.java');
  });
});
