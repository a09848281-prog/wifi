import { BYTES_PER_MB, calculateQuotaUsage, megabytesToBytes, evaluateDevicePolicy } from "./src/core.js";
import { createInitialState, loadState, saveState, clearSavedState } from "./src/store.js";

const pageContent = document.getElementById("pageContent");
const viewTitle = document.getElementById("viewTitle");
const toast = document.getElementById("toast");
const titles = {
  dashboard: "ダッシュボード",
  "access-point": "アクセスポイント",
  devices: "接続端末",
  "network-map": "ネットワークマップ",
  sites: "サイト履歴",
  analyzer: "通信解析",
  traffic: "通信量・制限",
  security: "Security Lab",
  reports: "レポート",
  settings: "設定"
};
let state = loadState();
let activeView = "dashboard";
let toastTimer;

function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>"']/g, (character) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
  })[character]);
}

function showToast(message) {
  toast.textContent = message;
  toast.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove("show"), 2400);
}

function persist(message) {
  const saved = saveState(state);
  if (!saved) showToast("保存できませんでした。ブラウザーの保存領域を確認してください。");
  else if (message) showToast(message);
}

function formatBytes(value) {
  const bytes = Math.max(0, Number(value) || 0);
  if (bytes < 1000) return Math.round(bytes) + " B";
  if (bytes < BYTES_PER_MB) return (bytes / 1000).toFixed(1) + " KB";
  return (bytes / BYTES_PER_MB).toFixed(2) + " MB";
}

