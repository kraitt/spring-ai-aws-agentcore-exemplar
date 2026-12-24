// Where the component tests get Testing Library from. Importing it from here rather than from
// '@testing-library/react' directly is what makes the suite independent of the directory it was
// started in: `bunfig.toml` preloads test/setup.ts, but bun looks for bunfig.toml only in the
// directory it was invoked in and never in a parent, so `bun test` from the repo root would
// otherwise render into a DOM that was never registered and fail with `document is not defined`.
//
// A test file's static imports are evaluated as one graph, and nothing orders `screen` -- which
// binds to `document.body` the moment it is evaluated -- after the DOM registration in setup.ts.
// So the library is pulled in the way setup.ts pulls its own dependencies, from the body of this
// module, which runs only once the import below has finished. A static `export * from` would be
// part of that same graph and would lose the guarantee.
import { createRequire } from 'node:module';
import './setup';

const require = createRequire(import.meta.url);

const testingLibrary = require('@testing-library/react') as typeof import('@testing-library/react');
const { act, cleanup, fireEvent, screen, waitFor, within } = testingLibrary;
const { default: userEvent } = require(
  '@testing-library/user-event',
) as typeof import('@testing-library/user-event');

// The other half of running without the preload. A lifecycle hook belongs to the file that
// registered it, and this module is evaluated once, so the `afterEach(cleanup)` in setup.ts
// covers every file when preloaded and only the first file to import this one when not.
// Clearing before the render instead of after the test is the form that does not depend on
// when the hook was registered: either way a render starts against an empty document.
function clearFirst<Mount extends (...args: never[]) => unknown>(mount: Mount): Mount {
  return ((...args: never[]) => {
    cleanup();
    return mount(...args);
  }) as Mount;
}

const render = clearFirst(testingLibrary.render);
const renderHook = clearFirst(testingLibrary.renderHook);

// The surface the suite uses; extend it as tests reach for more of the API.
export { act, cleanup, fireEvent, render, renderHook, screen, userEvent, waitFor, within };
