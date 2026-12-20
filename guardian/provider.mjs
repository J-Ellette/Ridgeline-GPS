const MAX_RETRY_MS = 300000;

function retryDelay(value, now) {
  if (typeof value === "number" && Number.isFinite(value)) return Math.max(0,Math.min(MAX_RETRY_MS,value*1000));
  if (typeof value !== "string") return undefined;
  if (/^\d+(\.\d+)?$/.test(value)) return Math.min(MAX_RETRY_MS,Number(value)*1000);
  const date = Date.parse(value);
  return Number.isFinite(date) ? Math.max(0,Math.min(MAX_RETRY_MS,date-now)) : undefined;
}

export function providerOutcome(status, body, retryAfter, now = Date.now()) {
  if (status >= 200 && status < 300) {
    const id = typeof body?.name === "string" ? body.name : typeof body?.id === "string" ? body.id : null;
    return id && id.length <= 256 ? {outcome:"accepted",providerId:id} : {outcome:"ambiguous"};
  }
  if (status === 429 || status === 408 || status >= 500 && status < 600)
    return {outcome:"retry",retryAfterMs:retryDelay(retryAfter,now)};
  if (status >= 400 && status < 500) return {outcome:"rejected"};
  return {outcome:"ambiguous"};
}
