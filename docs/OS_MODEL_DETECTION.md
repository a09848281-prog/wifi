# OS・機種名推定の設計

## Nmapとの違い
Nmap OS detectionは、TCP/IPスタックへ複数の特殊プローブを送り、TTL、Window、TCP Options、IP ID、応答差などをフィンガープリントDBと比較します。Androidの通常アプリでraw socketを使う同一手法は実行環境・権限の制約があるため、このアプリはNmap -Oを名乗りません。

## 使用する証拠
1. IEEE OUI: MAC prefixに割当られた組織名。メーカーのヒントであり、端末の型番・OSを証明しません。
2. mDNS/DNS-SD: 公開サービス種別、ホストサービス名、TXT record。
3. UPnP: friendlyName / manufacturer / modelName / modelNumber / deviceType。
4. Banner: 公開サービスの短い応答ヘッダーやSSH/FTP等の挨拶文。
5. NetBIOS: UDP 137 Node Status応答に含まれる名前。
6. SNMP: 利用者が入力した既知のread-only communityでsysDescr/sysNameをGET。

## 表示ルール
- manufacturer: UPnP manufacturerを優先し、未取得ならOUI vendorを使用。
- modelGuess: UPnP modelName/modelNumberを優先。返答がない場合は不明。
- osGuess: SNMP sysDescr、mDNS、メーカー、ホスト名、バナー等を組み合わせて候補表示。
- confidence: 高/中/低。推定理由をevidenceとして併記。
- TCPポート番号だけでは型番を推定しない。
- IPv4/IPv6マルチキャストサービスが応答しない端末は、機種/OS不明でよい。

## SNMPの扱い
SNMPは既知のread-onlyコミュニティをユーザーが入力したときだけSNMPv2c GETを送る。communityを自動で試行・総当たりせず、設定値を永続化しない。SNMPv3の認証情報入力には未対応。

## 誤判定を減らす
- MAC privacy/randomizationを考慮しOUI不明を許す。
- UPnP manufacturer/modelNameは端末自身の申告として扱う。
- Banner文字列は自己申告であり、偽装・古い文字列の可能性を含む。
- メーカーだけからOSを断定しない。複数の独立した証拠がないときは信頼度を下げる。
