import { defineConfig } from "vite";
export default defineConfig({
  server: {
    strictPort: true,
    proxy: {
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
