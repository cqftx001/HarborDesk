import { defineConfig } from "vite";
export default defineConfig({
  server: { host: "127.0.0.1", proxy: { "/api": "http://127.0.0.1:8096" } },
  build: {
    outDir: "../src/main/resources/static",
    emptyOutDir: false,
    rollupOptions: {
      output: { entryFileNames: "app.js", assetFileNames: "style.css" },
    },
  },
});
