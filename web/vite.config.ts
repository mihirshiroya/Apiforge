import { defineConfig } from "vite";
export default defineConfig({
  server: {
    strictPort: true,
    proxy: {
      "^/try/[a-f0-9-]{36}/": {
        target: "http://127.0.0.1:8081",
        configure(proxy) {
          proxy.on("proxyReq", (out, req) => {
            const parts = req.url!.split("/");
            out.setHeader("Host", parts[2] + ".localhost");
            out.path = "/" + parts.slice(3).join("/");
            out.removeHeader("cookie");
            out.removeHeader("origin");
          });
        },
      },
      "/api": "http://127.0.0.1:8080",
      ...Object.fromEntries(
        ["control", "gateway", "worker"].map((name, i) => [
          "/health/" + name,
          {
            target: "http://127.0.0.1:" + (8080 + i),
            rewrite: () => "/actuator/health",
          },
        ]),
      ),
    },
  },
});
