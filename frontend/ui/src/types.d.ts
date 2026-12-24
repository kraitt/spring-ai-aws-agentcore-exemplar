import type { TestingLibraryMatchers } from '@testing-library/jest-dom/matchers';

/**
 * Teaches bun:test's expect about the jest-dom matchers that test/setup.ts registers at
 * runtime. Vitest shipped this binding in `vitest/globals`; bun:test has no equivalent, so the
 * declaration is merged by hand or every toBeInTheDocument fails to typecheck.
 */
declare module 'bun:test' {
  interface Matchers<T> extends TestingLibraryMatchers<typeof expect.stringContaining, T> {}
  interface AsymmetricMatchers extends TestingLibraryMatchers<typeof expect.stringContaining, unknown> {}
}

/**
 * Stylesheets are imported for their side effect. `vite/client` used to declare these; with
 * Vite gone the bundler still handles them, but TypeScript needs telling they resolve.
 */
declare module '*.css' {
  const content: string;
  export default content;
}
