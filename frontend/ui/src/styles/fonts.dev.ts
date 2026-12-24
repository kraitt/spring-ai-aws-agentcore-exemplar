/**
 * The development-only entry point for the font stylesheet.
 *
 * This wrapper exists because the import below has to be static: Bun's dev server hoists every
 * stylesheet in the module graph into <link> tags on the page, and a dynamic import() of a .css
 * file has no JS module to register, so requiring one at runtime fails outright. A static import
 * is always included, though - it cannot sit behind main.tsx's NODE_ENV check - and the fonts
 * must stay out of the production bundle (see scripts/fonts.ts for why).
 *
 * Wrapping it in a module lets main.tsx import *this* dynamically instead: a TypeScript module
 * is a real node in the graph, so the dev server resolves it and picks up the stylesheet behind
 * it, while the production build folds the condition away and never reaches this file at all.
 */
import './fonts.dev.css';
