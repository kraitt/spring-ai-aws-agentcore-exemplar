import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import './styles/global.css';

// The production build links the fonts as static files from index.html; only the dev server
// needs them bundled. The condition is constant-folded at build time, so this import is not
// part of the production bundle. It points at a module rather than the stylesheet directly -
// see styles/fonts.dev.ts, which explains why that indirection is load-bearing.
if (process.env.NODE_ENV !== 'production') {
  await import('./styles/fonts.dev');
}

const container = document.getElementById('root');
if (!container) {
  throw new Error('index.html is missing its #root element');
}

createRoot(container).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
