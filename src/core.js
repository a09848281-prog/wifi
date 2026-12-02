export const BYTES_PER_MB = 1_000_000;

function assertByteCount(value, fieldName) {
  const number = Number(value ?? 0);
  if (!Number.isSafeInteger(number) || number < 0) {
    throw new TypeError(fieldName + " must be a non-negative safe integer");
  }
  return number;
}

export function megabytesToBytes(value) {
  const megabytes = Number(value);
  if (!Number.isFinite(megabytes) || megabytes <= 0) {
    throw new TypeError("Megabytes must be a positive finite number");
  }
  const bytes = Math.round(megabytes * BYTES_PER_MB);
  if (!Number.isSafeInteger(bytes) || bytes <= 0) {
    throw new RangeError("The selected quota is outside the supported range");
  }
  return bytes;
}

export function calculateQuotaUsage(device, limitBytes) {
  if (!device || typeof device !== "object") {
    throw new TypeError("A device counter object is required");
  }
  const rxBytes = assertByteCount(device.rxBytes, "rxBytes");
  const txBytes = assertByteCount(device.txBytes, "txBytes");
  const limit = assertByteCount(limitBytes, "limitBytes");
  if (limit === 0) {
    throw new RangeError("limitBytes must be greater than zero");
  }
  const usedBytes = rxBytes + txBytes;
  if (!Number.isSafeInteger(usedBytes)) {
    throw new RangeError("Combined byte counter exceeds the safe integer range");
  }
  return {
    rxBytes,
    txBytes,
    usedBytes,
    limitBytes: limit,
    remainingBytes: Math.max(0, limit - usedBytes),
    percent: Math.min(100, (usedBytes / limit) * 100),
    exceeded: usedBytes >= limit
  };
}

export function normalizeDomain(input) {
  if (typeof input !== "string" || input.trim() === "") return null;
  const raw = input.trim();
  let parsed;
  try {
    parsed = new URL(raw.includes("://") ? raw : "https://" + raw);
  } catch {
    return null;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
  const hostname = parsed.hostname.toLowerCase().replace(/\.$/, "");
  if (!hostname || hostname.length > 253 || !/^[a-z0-9.-]+$/i.test(hostname)) return null;
  const labels = hostname.split(".");
  if (labels.some((label) => !label || label.length > 63 || !/^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/i.test(label))) return null;
  return hostname;
}

export function createDomainEvent({ deviceId, deviceName, domain, observedAt, method = "DNS" }) {
  const safeDomain = normalizeDomain(domain);
  if (!safeDomain) throw new TypeError("A valid domain name is required");
  const allowedMethods = new Set(["DNS", "TLS-METADATA", "AGENT-METADATA", "DEMO"]);
  if (!allowedMethods.has(method)) throw new TypeError("Unsupported observation method");
  const date = observedAt ? new Date(observedAt) : new Date();
  if (Number.isNaN(date.getTime())) throw new TypeError("observedAt must be a valid date");
  return {
    id: "site-" + date.getTime() + "-" + Math.random().toString(36).slice(2, 8),
    deviceId: String(deviceId || "unknown"),
    deviceName: String(deviceName || "Unknown device").slice(0, 80),
    domain: safeDomain,
    observedAt: date.toISOString(),
    method
  };
}

export function evaluateDevicePolicy({ device, quota, banMode = "block-internet", banned = false }) {
  const usage = quota && quota.enabled
    ? calculateQuotaUsage(device, quota.limitBytes)
    : null;
  let decision = "allow";
  let reason = "通常のアクセス";
  if (banned) {
    decision = banMode === "deny-wifi" ? "deny-wifi" : "block-internet";
    reason = banMode === "deny-wifi" ? "Wi-Fi接続拒否ポリシー" : "インターネット通信拒否ポリシー";
  } else if (usage && usage.exceeded) {
    decision = "block-internet";
    reason = "端末ごとの通信量上限に到達";
  }
  return { decision, reason, usage };
}
