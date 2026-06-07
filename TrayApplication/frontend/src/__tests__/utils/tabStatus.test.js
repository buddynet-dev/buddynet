import { describe, it, expect } from 'vitest';
import { tabIcon, tabTitle } from '../../utils/tabStatus';

describe('tabIcon', () => {
  it('is blue while idle', () => {
    expect(tabIcon('idle')).toBe('/icon_blue.png');
  });

  it('is yellow while running', () => {
    expect(tabIcon('running')).toBe('/icon_yellow.png');
  });

  it('is blue when done — green is reserved for in-app node roles', () => {
    expect(tabIcon('done')).toBe('/icon_blue.png');
  });
});

describe('tabTitle', () => {
  it('is plain "buddynet" while idle', () => {
    expect(tabTitle('idle', null)).toBe('buddynet');
  });

  it('shows the live percentage while running', () => {
    expect(tabTitle('running', 42)).toBe('(42%) buddynet');
  });

  it('omits the percentage while running if progress is not yet known', () => {
    expect(tabTitle('running', null)).toBe('buddynet');
  });

  it('shows a checkmark when done', () => {
    expect(tabTitle('done', null)).toBe('✓ buddynet');
  });
});