function formatTime(value) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "日時不明";
  return new Intl.DateTimeFormat("ja-JP", { month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit" }).format(date);
}

function getUsage(device) {
  return calculateQuotaUsage(device, state.policy.limitBytes);
}

function getBan(deviceId) {
  return state.bans[deviceId] || null;
}

function getDecision(device) {
  const ban = getBan(device.id);
  return evaluateDevicePolicy({
    device,
    quota: { enabled: state.policy.quotaEnabled, limitBytes: state.policy.limitBytes },
    banMode: ban ? ban.mode : state.policy.banMode,
    banned: Boolean(ban)
  });
}

function statCard(label, value, foot, icon) {
  return '<section class="card"><div class="stat-top"><span class="stat-label">' + label + '</span><span class="stat-icon">' + icon + '</span></div><div class="stat-value">' + value + '</div><div class="stat-foot">' + foot + '</div></section>';
}

function eventList(items) {
  if (!items.length) return '<div class="empty-state">イベントはありません。</div>';
  return '<div class="list">' + items.map((item) =>
    '<div class="list-item"><div class="event-icon">•</div><div class="event-body"><div class="event-title">' + escapeHtml(item.title) + '</div><div class="event-meta">' + escapeHtml(item.detail || "") + ' · ' + formatTime(item.at) + '</div></div></div>'
  ).join("") + '</div>';
}

function dashboardView() {
  const online = state.devices.filter((device) => device.status === "online").length;
  const totalBytes = state.devices.reduce((sum, device) => sum + device.rxBytes + device.txBytes, 0);
  const recent = [...state.events].sort((a, b) => new Date(b.at) - new Date(a.at)).slice(0, 5);
  const recentSites = [...state.siteEvents].sort((a, b) => new Date(b.observedAt) - new Date(a.observedAt)).slice(0, 5);
  return '<div class="grid stats-grid">' +
    statCard("登録端末（デモ）", state.devices.length, "実機エージェント未接続", "▦") +
    statCard("オンライン（デモ）", online, "サンプル状態", "●") +
    statCard("合計通信量（デモ）", formatBytes(totalBytes), "RX + TX の合計", "⇄") +
    statCard("サイトイベント（デモ）", state.siteEvents.length, "ドメイン名のみ", "◎") +
    '</div><div class="grid two-col"><section class="card"><div class="card-head"><h2>最近の端末</h2><button class="button" data-view="devices">端末一覧</button></div>' +
    devicesTable(state.devices.slice(0, 4), false) +
    '</section><section class="card"><div class="card-head"><h2>システムイベント</h2><span class="pill amber">DEMO</span></div>' +
    eventList(recent) +
    '</section><section class="card"><div class="card-head"><h2>最近確認したドメイン</h2><button class="button" data-view="sites">履歴を表示</button></div>' +
    siteTable(recentSites, false) +
    '</section><section class="card"><h2 class="section-title">現在の適用状態</h2><div class="notice">通信量ポリシーは保存されていますが、Windows / Android Agent が未接続のため実ネットワークには適用されていません。</div><p class="small muted">1 MB = 1,000,000 bytes。端末ごとに RX + TX を合算します。</p></section></div>';
}

function accessPointView() {
  return '<div class="notice blue">この画面は対応状態を表示します。現在、実アクセスポイントを操作するネイティブAgentはまだ接続されていません。未実装の開始ボタンで動作したように見せることはありません。</div>' +
    '<div class="grid two-col" style="margin-top:16px"><section class="card platform-card"><div class="platform-icon">▣</div><div><h2>Windows PC</h2><p class="small muted">Wi-Fiアダプター、Windowsのバージョン、Mobile Hotspot対応状態をAgentが検査する設計です。</p></div><div><span class="pill amber">Agent未接続</span></div><button class="button" disabled>アクセスポイント開始（未対応）</button></section>' +
    '<section class="card platform-card"><div class="platform-icon">▯</div><div><h2>Android</h2><p class="small muted">LocalOnlyHotspotによるローカル専用APと、OS管理のテザリングを区別します。LocalOnlyHotspotは通常インターネット共有を提供しません。</p></div><div><span class="pill amber">Agent未接続</span></div><button class="button" disabled>アクセスポイント開始（未対応）</button></section></div>' +
    '<section class="card" style="margin-top:16px"><h2 class="section-title">安全な検証ネットワークの基本設定（予定）</h2><div class="form-grid"><div class="field"><label>SSID</label><input value="WiFi-Lab-Test" disabled></div><div class="field"><label>暗号化</label><select disabled><option>WPA2 / WPA3（OS対応に従う）</option></select></div><div class="field full"><span class="field-help">実際のSSID・パスワード設定と開始 / 停止は、プラットフォーム別Agentの実装と実機試験後に有効化します。</span></div></div></section>';
}

function devicesTable(devices, controls = true) {
  if (!devices.length) return '<div class="empty-state">端末はありません。</div>';
  return '<div class="table-wrap"><table><thead><tr><th>端末</th><th>IPアドレス</th><th>状態</th><th>通信量（RX + TX）</th><th>ポリシー</th>' + (controls ? '<th>操作</th>' : '') + '</tr></thead><tbody>' +
    devices.map((device) => {
      const usage = getUsage(device);
      const ban = getBan(device.id);
      const policy = ban ? '<span class="pill amber">' + (ban.mode === "deny-wifi" ? "Wi-Fi接続拒否・未適用" : "WAN遮断・未適用") + '</span>' : !state.policy.quotaEnabled ? '<span class="pill gray">上限OFF</span>' : usage.exceeded ? '<span class="pill red">上限到達・未適用</span>' : '<span class="pill gray">通常</span>';
      return '<tr><td><span class="device-name">' + escapeHtml(device.name) + '</span><span class="subtext">' + escapeHtml(device.type) + ' · ' + escapeHtml(device.mac) + '</span></td>' +
        '<td>' + escapeHtml(device.ip) + '</td><td><span class="pill ' + (device.status === "online" ? 'green' : 'gray') + '">' + (device.status === "online" ? 'オンライン' : 'オフライン') + '</span></td>' +
        '<td>' + formatBytes(usage.usedBytes) + ' / ' + formatBytes(state.policy.limitBytes) + '</td><td>' + policy + '</td>' +
        (controls ? '<td><div class="button-row"><button class="button ' + (ban ? '' : 'danger') + '" data-action="toggle-ban" data-id="' + escapeHtml(device.id) + '">' + (ban ? 'BAN解除' : 'BAN設定') + '</button><button class="button" data-action="add-demo-traffic" data-id="' + escapeHtml(device.id) + '">デモ通信 +150 KB</button></div></td>' : '') +
        '</tr>';
    }).join("") + '</tbody></table></div>';
}

function devicesView() {
  return '<section class="card"><div class="card-head"><div><h2>接続端末</h2><p class="small muted">サンプル端末です。実ネットワークのスキャン結果ではありません。</p></div><span class="pill amber">DEMO</span></div>' +
    devicesTable(state.devices, true) +
    '<div class="notice" style="margin-top:14px">BAN操作はポリシーとして保存されます。Agent未接続のため、現時点ではWi-Fi接続拒否・インターネット遮断は実行されません。</div></section>';
}

function siteTable(items, showMethod = true) {
  if (!items.length) return '<div class="empty-state">サイト履歴はありません。</div>';
  return '<div class="table-wrap"><table><thead><tr><th>時刻</th><th>端末</th><th>確認できたドメイン</th>' + (showMethod ? '<th>観測方法</th>' : '') + '</tr></thead><tbody>' +
    items.map((item) => '<tr><td>' + formatTime(item.observedAt) + '</td><td>' + escapeHtml(item.deviceName) + '</td><td><strong>' + escapeHtml(item.domain) + '</strong></td>' + (showMethod ? '<td>' + escapeHtml(item.method) + '</td>' : '') + '</tr>').join("") +
    '</tbody></table></div>';
}


function networkMapView() {
  const online = state.devices.filter((device) => device.status === "online");
  return '<div class="notice blue">Network Mapperの画面案です。現在の端末はデモデータで、実LAN探索・機種推定・トポロジー検出はまだ動作していません。</div>' +
    '<section class="card" style="margin-top:16px"><div class="card-head"><h2>ネットワーク構成図</h2><span class="pill amber">DEMO</span></div>' +
    '<div class="topology-map"><div class="topology-center"><strong>WiFi Lab Gateway</strong><span>192.168.50.1 · Demo</span></div><div class="topology-connector"></div><div class="topology-nodes">' +
    online.map((device) => '<div class="topology-node"><strong>' + escapeHtml(device.name) + '</strong><span>' + escapeHtml(device.ip) + '</span><small>' + escapeHtml(device.type) + '</small></div>').join("") +
    '</div></div></section>' +
    '<section class="card" style="margin-top:16px"><h2 class="section-title">検出方式（実装予定）</h2><div class="grid two-col">' +
    '<div><h3>ローカル情報</h3><p class="small muted">近隣テーブル、mDNS、SSDPなど、許可されたネットワークで確認できる情報を組み合わせます。</p></div>' +
    '<div><h3>機種・OSの推定</h3><p class="small muted">MACベンダーや公開された応答情報から推定します。ランダムMACや応答制限があるため、全端末・正確な機種名を保証しません。</p></div>' +
    '</div></section>';
}

function analyzerView() {
  const protocolRows = [
    ["DNS", "ドメイン問い合わせ", "検出元が対応する場合"],
    ["TLS", "暗号化通信のメタデータ", "本文・パスワードは対象外"],
    ["TCP / UDP", "接続先IP・ポート・通信量", "メタデータのみ"],
    ["HTTP", "検証用HTTP通信の基本情報", "許可済みラボに限定"]
  ];
  return '<div class="notice blue">通信解析の画面案です。現在はサンプル表示のみです。実パケットの取得・リアルタイム解析は未実装です。</div>' +
    '<div class="grid two-col" style="margin-top:16px"><section class="card"><div class="card-head"><h2>プロトコル分類</h2><span class="pill amber">DEMO</span></div>' +
    protocolRows.map((row, index) => '<div style="margin:14px 0"><div class="card-head"><strong style="font-size:11px">' + row[0] + '</strong><span class="small muted">' + row[1] + '</span></div><div class="progress"><span style="width:' + [72, 84, 56, 28][index] + '%"></span></div><div class="small muted" style="margin-top:5px">' + row[2] + '</div></div>').join("") +
    '</section><section class="card"><h2 class="section-title">解析対象</h2><div class="list">' +
    '<div class="list-item"><div class="event-icon">D</div><div class="event-body"><div class="event-title">DNSメタデータ</div><div class="event-meta">観測可能なドメインのみ</div></div></div>' +
    '<div class="list-item"><div class="event-icon">T</div><div class="event-body"><div class="event-title">TLS / TCP / UDP</div><div class="event-meta">接続先・プロトコル・通信量</div></div></div>' +
    '<div class="list-item"><div class="event-icon">H</div><div class="event-body"><div class="event-title">HTTP（検証用）</div><div class="event-meta">自分で用意したテスト通信に限定</div></div></div>' +
    '</div></section></div><section class="card" style="margin-top:16px"><h2 class="section-title">解析上の制約</h2><p class="small muted">HTTPSの本文、具体的なページURL、検索語、認証情報を盗み見る機能はありません。VPNや暗号化DNSでは観測できない場合があり、取得できない情報を推測して表示しません。</p></section>';
}

function sitesView() {
  const items = [...state.siteEvents].sort((a, b) => new Date(b.observedAt) - new Date(a.observedAt));
  return '<section class="card"><div class="card-head"><div><h2>サイト履歴</h2><p class="small muted">ドメイン名と観測時刻のみ。フルURL、パス、クエリ、ページ本文は保存しません。</p></div><div class="button-row"><button class="button" data-action="export-csv">CSV出力</button></div></div>' +
    siteTable(items, true) + '<div class="notice blue" style="margin-top:14px">HTTPSでは通常、URLのパスやクエリは暗号化されています。DNS over HTTPSやVPN等ではドメインを確認できない場合があります。ここに表示される行はデモデータです。</div></section>';
}

function trafficView() {
  return '<div class="grid two-col"><section class="card"><h2 class="section-title">端末ごとの通信量上限</h2><p class="small muted">RX（受信）+ TX（送信）の合計で計算します。上限到達後の実遮断には対応Agentが必要です。</p>' +
    '<form id="quotaForm" class="form-grid"><div class="field"><label for="limitMb">上限（MB / 端末）</label><input id="limitMb" name="limitMb" type="number" min="0.01" max="100000" step="0.01" value="' + (state.policy.limitBytes / BYTES_PER_MB) + '" required><span class="field-help">1 MB = 1,000,000 bytes。0.01 MB単位。</span></div>' +
    '<div class="field"><label for="resetMode">カウントのリセット</label><select id="resetMode" name="resetMode"><option value="manual"' + (state.policy.resetMode === "manual" ? ' selected' : '') + '>管理者が手動リセット</option><option value="daily"' + (state.policy.resetMode === "daily" ? ' selected' : '') + '>毎日（Agent実装後）</option><option value="session"' + (state.policy.resetMode === "session" ? ' selected' : '') + '>接続セッションごと（Agent実装後）</option></select></div>' +
    '<div class="field"><label for="banMode">BAN方式</label><select id="banMode" name="banMode"><option value="block-internet"' + (state.policy.banMode === "block-internet" ? ' selected' : '') + '>Wi-Fi接続は維持・インターネット遮断</option><option value="deny-wifi"' + (state.policy.banMode === "deny-wifi" ? ' selected' : '') + '>Wi-Fi接続そのものを拒否</option></select><span class="field-help">端末ごとのBANボタンに適用。Agent未接続のため未適用です。</span></div>' +
    '<label class="inline-check full"><input type="checkbox" name="quotaEnabled" ' + (state.policy.quotaEnabled ? 'checked' : '') + '> 通信量上限を有効にする</label>' +
    '<div class="field full"><label>上限到達時の動作</label><select disabled><option>インターネット通信を遮断（Agent実装後）</option></select></div>' +
    '<div class="full button-row"><button class="button primary" type="submit">設定を保存</button><button class="button" type="button" data-action="reset-quotas">デモ通信量をリセット</button></div></form></section>' +
    '<section class="card"><h2 class="section-title">端末別の使用状況</h2>' + state.devices.map((device) => {
      const usage = getUsage(device);
      return '<div style="margin:14px 0"><div class="card-head"><strong style="font-size:11px">' + escapeHtml(device.name) + '</strong><span class="small muted">' + formatBytes(usage.usedBytes) + ' / ' + formatBytes(usage.limitBytes) + '</span></div><div class="progress"><span style="width:' + usage.percent + '%"></span></div><div class="small muted" style="margin-top:5px">' + (usage.exceeded ? '上限到達（遮断は未適用）' : '残り ' + formatBytes(usage.remainingBytes)) + '</div></div>';
    }).join("") + '</section></div><div class="notice" style="margin-top:16px">この画面の通信量はデモ端末のカウンターです。実通信を測定・制限しているわけではありません。Agent未接続の間、通信は遮断されません。</div>';
}

function securityView() {
  return '<div class="grid two-col"><section class="card"><div class="card-head"><h2>フィッシング対策の模擬演習</h2><span class="pill green">安全な演習</span></div>' +
    '<p class="small muted">実在サービスのログイン画面を複製せず、認証情報を入力させない教材です。</p>' +
    '<div class="grid" style="grid-template-columns:repeat(2,minmax(0,1fr));gap:10px"><div class="card" style="box-shadow:none;background:#f9fbfe"><h3>不審なアカウント警告</h3><p class="small muted">緊急性をあおる文面の見分け方</p><button class="button" data-action="open-training" data-kind="alert">演習を表示</button></div><div class="card" style="box-shadow:none;background:#f9fbfe"><h3>偽Wi-Fiログイン誘導</h3><p class="small muted">SSID・接続先・証明書の確認</p><button class="button" data-action="open-training" data-kind="wifi">演習を表示</button></div></div>' +
    '<div id="trainingPanel" class="notice blue" style="margin-top:14px">演習を選択すると、この欄に学習ポイントが表示されます。</div></section>' +
    '<section class="card"><h2 class="section-title">SETについて</h2><p class="small muted">Social-Engineer Toolkitは攻撃的な機能も含むため、このアプリには実行機能を組み込みません。代わりに、フィッシングの兆候・安全な検証手順・改善策を学ぶ教材を配置します。</p><div class="notice">実パスワード、Cookie、セッショントークンを入力・保存・送信する機能はありません。</div></section></div>';
}

function reportsView() {
  const online = state.devices.filter((device) => device.status === "online").length;
  return '<div class="grid stats-grid">' + statCard("端末数", state.devices.length, "デモデータ", "▦") +
    statCard("オンライン", online, "デモ状態", "●") +
    statCard("サイト記録", state.siteEvents.length, "ドメインイベント", "◎") +
    statCard("BAN設定", Object.keys(state.bans).length, "Agent未適用", "⊘") + '</div>' +
    '<section class="card"><div class="card-head"><h2>レポート出力</h2><button class="button primary" data-action="export-csv">サイト履歴CSV</button></div><p class="small muted">現在のレポートはブラウザーに保存されたデモ情報に基づきます。実機の診断結果ではありません。</p>' +
    '<div class="notice blue">実ネットワークの診断レポートは、対応Agentと実機検証が完了した後に追加します。</div></section>';
}

function settingsView() {
  return '<div class="grid two-col"><section class="card"><h2 class="section-title">保存データ</h2><p class="small muted">設定・デモ履歴はこのブラウザーのローカルストレージに保存されます。WindowsとAndroid間では自動同期されません。</p><div class="button-row"><button class="button" data-action="export-csv">サイト履歴CSV</button><button class="button danger" data-action="reset-all">デモデータを初期化</button></div></section>' +
    '<section class="card"><h2 class="section-title">Agent接続</h2><p class="small muted">Windows Agent / Android Agent はまだ接続されていません。現在はUIとポリシー計算のみ利用できます。</p><span class="pill amber">未接続</span></section></div>' +
    '<section class="card" style="margin-top:16px"><h2 class="section-title">プライバシー</h2><p class="small muted">保存するサイト情報はドメイン単位です。フルURL、ページ内容、パスワード、Cookieは収集しません。</p></section>';
}

function render() {
  viewTitle.textContent = titles[activeView] || titles.dashboard;
  document.querySelectorAll(".nav-link").forEach((button) => button.classList.toggle("active", button.dataset.view === activeView));
  const views = {
    dashboard: dashboardView,
    "access-point": accessPointView,
    devices: devicesView,
    "network-map": networkMapView,
    sites: sitesView,
    analyzer: analyzerView,
    traffic: trafficView,
    security: securityView,
    reports: reportsView,
    settings: settingsView
  };
  pageContent.innerHTML = (views[activeView] || dashboardView)();
}

function navigate(view) {
  if (!titles[view]) return;
  activeView = view;
  render();
  pageContent.focus({ preventScroll: true });
}

function exportCsv() {
  const rows = [["observed_at", "device_name", "domain", "method"]];
  state.siteEvents.forEach((item) => rows.push([item.observedAt, item.deviceName, item.domain, item.method]));
  const csv = rows.map((row) => row.map((cell) => '"' + String(cell).replace(/"/g, '""') + '"').join(",")).join("\r\n");
  const blob = new Blob(["\uFEFF" + csv], { type: "text/csv;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = "wifi-site-history.csv";
  link.click();
  URL.revokeObjectURL(url);
  showToast("CSVを出力しました。");
}

document.addEventListener("click", (event) => {
  const viewButton = event.target.closest("[data-view]");
  if (viewButton) {
    navigate(viewButton.dataset.view);
    return;
  }
  const actionButton = event.target.closest("[data-action]");
  if (!actionButton) return;
  const action = actionButton.dataset.action;
  const id = actionButton.dataset.id;
  if (action === "toggle-ban") {
    if (state.bans[id]) delete state.bans[id];
    else state.bans[id] = { createdAt: new Date().toISOString(), mode: state.policy.banMode, status: "pending-agent" };
    state.events.unshift({ id: "log-" + Date.now(), title: state.bans[id] ? "BANポリシーを保存しました" : "BANポリシーを解除しました", detail: "Agent未接続のため未適用", at: new Date().toISOString() });
    persist("ポリシーを保存しました（実ネットワークには未適用）。");
    render();
  } else if (action === "add-demo-traffic") {
    const device = state.devices.find((item) => item.id === id);
    if (device) {
      device.rxBytes += 100_000;
      device.txBytes += 50_000;
      persist("デモ通信量を150 KB加算しました。");
      render();
    }
  } else if (action === "reset-quotas") {
    state.devices.forEach((device) => { device.rxBytes = 0; device.txBytes = 0; });
    persist("デモ通信量をリセットしました。");
    render();
  } else if (action === "export-csv") {
    exportCsv();
  } else if (action === "reset-all") {
    if (confirm("保存した設定とデモデータを初期化しますか？")) {
      clearSavedState();
      state = createInitialState();
      saveState(state);
      navigate("dashboard");
      showToast("初期状態に戻しました。");
    }
  } else if (action === "open-training") {
    const panel = document.getElementById("trainingPanel");
    const content = actionButton.dataset.kind === "wifi"
      ? "<strong>偽Wi-Fi演習：</strong> SSIDの綴りだけで信用せず、提供元・暗号化方式・接続先の案内を確認しましょう。見知らぬネットワークで認証情報を入力しないでください。"
      : "<strong>不審な警告演習：</strong> 緊急性をあおる要求、送信元の不一致、短縮URL、不要な再ログイン要求に注意しましょう。公式アプリやブックマークから確認してください。";
    panel.innerHTML = content;
  }
});

document.addEventListener("submit", (event) => {
  if (event.target.id !== "quotaForm") return;
  event.preventDefault();
  const form = new FormData(event.target);
  try {
    const newLimit = megabytesToBytes(form.get("limitMb"));
    state.policy.limitBytes = newLimit;
    state.policy.quotaEnabled = form.get("quotaEnabled") === "on";
    state.policy.resetMode = String(form.get("resetMode") || "manual");
    state.policy.banMode = String(form.get("banMode") || "block-internet");
    persist("通信量ポリシーを保存しました（Agent未適用）。");
    render();
  } catch (error) {
    showToast(error.message || "入力値を確認してください。");
  }
});

if ("serviceWorker" in navigator && location.protocol.startsWith("http")) {
  window.addEventListener("load", () => {
    navigator.serviceWorker.register("./sw.js").catch(() => {
      showToast("オフライン保存の登録に失敗しました。");
    });
  });
}

render();
