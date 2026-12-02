# WiFi Scanner v2.0 — 50項目バグ・リスク監査

この一覧はコード監査チェックです。50個の再現済み不具合があったという意味ではありません。実装修正、設計上の防止策、Android上の制約、実機未検証を区別します。

| # | 検査対象 | 判定 | 対応・注意 |
|---:|---|---|---|
| 1 | IPv4アドレス長検証 | PASS | 4 byteのみ受け付ける |
| 2 | 許容CIDR範囲 | PASS | /24〜/30 |
| 3 | ネットワークアドレス除外 | PASS | ホスト列挙で除外 |
| 4 | ブロードキャストアドレス除外 | PASS | ホスト列挙で除外 |
| 5 | 自端末IP除外 | PASS | 接続IPと比較 |
| 6 | 外部IPv4範囲の拒否 | PASS | プライベートIPのみ |
| 7 | /23等の大規模範囲 | PASS | 安全上探索せず未確認扱い |
| 8 | サブネット包含判定 | PASS | prefix maskで検査 |
| 9 | Wi-Fi未接続 | PASS | 明示メッセージ |
| 10 | LinkProperties null | PASS | null処理 |
| 11 | Gatewayなし | PASS | 不明表示 |
| 12 | IPv6のみネットワーク | IMPROVED | IPv4探索を省略しmDNSのみ |
| 13 | IPv6全域探索 | NOT IMPLEMENTED | 巨大空間の総当たりを行わない |
| 14 | スレッド数上限 | PASS | 16固定 |
| 15 | 1ラウンド待機時間 | PASS | 20秒上限 |
| 16 | TCPタイムアウト | PASS | 250ms |
| 17 | Stop割り込み | PASS | worker interrupt/cancel |
| 18 | Stop時の部分結果 | PASS | 既に発見した結果を保存 |
| 19 | Service worker参照の競合 | IMPROVED | runner参照とstartIdで停止制御 |
| 20 | 二重スキャン抑止 | PASS | 生存workerを検査 |
| 21 | Foreground Service通知 | PASS | 開始後にforeground化 |
| 22 | 通知からのStop | PASS | 明示Action |
| 23 | 通知権限拒否 | LIMITED | 通知表示はOS設定依存 |
| 24 | 画面OFFで10分動作 | NOT VERIFIED | 実機確認が必要 |
| 25 | mDNS受信ロック | IMPROVED | MulticastLockをtry/finally解放 |
| 26 | mDNS listener停止 | PASS | 例外を捕捉してstop |
| 27 | mDNS重複サービス | PASS | service name/typeで重複抑止 |
| 28 | mDNS resolve失敗 | PASS | 無視して次へ進む |
| 29 | SSDP送信範囲 | PASS | 接続Networkにbind |
| 30 | SSDP応答範囲 | PASS | 同一プライベートIPv4 subnetに限定 |
| 31 | UPnP LOCATION外部URL | FIXED | 数値IPv4かつ同一subnetのみ |
| 32 | UPnP redirect | FIXED | redirectを追わない |
| 33 | UPnP XMLサイズ | PASS | 最大64KiB |
| 34 | UPnP XML抽出 | LIMITED | 既知タグのみ。全規格のXML処理ではない |
| 35 | OUI CSVサイズ | PASS | 最大8MiB制限 |
| 36 | OUI CSV形式 | PASS | quoted field parser |
| 37 | OUIオフライン利用 | PASS | 内部ストレージにcache |
| 38 | MACアドレス外部送信 | PASS | MAC lookupはローカルのみ |
| 39 | Private / randomized MAC | LIMITED | メーカー特定できない場合あり |
| 40 | OSをポートだけで断定 | FIXED | 根拠を複数情報源に限定 |
| 41 | Nmap raw OS fingerprint同等表示 | NOT IMPLEMENTED | 通常Android APIでは同等実装できない |
| 42 | バナー長制限 | PASS | 300文字 |
| 43 | バナー取得先 | PASS | 応答端末の限定ポートのみ |
| 44 | NetBIOS応答長検証 | PASS | packet boundsを検査 |
| 45 | SNMP brute force | PASS | 既知read-only値の単発GETのみ |
| 46 | SNMP community保存 | PASS | 永続化しない |
| 47 | AP Scan permissions | IMPROVED | Fine Location + Wi-Fi state宣言 |
| 48 | AP Scan throttle | LIMITED | Android OS制限を尊重 |
| 49 | Offline誤判定 | FIXED | 完全なIPv4全範囲走査時だけoffline候補化 |
| 50 | Galaxy A22実機動作 | NOT VERIFIED | 物理端末でのテストが必要 |

## 追加で監視する点
- NsdManagerの端末メーカー依存差、Wi-Fiマルチキャスト処理、SSDPの応答形式。
- Samsung Android 13の位置情報権限/サービス設定と周辺AP取得。
- アプリを画面OFF・バックグラウンドにした場合の10分完走と停止操作。
- SNMP応答のASN.1 BERバリエーション。
- 誤ったMAC OUI/機種推定をしないよう「不明」「候補」を優先すること。
