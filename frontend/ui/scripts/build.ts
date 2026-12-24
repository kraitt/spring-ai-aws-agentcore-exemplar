import { rm, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { emitFonts } from './fonts';

/**
 * The production build: bundles index.html and everything it reaches into the boot jar's
 * static resources, so one `mvn spring-boot:run` serves the API and the app together.
 *
 * The output directory sits outside the UI root, inside Maven's target/, which is why this
 * clears it explicitly rather than trusting a bundler flag.
 */
const OUT_DIR = join(import.meta.dir, '..', '..', 'target', 'classes', 'static');
const ROOT = join(import.meta.dir, '..');

await rm(OUT_DIR, { recursive: true, force: true });

const result = await Bun.build({
  entrypoints: [join(ROOT, 'index.html')],
  outdir: OUT_DIR,
  minify: true,
  sourcemap: 'none',
  // React resolves its development build unless the condition and NODE_ENV both say otherwise;
  // without this the bundle ships dev-only warnings and the slower reconciler.
  env: 'disable',
  define: { 'process.env.NODE_ENV': '"production"' },
  conditions: ['production'],
});

if (!result.success) {
  for (const log of result.logs) console.error(log);
  process.exit(1);
}

// The fonts are deliberately not part of the bundle - see scripts/fonts.ts for why - so the
// built HTML has to be told about them afterwards.
const href = await emitFonts(OUT_DIR);
const indexHtml = join(OUT_DIR, 'index.html');
const html = await readFile(indexHtml, 'utf8');
await writeFile(
  indexHtml,
  html.replace('</head>', `  <link rel="stylesheet" href="${href}">\n</head>`),
  'utf8',
);

for (const output of result.outputs) {
  const kb = (output.size / 1024).toFixed(2);
  console.log(`  ${output.path.replace(OUT_DIR, 'static')}  ${kb} KB`);
}
