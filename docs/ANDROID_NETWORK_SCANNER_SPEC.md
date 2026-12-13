# Android Wi-Fi Network Scanner v2.0 仕様

## 目的
Galaxy A22 5G / Android 13を主対象に、所有者または明示的な許可を得たWi-Fi/LANの端末と公開サービスを可視化するAndroidアプリ。

## 実装機能
- Kotlinネイティブアプリ、白基調UI。
- 高速 / 詳細 / 最大10分のスキャン、Foreground Service、通知停止。
- 接続中Wi-FiのIPv4 / IPv6 / Gateway / DNS表示。
- IPv4ホスト探索はプライベートIPv4 /24〜/30（最大254ホスト）に限定。
- mDNS / DNS-SD: HTTP, IPP, Printer, AirPlay, Google Cast, SMB, Device Infoのサービス探索。
- SSDP / UPnP: M-SEARCH、応答のLOCATIONを検証し、同一サブネットの数値IPv4上にあるHTTP XMLだけを取得。リダイレクトなし。
- IEEE MA-L OUI CSVをHTTPS取得し端末内に週次キャッシュ。MACアドレスは外部送信しない。
- TCPポートの限定確認後、HTTP HEAD / SSH / FTP等の小さな応答バナーを最大300文字で保存。
- SMB/NetBIOS候補端末へのUDP 137 Node Status照会。返答があった名前だけ記録。
- SNMPv2c GETでsysDescr / sysNameを取得。利用者が既知の読み取りコミュニティを入力した場合だけ、対象端末に限定して使用。コミュニティは保存せず、辞書攻撃・総当たり・SETはしない。
- メーカー、機器種別、OS候補、モデル候補、根拠、信頼度を表示。ポート番号だけで正確な製品名・OS・モデルを断定しない。
- オンライン、オフライン候補、未確認を区別。オフライン候補へ更新するのはIPv4全範囲を1回完了した場合のみ。
- Gatewayごと最大10件の履歴と、直近2回の追加／未検出／状態変化比較。
- 折りたたみ可能なオンライン／オフライン候補ツリー。
- 周辺APのSSID/BSSID/周波数/チャンネル/RSSI/セキュリティ表示。Androidの位置情報権限・サービスが必要。
- JSON/CSV共有、CSV数式インジェクション対策。

## OS・機種推定の位置づけ
NmapのOS検出は、複数のTCP/IPパケットに対するTTL、TCPオプション、Window、IP ID等の応答をフィンガープリントDBと比較する方式です。これはAndroidの通常アプリにそのまま移植できるraw packet中心の機能ではありません。本アプリはNmap -Oの代替を名乗りません。
- OUI: IEEEのメーカー割当。端末機種やOSの断定材料ではない。
- mDNS / UPnP: 機器名、メーカー、modelName、modelNumber、サービスタイプなど返答された情報を使用。
- Banner: 公開サービスの応答文字列を補助情報として使用。
- SNMP: 利用者が入力した既知read-only communityでsysDescr/sysNameを照会。
- OS/機器種別は推定ラベルと信頼度・根拠を併記。情報不足は不明表示。

## 非保証・制約
- AP/client isolation、ファイアウォール、スリープ、VPN、ネットワーク設定、MACランダム化で検出情報は不足する。
- /proc/net/arpのMAC取得はOS制限により不可の場合がある。
- IEEE MA-Lデータベースはすべての小規模割当を含まない。プライベートMACは通常メーカー特定できない。
- Wi-Fi APスキャンはACCESS_FINE_LOCATION、ACCESS_WIFI_STATE、位置情報サービスが必要。Androidのスキャンスロットリングで古い結果の場合がある。
- IPv6全サブネットスキャンはしない。IPv6アドレスとmDNS応答情報のみ扱う。
- オフライン候補は完全スキャン時の無応答を意味し、電源OFFを確定しない。
- OSによるForeground Service停止、強制停止、電池最適化、再起動後の継続は保証しない。
- Galaxy A22 5G / Android 13実機試験はCIと別途必要。

## 安全設計
- スキャン前に所有/許可確認を必須化。
- 接続中のプライベートLANに限定。
- 探索数、スレッド数、ポート、タイムアウトに上限を設定。
- UPnP LOCATIONの外部URL / 別サブネット参照 / redirectを拒否。
- SNMPは明示入力された既知read-onlyコミュニティでGETのみ。
- 認証突破、資格情報探索、脆弱性悪用、偽AP、フィッシング、通信内容傍受は実装しない。

## 検証
GitHub ActionsでGradle validation、unit tests、Debug APK assemblyを行う。Android実機検証は別枠として記録し、Actions成功だけで完成と判定しない。