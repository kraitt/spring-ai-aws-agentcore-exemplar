import { join } from 'node:path';

/**
 * Serves the built bundle exactly as it sits in the jar, with no backend behind it.
 *
 * This is for checking that the production build itself is sound - that the fonts resolve and
 * the bundle boots. Every /api call 404s, so the app will not get past its session check; use
 * `mvn spring-boot:run` to see it working end to end.
 */
const ROOT = join(import.meta.dir, '..', '..', 'target', 'classes', 'static');
const PORT = Number(process.env.PORT ?? 4173);

const server = Bun.serve({
  port: PORT,
  async fetch(request) {
    const { pathname } = new URL(request.url);

    // Anything unrouted falls back to the shell, as the Spring application does.
    const file = Bun.file(join(ROOT, pathname === '/' ? 'index.html' : pathname));
    if (await file.exists()) return new Response(file);

    if (pathname.startsWith('/api')) {
      return Response.json({ error: 'No backend behind `preview`' }, { status: 404 });
    }
    return new Response(Bun.file(join(ROOT, 'index.html')));
  },
});

console.log(`  Preview  ${server.url}  (no backend - /api 404s)`);
