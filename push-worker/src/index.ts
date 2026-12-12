// BP: Worker entry point. Deployment is Mahmoud's (see README) —
// nothing in this repo deploys, and no secret lives here.
import { handleNotify, type Env } from "./handler";

export { RateLimiter } from "./durableObject";
export type { Env };

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    try {
      return await handleNotify(request, env);
    } catch (error) {
      // Never echo internals (or anything secret-derived) to the
      // caller; the log line carries the message for wrangler tail.
      console.log(`notify failed: ${error instanceof Error ? error.message : "unknown"}`);
      return new Response(JSON.stringify({ error: "internal" }), {
        status: 500,
        headers: { "content-type": "application/json" },
      });
    }
  },
};
