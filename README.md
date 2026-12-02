# WiFi Scanner 2.0 (Android preview)

所有または明示的に調査許可を得たWi-Fi/LANを対象に、Android端末からローカル機器・公開サービスを調査するアプリです。

## v2.0 の追加機能
- 高速 / 詳細 / 最大10分の超じっくりスキャン
- Foreground Serviceと通知からの停止
- プライベートIPv4 /24〜/30の限定端末探索
- mDNS / DNS-SDサービス検出（プリンター、AirPlay、Google Cast等）
- SSDP / UPnP機器情報（メーカー、modelName、modelNumber等）
- IEEE OUIメーカー照合（公開MA-L CSVを端末内キャッシュ）
- HTTP / SSH / FTP等の限定バナー取得
- NetBIOS Node Statusによるホスト名取得（応答する機器のみ）
- 任意の既知SNMP読み取りコミュニティを使ったSNMPv2c GET（総当たりなし）
- 根拠と信頼度を付けたOS・機器種別・機種候補表示
- オンライン / オフライン候補 / 未確認の状態
- 折りたたみ可能な端末ツリー、前回スキャン比較
- 周辺Wi-Fi AP・チャンネル・RSSIの表示
- IPv6アドレス表示、mDNSで見つかったIPv6端末の記録
- JSON / CSV共有、Gatewayごとの履歴

## ビルド・検証
GitHub Actions の Android Network Scanner CI がGradle検証、Unit Test、Debug APKをビルドします。成功したRunのArtifact wifi-scanner-v2.0-debug-apk からAPKを取得できます。

## 識別精度について
OS / 機種名の推定はNmapの完全なOSフィンガープリントと同一ではありません。通常のAndroidアプリではraw packetを扱うNmap -O方式をそのまま実行できません。MAC OUIはメーカーの割当情報であり、製品機種を示しません。ポート番号のみでOSや型番を断定しません。UPnP/SNMP/mDNS/サービスバナーなど機器自身が返した情報がある場合に、根拠と信頼度を表示します。

## Androidの制約
- APの端末分離、ファイアウォール、スリープ、VPN等により端末が見つからない場合があります。
- AndroidのWi-Fiスキャンは位置情報権限・位置情報サービス・OSによるスロットリングの影響を受けます。
- MACアドレスや逆引きホスト名が取得できない場合があります。
- SNMPは利用者が既知の読み取りコミュニティを入力した場合だけ実行します。未入力ならSNMPを使いません。
- IPv4の範囲探索は安全上 /24〜/30 に限定。IPv6はアドレス・mDNS検出表示のみで、IPv6サブネット全体の総当たり探索は行いません。
- オフラインは「完全な1回の範囲スキャンで応答がなかった端末」の候補表示であり、電源OFFの確定判定ではありません。
- Foreground ServiceもAndroidの強制停止・省電力・再起動後の継続を保証しません。

## 安全設計
所有または明示的な許可を得たネットワークだけを対象にしてください。認証突破、パスワード探索、脆弱性悪用、偽AP、偽ログインページ、通信内容傍受は実装しません。UPnPの説明XMLは検出元と同一のプライベートIPv4サブネット上の数値IPに限ってHTTP取得し、リダイレクトを追跡しません。