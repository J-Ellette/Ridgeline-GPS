const SUPABASE = "https://qnvpwiercwyguxycrchz.supabase.co";

// The account page, Guardian, community board and planner can talk to Supabase.
export const ACCOUNT_CSP = [
  "default-src 'none'", "script-src 'self'", "worker-src 'self' blob:", "style-src 'self' 'unsafe-inline'", "img-src 'self' data: blob:",
  `connect-src 'self' ${SUPABASE}`, "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'",
].join("; ");

export const MAP_CSP = [
  "default-src 'none'", "script-src 'self'", "worker-src 'self' blob:", "style-src 'self' 'unsafe-inline'", "img-src 'self' data: blob:",
  "connect-src 'self'", "font-src 'self'", "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'",
].join("; ");

export const PLANNER_CSP = MAP_CSP.replace("connect-src 'self'", `connect-src 'self' ${SUPABASE}`);
