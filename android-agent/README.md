# WiFi Scanner 2.1 — Android

対象: Samsung Galaxy A22 5G / Android 13 を主対象とする、許可済みLAN向けネットワーク情報ビューアーです。

## 主な機能
- 現在接続中のWi-FiのIPv4 / IPv6 / Gateway / DNS表示
- IPv4 /24〜/30に限定した端末探索（最大254アドレス）
- 高速 / 詳細 / 最大10分の継続スキャン
- mDNS / DNS-SDサービス探索
- SSDP / UPnPデバイス情報取得
- IEEE MA-L / MA-M / MA-S メーカーDBの更新・オフラインキャッシュ（IEEE公式CSV＋予備ミラー）
- 限定TCPサービスバナー、NetBIOS名
- 任意の既知SNMPv2c read-only communityによるGET
- OS・機器種別・モデル候補と判定根拠・信頼度
- オンライン / オフライン候補 / 未確認の状態
- スクロール可能な折りたたみネットワークツリー、履歴比較
- 周辺APのSSID / BSSID / チャンネル / RSSI / セキュリティ表示
- JSON / CSV共有

## 権限
- INTERNET / ACCESS_NETWORK_STATE: LAN通信と接続状態
- ACCESS_WIFI_STATE / CHANGE_WIFI_STATE: Wi-Fi情報とAPスキャン
- ACCESS_FINE_LOCATION: Androidが周辺APスキャン結果を返すために必要
- CHANGE_WIFI_MULTICAST_STATE: mDNS / SSDPマルチキャスト受信
- FOREGROUND_SERVICE / POST_NOTIFICATIONS: 継続スキャン通知
- FOREGROUND_SERVICE_CONNECTED_DEVICE: Android 14以降のconnectedDevice型Foreground Service互換

AP一覧の取得にはAndroidの位置情報サービスもONにする必要があります。OSによるWi-Fiスキャン頻度制限があります。

## 検出仕様
- IPv4探索は接続中Wi-FiのプライベートIPv4 /24〜/30だけです。
- mDNS / SSDP探索は現在のWi-Fiネットワークでのみ行います。
- UPnP LOCATIONからのHTTP取得は同一サブネットの数値IPv4アドレスだけを許可し、リダイレクトを追いません。
- バナー取得は既に応答のあった端末の限定ポートだけです。
- SNMPは利用者が既知のread-only communityを入力した場合だけGETを送ります。値は保存しません。
- OUIはメーカー割当の推定です。プライベートMAC/ランダムMACではメーカーが判明しないことがあります。
- OS/モデルは返ってきた情報から候補を推定します。ポート番号のみでは型番を断定しません。
- 完全な範囲スキャンを終了できなかった場合、未検出端末はオフライン確定でなく「未確認」です。
- IPv6アドレスは表示し、mDNSサービスで特定できたIPv6端末を記録します。IPv6の巨大なサブネットを走査しません。

## v2.1 の修正
- OUIデータベースはMA-L / MA-M / MA-Sの3種類を取得し、MACアドレスの最長一致でメーカーを照合します。
- IEEE公式CSVに接続できない場合は公開ミラーを試し、両方に失敗した場合は既存キャッシュを保持します。
- DBの形式・件数を確認してからAtomicFileで置き換えるため、途中失敗で正常なキャッシュを壊しません。
- CSVの引用符・カンマ・複数行フィールドに対応しました。
- メーカーDB更新中はボタンを無効化し、結果と失敗理由を表示します。
- オンライン端末のExpandableListViewが外側のScrollViewにタッチ操作を奪われないようにし、一覧内を縦スクロールできます。

## ビルド
    cd android-agent
    gradle :app:testDebugUnitTest
    gradle :app:assembleDebug

GitHub Actions:
- Workflow: Android Network Scanner CI
- Artifact: wifi-scanner-v2.1-debug-apk

APKがビルド成功してもGalaxy A22 5G実機の動作確認を意味しません。画面OFF、10分スキャン、停止操作、AP一覧権限、別端末・別Wi-Fiで検証してください。