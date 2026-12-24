import { GlobalRegistrator } from '@happy-dom/global-registrator';

// Registered before anything that touches the DOM is imported: Testing Library binds to
// `document` at module scope, so a static import of it here would run against a global that
// does not exist yet. The dynamic imports below are what keep this ordering honest.
GlobalRegistrator.register();

const { afterEach, expect } = await import('bun:test');
const { cleanup } = await import('@testing-library/react');
const matchers = await import('@testing-library/jest-dom/matchers');

expect.extend(matchers as never);

// Vitest's globals:true did this implicitly; bun:test does not, and without it the DOM leaks
// between tests and queries start matching nodes rendered by an earlier one.
afterEach(() => {
  cleanup();
});
