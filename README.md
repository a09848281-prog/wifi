# WiFi Scanner v1.5 (Android preview)

Android端末単体で、所有または明示的に許可されたWi-Fi/LANを調査するアプリです。

## v1.5
- 高速 / 詳細 / 最大10分のスキャン
- Foreground Service通知と停止操作
- プライベートIPv4 /24〜/30の限定探索
- IP、逆引きホスト名、取得できた場合のMAC、限定TCPポート
- Gateway表示、Gateway別ローカル履歴、JSON/CSV共有
- CSV数式インジェクション対策
- 50項目の不具合・リスク監査、100項目のコードチェック

## ビルド
GitHub Actionsの「Android Network Scanner CI」でUnit TestとDebug APKビルドを実行します。成功した場合、Artifact `wifi-scanner-v1.5-debug-apk` からAPKを取得できます。

## 重要な制約
- この版はプレビューです。Actions成功・APK生成・Galaxy A22 5G実機動作が確認できるまでは完成版と呼びません。
- mDNS/SSDP、OUIメーカーDB、OS/正確な機種推定、周辺APチャンネル分析、履歴比較画面は未実装です。
- MAC/ホスト名は取得できない場合があります。TCPポート番号は製品名やバージョンを確定しません。
- AP isolation、ファイアウォール、VPN、スリープ等により端末が見つからないことがあります。
- Androidの強制停止・電池制限・再起動後のバックグラウンド継続は保証しません。

## 安全範囲
所有または明示的な許可を得たネットワークだけを対象にしてください。認証突破、資格情報収集、脆弱性悪用、偽ログインページ、通信内容の傍受は行いません。

## 監査資料
- `docs/BUG_RISK_AUDIT_50.md`
- `docs/CODE_REVIEW_100.md`
- `docs/ANDROID_NETWORK_SCANNER_SPEC.md`
