import test from "node:test";
import assert from "node:assert/strict";
import { BYTES_PER_MB, megabytesToBytes, calculateQuotaUsage, normalizeDomain, createDomainEvent, evaluateDevicePolicy } from "../src/core.js";
import { sanitizeState } from "../src/store.js";

test("1 MB is represented as 1,000,000 bytes", () => {
  assert.equal(BYTES_PER_MB, 1_000_000);
  assert.equal(megabytesToBytes(1), 1_000_000);
});

test("quota adds receive and transmit counters", () => {
  const usage = calculateQuotaUsage({ rxBytes: 600_000, txBytes: 399_999 }, 1_000_000);
  assert.equal(usage.usedBytes, 999_999);
  assert.equal(usage.remainingBytes, 1);
  assert.equal(usage.exceeded, false);
});

test("quota is reached exactly at the configured boundary", () => {
  const usage = calculateQuotaUsage({ rxBytes: 600_000, txBytes: 400_000 }, 1_000_000);
  assert.equal(usage.exceeded, true);
  assert.equal(usage.remainingBytes, 0);
  assert.equal(usage.percent, 100);
});

test("invalid or unsafe counters are rejected", () => {
  assert.throws(() => calculateQuotaUsage({ rxBytes: -1, txBytes: 0 }, 100), TypeError);
  assert.throws(() => calculateQuotaUsage({ rxBytes: 0.5, txBytes: 0 }, 100), TypeError);
  assert.throws(() => calculateQuotaUsage({ rxBytes: 0, txBytes: 0 }, 0), RangeError);
});

test("domain normalization stores hostname only, not URL path or query", () => {
  assert.equal(normalizeDomain("https://Example.com/account/login?next=private"), "example.com");
  assert.equal(normalizeDomain("www.example.org./path"), "www.example.org");
  assert.equal(normalizeDomain("javascript:alert(1)"), null);
});

test("domain event schema contains no full URL or credentials", () => {
  const event = createDomainEvent({
    deviceId: "device-1",
    deviceName: "Lab device",
    domain: "https://example.com/path?token=secret",
    observedAt: "2026-12-02T10:00:00.000Z",
    method: "DNS"
  });
  assert.equal(event.domain, "example.com");
  assert.equal("url" in event, false);
  assert.equal("password" in event, false);
  assert.equal("query" in event, false);
});

test("ban and quota policies only produce explicit decisions", () => {
  const quota = { enabled: true, limitBytes: 1_000_000 };
  const device = { rxBytes: 600_000, txBytes: 400_000 };
  assert.equal(evaluateDevicePolicy({ device, quota }).decision, "block-internet");
  assert.equal(evaluateDevicePolicy({ device: { rxBytes: 0, txBytes: 0 }, quota, banned: true, banMode: "deny-wifi" }).decision, "deny-wifi");
  assert.equal(evaluateDevicePolicy({ device: { rxBytes: 0, txBytes: 0 }, quota }).decision, "allow");
});

test("stored browser state is sanitized before rendering", () => {
  const safe = sanitizeState({
    version: 1,
    devices: [
      { id: "device-1", name: "<script>bad</script>", rxBytes: -99, txBytes: 5, status: "online" },
      { id: "bad id", rxBytes: 100, txBytes: 100 }
    ],
    siteEvents: [
      { id: "site-1", deviceId: "device-1", domain: "https://example.com/private/path?token=abc", method: "DNS" },
      { id: "site-2", domain: "javascript:alert(1)" }
    ],
    policy: { limitBytes: -1, quotaEnabled: true, banMode: "unsafe-value" },
    bans: { "device-1": { mode: "unsafe-value" } },
    events: []
  });
  assert.equal(safe.devices.length, 1);
  assert.equal(safe.devices[0].rxBytes, 0);
  assert.equal(safe.siteEvents.length, 1);
  assert.equal(safe.siteEvents[0].domain, "example.com");
  assert.equal(safe.policy.limitBytes, BYTES_PER_MB);
  assert.equal(safe.policy.banMode, "block-internet");
  assert.equal(safe.bans["device-1"].mode, "block-internet");
});
