import { mkdir, readFile, writeFile, copyFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';

/**
 * The two @fontsource families, emitted as plain static files rather than bundled.
 *
 * Bun's CSS bundler inlines every url() it can resolve as a base64 data URI, and there is no
 * flag to opt out. For these fonts that is the wrong trade: the packages ship one subset per
 * script, each guarded by a unicode-range, so a browser downloads only the subsets the page
 * actually renders. Inlining them collapses that into a single render-blocking stylesheet
 * carrying every script's fonts — around 420 kB against the 18 kB of real CSS this app has.
 *
 * So the font CSS is kept out of the bundle: copied verbatim beside the woff2 files it names,
 * and linked from the built index.html. The relative url(./files/…) references keep working
 * because both families' files land in the same directory, and their names are already
 * prefixed per family.
 */
const FAMILIES = ['@fontsource-variable/inter', '@fontsource-variable/jetbrains-mono'];

/** Pulls the url(./files/x.woff2) targets out of a fontsource stylesheet. */
const referencedFiles = (css: string): string[] =>
  [...css.matchAll(/url\(\.\/files\/([^)]+)\)/g)].map((match) => match[1]!);

/**
 * Copies both families into `<outDir>/fonts` and returns the href to link, relative to the
 * built index.html.
 */
export const emitFonts = async (outDir: string): Promise<string> => {
  const fontsDir = join(outDir, 'fonts');
  await mkdir(join(fontsDir, 'files'), { recursive: true });

  const sheets: string[] = [];

  for (const family of FAMILIES) {
    // Resolved through the package's own exports, so this follows the installed copy rather
    // than assuming a node_modules layout bun may flatten differently.
    const indexCss = Bun.resolveSync(`${family}/index.css`, import.meta.dir);
    const css = await readFile(indexCss, 'utf8');
    sheets.push(css);

    await Promise.all(
      referencedFiles(css).map((file) =>
        copyFile(join(dirname(indexCss), 'files', file), join(fontsDir, 'files', file)),
      ),
    );
  }

  await writeFile(join(fontsDir, 'fonts.css'), sheets.join('\n'), 'utf8');
  return 'fonts/fonts.css';
};
