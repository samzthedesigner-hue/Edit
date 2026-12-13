export default {
  async fetch() {
    return new Response("Pinger running");
  },
  async scheduled(event, env, ctx) {
    ctx.waitUntil(fetch(env.RENDER_URL + "/"));
  }
};
