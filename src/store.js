import { BYTES_PER_MB } from "./core.js";

const STORAGE_KEY = "wifi-lab-console-state-v1";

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

export function loadState() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return createInitialState();
    const value = JSON.parse(raw);
    if (!value || value.version !== 1 || !Array.isArray(value.devices) || !Array.isArray(value.siteEvents)) {
      return createInitialState();
    }
    return value;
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
