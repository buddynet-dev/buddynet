import { describe, it, expect } from 'vitest';
import fc from 'fast-check';
import { parseCsvLine } from '../../utils/parseCsvLine';

describe('parseCsvLine', () => {
  it('splits a plain comma-separated line', () => {
    expect(parseCsvLine('a,b,c')).toEqual(['a', 'b', 'c']);
  });

  it('trims surrounding whitespace from unquoted cells', () => {
    expect(parseCsvLine(' a , b ,c ')).toEqual(['a', 'b', 'c']);
  });

  it('keeps commas inside quoted cells intact', () => {
    expect(parseCsvLine('"Smith, John",42,"Rotterdam, NL"')).toEqual([
      'Smith, John',
      '42',
      'Rotterdam, NL',
    ]);
  });

  it('unescapes doubled quotes inside quoted cells', () => {
    expect(parseCsvLine('"she said ""hi""",ok')).toEqual(['she said "hi"', 'ok']);
  });

  it('handles empty cells', () => {
    expect(parseCsvLine('a,,c')).toEqual(['a', '', 'c']);
  });

  it('handles a single unquoted cell', () => {
    expect(parseCsvLine('onlyone')).toEqual(['onlyone']);
  });

  it('handles an empty line as a single empty cell', () => {
    expect(parseCsvLine('')).toEqual(['']);
  });

  it('handles a fully quoted line with no commas', () => {
    expect(parseCsvLine('"just one quoted value"')).toEqual(['just one quoted value']);
  });

  it('never drops or merges cells for arbitrary unquoted, comma-free fields', () => {
    fc.assert(
      fc.property(
        fc.array(fc.string().filter((s) => !s.includes(',') && !s.includes('"')), { minLength: 1, maxLength: 8 }),
        (fields) => {
          const line = fields.map((f) => f.trim()).join(',');
          expect(parseCsvLine(line)).toEqual(fields.map((f) => f.trim()));
        }
      )
    );
  });
});
