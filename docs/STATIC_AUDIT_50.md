# WiFi Scanner v0.3.0 — 50項目コードレビュー

実施範囲: GitHub上のKotlin / Manifest / Gradle / unit test / Actions workflowの静的レビュー。
実機テスト・Android SDKによる実ビルドの結果ではない。PASSはコード上の確認であり、端末での動作保証ではない。

## 実際に見つけて修正した実装上の問題
1. **LinkPropertiesのnull安全性** — Wi-Fi接続情報がnullの可能性を明示的に処理。
2. **スキャン待ち時間の累積** — IPごとのFuture待機をやめ、ラウンド全体を18秒で待つ方式に変更。
3. **ルーター情報の欠落** — 端末が1台も応答しない場合もGatewayを保存して表示。
4. **バックグラウンド停止手段不足** — Foreground通知に停止アクションを追加。
5. **ツリー表示未接続** — 保存結果をGateway起点の論理ツリーとして描画。
6. **ツリー改行のエスケープ誤り** — 表示用改行を修正。
7. **許可確認なしで探索開始できる** — 所有または明示許可済みネットワークの確認チェックを追加。
8. **MAC情報の取得経路なし** — ARPキャッシュから取得できる場合のベストエフォート処理を追加。
9. **結果の外部出力手段なし** — JSON / CSV共有を追加。
10. **スキャン履歴が最新1件のみ** — Gateway単位で最大20件のスナップショットを保存。

## 50項目レビュー一覧

| # | 確認項目 | 結果 |
|---:|---|---|
| 1 | IPv4アドレス長の検証 | PASS |
| 2 | サブネットprefixの許容範囲 | PASS |
| 3 | ネットワークアドレス除外 | PASS |
| 4 | ブロードキャストアドレス除外 | PASS |
| 5 | /24より広い範囲の拒否 | PASS |
| 6 | /31・/32の拒否 | PASS |
| 7 | 非プライベートIPv4の拒否 | PASS |
| 8 | Wi-Fi未接続時の終了 | PASS |
| 9 | LinkProperties null処理 | FIXED |
| 10 | GatewayがIPv4であることの確認 | PASS |
| 11 | 同時探索スレッド数の上限 | PASS |
| 12 | 1ラウンドの待機上限 | FIXED |
| 13 | TCP接続タイムアウト | PASS |
| 14 | キャンセル時の割り込み確認 | PASS |
| 15 | タスク完了時のCountDownLatch減算 | PASS |
| 16 | ExecutorのshutdownNow | PASS |
| 17 | 同時アクセスする検出結果の同期 | PASS |
| 18 | 空ポート一覧の扱い | PASS |
| 19 | 逆引きDNS失敗時の例外処理 | PASS |
| 20 | ARPファイル読取失敗時の例外処理 | PASS |
| 21 | MACアドレス形式の検証 | PASS |
| 22 | 検出結果のJSON保存 | PASS |
| 23 | 履歴の最大件数制限 | PASS |
| 24 | Gateway単位の履歴キー | PASS |
| 25 | Gateway情報の保存 | FIXED |
| 26 | 端末ゼロ件時のルーター表示 | FIXED |
| 27 | ツリー表示の端末名フォールバック | PASS |
| 28 | ツリー表示のIP出力 | PASS |
| 29 | ツリー表示のMAC省略処理 | PASS |
| 30 | ポート情報の表示 | PASS |
| 31 | CSV出力時のカンマ・改行除去 | PASS |
| 32 | JSON出力の構造化 | PASS |
| 33 | 共有対象なしの場合の処理 | PASS |
| 34 | Foreground ServiceのManifest登録 | PASS |
| 35 | Foreground Service権限宣言 | PASS |
| 36 | Android 13通知権限要求 | PASS |
| 37 | 通知チャネル作成 | PASS |
| 38 | 通知更新 | PASS |
| 39 | 通知からの停止操作 | FIXED |
| 40 | PendingIntentのimmutable指定 | PASS |
| 41 | Serviceのexported=false | PASS |
| 42 | 二重スキャン開始の抑止 | PASS |
| 43 | スキャン中断後の保存 | PASS |
| 44 | 超じっくりモードの最大時間設定 | PASS（静的確認） |
| 45 | 超じっくりモードの再スキャン間隔 | PASS（静的確認） |
| 46 | 通常スキャンのモード分岐 | PASS |
| 47 | 詳細モードのポート範囲限定 | PASS |
| 48 | 権限・Service起動失敗の例外処理 | PASS |
| 49 | Android 13実機でのバックグラウンド継続 | NOT VERIFIED |
| 50 | Galaxy A22 5G実機での全体動作・クラッシュ | NOT VERIFIED |

## 未完了・実機で確認が必要な点
- GitHub Actionsの実行結果がまだ取得できていないため、APKビルド成功とは判定しない。
- Galaxy A22 5G / Android 13で、画面OFF・アプリ切替・10分動作・通知停止・Wi-Fi切断を試験する必要がある。
- ARPキャッシュのMAC取得は端末・OS・ネットワークによって拒否または空になる。
- ホスト名は逆引きDNSに登録されている場合のみ得られる。端末の製品型番やOSを保証しない。
- mDNS / SSDP、周辺AP一覧・チャンネル分析、複数ネットワークの選択UI、メーカーOUIデータベース、履歴比較画面はまだ未実装。
- ポート番号だけでは稼働サービスの製品名やバージョンは確定できない。
