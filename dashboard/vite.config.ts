import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";

function cleanConfigValue(value: string | undefined): string {
  return (value ?? "").trim().replace(/^(['"])(.*)\1$/, "$2").trim();
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), "");
  const publishableKey =
    cleanConfigValue(env.VITE_SUPABASE_PUBLISHABLE_KEY) ||
    cleanConfigValue(env.VITE_SUPABASE_ANON_KEY);

  if (
    publishableKey &&
    (publishableKey.toLowerCase().startsWith("sb_secret_") || publishableKey.startsWith("eyJ"))
  ) {
    throw new Error(
      "VITE_SUPABASE_PUBLISHABLE_KEY must be a publishable key, not a Supabase secret or service_role key.",
    );
  }

  return {
    plugins: [react(), tailwindcss()],
  };
});
