const SUPABASE = "https://qnvpwiercwyguxycrchz.supabase.co";

// The account page, Guardian and the community board talk to Supabase and draw maps and photos; no other page may.
export const ACCOUNT_CSP = [
  "default-src 'none'", "script-src 'self'", "worker-src 'self' blob:", "style-src 'self' 'unsafe-inline'", "img-src 'self' data: blob:",
  `connect-src 'self' ${SUPABASE}`, "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'",
].join("; ");

export const MAP_CSP = [
  "default-src 'none'", "script-src 'self'", "worker-src 'self' blob:", "style-src 'self' 'unsafe-inline'", "img-src 'self' data: blob:",
  "connect-src 'self'", "font-src 'self'", "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'",
].join("; ");
