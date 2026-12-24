import index from '../index.html';

/**
 * The development server: the app on :5173, with /api proxied to the Spring backend on :8080.
 *
 * The proxy is the whole point. In production the BFF is same-origin - one jar serves both -
 * so the session cookie is a plain same-origin cookie with no CORS or SameSite exceptions to
 * arrange. Proxying keeps that true in development, so there is one set of cookie semantics to
 * reason about rather than two.
 */
const BACKEND = process.env.BFF_ORIGIN ?? 'http://localhost:8080';
const PORT = Number(process.env.PORT ?? 5173);

/**
 * Forwards a request to the backend untouched.
 *
 * The response is returned as it arrives rather than buffered: the chat endpoint streams the
 * supervisor's answer, and collecting it here would turn a token-by-token reply into one that
 * lands all at once.
 */
const proxy = async (request: Request): Promise<Response> => {
  const incoming = new URL(request.url);
  const target = new URL(incoming.pathname + incoming.search, BACKEND);

  try {
    return await fetch(target, {
      method: request.method,
      headers: request.headers,
      body: request.body,
      // Required by fetch whenever a request carries a streaming body.
      duplex: 'half',
      // The browser should see the backend's redirect, not its resolution.
      redirect: 'manual',
    } as RequestInit);
  } catch (cause) {
    console.error(`[dev] ${request.method} ${incoming.pathname} -> ${BACKEND} failed:`, cause);
    return Response.json(
      { error: `The backend is not reachable at ${BACKEND}. Start it with: mvn spring-boot:run` },
      { status: 502 },
    );
  }
};

const server = Bun.serve({
  port: PORT,
  development: { hmr: true, console: true },
  routes: {
    // Listed before the catch-all so API calls are proxied rather than answered with the shell.
    '/api/*': proxy,
    '/*': index,
  },
});

console.log(`  UI       ${server.url}`);
console.log(`  /api  -> ${BACKEND}`);
