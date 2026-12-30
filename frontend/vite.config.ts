import { defineConfig } from "vite";
import tailwindcss from "@tailwindcss/vite";
export default defineConfig({
  plugins: [tailwindcss()],
  server: {
    proxy: {
      "^/(api/|oauth2/|login/oauth2/)":
        process.env.GATEWAY_URL || "http://127.0.0.1:8080",
    },
  },
});
