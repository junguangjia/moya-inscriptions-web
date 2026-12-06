/** Native intercepts this navigation after the editor finishes its existing leave flow. */
export const GET = () =>
  new Response(null, {
    status: process.env.NODE_ENV !== "development" ? 404 : 204,
    headers: { "Cache-Control": "no-store" },
  });
