/**
 * DEPRECATED: Do NOT edit or deploy this file.
 *
 * The canonical Cloudflare Worker, Durable Object (`MeloPairRoom`), and D1 database (`melopair_db`)
 * now live exclusively at:
 *   D:\melopair-cloudflare\src\index.ts
 *
 * Deploy from D:\melopair-cloudflare with:
 *   npx wrangler deploy
 */
export default {
  async fetch() {
    return new Response(
      JSON.stringify({
        error: "Deprecated worker stub. Deploy from D:\\melopair-cloudflare\\src\\index.ts instead.",
      }),
      {
        status: 410,
        headers: { "content-type": "application/json; charset=utf-8" },
      },
    );
  },
};
