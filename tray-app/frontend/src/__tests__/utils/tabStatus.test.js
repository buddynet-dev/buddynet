import { describe, it, expect } from 'vitest';
import { tabIcon, tabTitle } from '../../utils/tabStatus';

describe('tabIcon', () => {
  it('is blue while idle', () => {
    expect(tabIcon('idle')).toBe('/icon_blue.png');
  });

  it('is yellow while running', () => {
    expect(tabIcon('running')).toBe('/icon_yellow.png');
  });

  it('is green when done', () => {
    expect(tabIcon('done')).toBe('/icon_green.png');
  });
});

describe('tabTitle', () => {
  it('is plain "BuddyNet" while idle', () => {
    expect(tabTitle('idle', null)).toBe('BuddyNet');
  });

  it('shows the live percentage while running', () => {
    expect(tabTitle('running', 42)).toBe('(42%) BuddyNet');
  });

  it('omits the percentage while running if progress is not yet known', () => {
    expect(tabTitle('running', null)).toBe('BuddyNet');
  });

  it('shows a checkmark when done', () => {
    expect(tabTitle('done', null)).toBe('✓ BuddyNet');
  });

  it('shows a cross when the job failed', () => {
    expect(tabTitle('failed', null)).toBe('✗ BuddyNet');
  });
});
