import { BYTES_PER_MB, normalizeDomain } from "./core.js";

const STORAGE_KEY = "wifi-lab-console-state-v1";
const MAX_DEVICES = 500;
const MAX_SITE_EVENTS = 5000;
const MAX_EVENTS = 1000;

function safeText(value, fallback, maxLength = 120) {
  return typeof value === "string" && value.trim()
    ? value.trim().slice(0, maxLength)
    : fallback;
}

function safeCounter(value) {
  const number = Number(value ?? 0);
  return Number.isSafeInteger(number) && number >= 0 ? number : 0;
}

function safeIsoDate(value, fallback) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? fallback : date.toISOString();
}

export function createInitialState() {
  const now = Date.now();
  const ago = (minutes) => new Date(now - minutes * 60_000).toISOString();
  return {
    version: 1,
    devices: [
      { id: "demo-a22", name: "Galaxy A22 (DEMO)", type: "Android", ip: "192.168.50.11", mac: "02:00:00:00:00:11", status: "online", rxBytes: 620_000, txBytes: 180_000, lastSeen: ago(1) },
      { id: "demo-ipad", name: "iPad (DEMO)", type: "iPadOS", ip: "192.168.50.12", mac: "02:00:00:00:00:12", status: "online", rxBytes: 240_000, txBytes: 110_000, lastSeen: ago(3) },
      { id: "demo-pc", name: "Windows PC (DEMO)", type: "Windows", ip: "192.168.50.13", mac: "02:00:00:00:00:13", status: "online", rxBytes: 1_420_000, txBytes: 510_000, lastSeen: ago(2) },
      { id: "demo-unknown", name: "Unknown device (DEMO)", type: "Unknown", ip: "192.168.50.14", mac: "02:00:00:00:00:14", status: "offline", rxBytes: 70_000, txBytes: 30_000, lastSeen: ago(42) }
    ],
    siteEvents: [
      { id: "event-1", deviceId: "demo-a22", deviceName: "Galaxy A22 (DEMO)", domain: "example.org", observedAt: ago(4), method: "DEMO" },
      { id: "event-2", deviceId: "demo-ipad", deviceName: "iPad (DEMO)", domain: "developer.mozilla.org", observedAt: ago(13), method: "DEMO" },
      { id: "event-3", deviceId: "demo-pc", deviceName: "Windows PC (DEMO)", domain: "github.com", observedAt: ago(21), method: "DEMO" },
      { id: "event-4", deviceId: "demo-a22", deviceName: "Galaxy A22 (DEMO)", domain: "example.net", observedAt: ago(36), method: "DEMO" }
    ],
    policy: {
      quotaEnabled: true,
      limitBytes: BYTES_PER_MB,
      resetMode: "manual",
      banMode: "block-internet"
    },
    bans: {},
    events: [
      { id: "log-1", title: "デモネットワークを読み込みました", detail: "実ネットワークの端末情報ではありません", at: ago(1) },
      { id: "log-2", title: "通信量ポリシーを初期化しました", detail: "1 MB / 端末・RX + TX", at: ago(2) }
    ]
  };
}

export function sanitizeState(value) {
  const defaults = createInitialState();
  if (!value || typeof value !== "object" || Array.isArray(value) || value.version !== 1) {
    return defaults;
  }

  const devices = Array.isArray(value.devices) ? value.devices.slice(0, MAX_DEVICES).flatMap((device) => {
    if (!device || typeof device !== "object") return [];
    const id = safeText(device.id, "", 100);
    if (!/^[a-zA-Z0-9._-]+$/.test(id)) return [];
    return [{
      id,
      name: safeText(device.name, "Unknown device", 80),
      type: safeText(device.type, "Unknown", 40),
      ip: safeText(device.ip, "不明", 64),
      mac: safeText(device.mac, "不明", 32),
      status: device.status === "online" ? "online" : "offline",
      rxBytes: safeCounter(device.rxBytes),
      txBytes: safeCounter(device.txBytes),
      lastSeen: safeIsoDate(device.lastSeen, new Date(0).toISOString())
    }];
  }) : defaults.devices;

  const allowedMethods = new Set(["DNS", "TLS-METADATA", "AGENT-METADATA", "DEMO"]);
  const siteEvents = Array.isArray(value.siteEvents) ? value.siteEvents.slice(0, MAX_SITE_EVENTS).flatMap((item) => {
    if (!item || typeof item !== "object") return [];
    const domain = normalizeDomain(item.domain);
    if (!domain) return [];
    return [{
      id: safeText(item.id, "site-event", 120),
      deviceId: safeText(item.deviceId, "unknown", 100),
      deviceName: safeText(item.deviceName, "Unknown device", 80),
      domain,
      observedAt: safeIsoDate(item.observedAt, new Date(0).toISOString()),
      method: allowedMethods.has(item.method) ? item.method : "DEMO"
    }];
  }) : defaults.siteEvents;

  const rawPolicy = value.policy && typeof value.policy === "object" ? value.policy : {};
  const limit = Number(rawPolicy.limitBytes);
  const policy = {
    quotaEnabled: typeof rawPolicy.quotaEnabled === "boolean" ? rawPolicy.quotaEnabled : defaults.policy.quotaEnabled,
    limitBytes: Number.isSafeInteger(limit) && limit > 0 ? limit : defaults.policy.limitBytes,
    resetMode: ["manual", "daily", "session"].includes(rawPolicy.resetMode) ? rawPolicy.resetMode : "manual",
    banMode: ["deny-wifi", "block-internet"].includes(rawPolicy.banMode) ? rawPolicy.banMode : defaults.policy.banMode
  };

  const bans = Object.create(null);
  if (value.bans && typeof value.bans === "object" && !Array.isArray(value.bans)) {
    for (const [id, ban] of Object.entries(value.bans).slice(0, MAX_DEVICES)) {
      if (!/^[a-zA-Z0-9._-]+$/.test(id) || !ban || typeof ban !== "object") continue;
      bans[id] = {
        createdAt: safeIsoDate(ban.createdAt, new Date(0).toISOString()),
        mode: ["deny-wifi", "block-internet"].includes(ban.mode) ? ban.mode : policy.banMode,
        status: "pending-agent"
      };
    }
  }

  const events = Array.isArray(value.events) ? value.events.slice(0, MAX_EVENTS).flatMap((item) => {
    if (!item || typeof item !== "object") return [];
    return [{
      id: safeText(item.id, "event", 120),
      title: safeText(item.title, "イベント", 120),
      detail: safeText(item.detail, "", 240),
      at: safeIsoDate(item.at, new Date(0).toISOString())
    }];
  }) : defaults.events;

  return { version: 1, devices, siteEvents, policy, bans, events };
}

export function loadState() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return createInitialState();
    return sanitizeState(JSON.parse(raw));
  } catch {
    return createInitialState();
  }
}

export function saveState(state) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    return true;
  } catch {
    return false;
  }
}

export function clearSavedState() {
  try {
    localStorage.removeItem(STORAGE_KEY);
    return true;
  } catch {
    return false;
  }
}
