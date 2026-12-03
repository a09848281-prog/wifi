# Network Mapper for Windows

Windows 10 / 11 向けの高機能ネットワーク発見・インベントリーアプリの独立した試作です。Android側のソースを変更せず、`windows-network-mapper/` 以下だけで管理します。

## v0.1.0 の実装内容

- C# / WPF / .NET 10 LTS
- Nmap / Npcap 不使用。アプリから別途インストールしません。
- IPv4 の自動範囲検出（プライベートIPv4を対象に最大 /24へ自動制限）
- IPv4アドレス / CIDRの手動指定
- 1回のスキャンは最大4,096アドレス、TCPポートは最大64個まで
- ICMP応答、TCP接続確認、逆引きDNS、Windows ARPテーブルからのMAC取得
- SSDP、mDNS、WS-Discovery のベストエフォート探索
- TTL等からの控えめなOS候補・機器種別の推定
- ビジュアル一覧、ツリー、詳細情報、ログ
- SQLite履歴（Windows標準の winsqlite3.dll を利用）、JSON / CSV出力
- 高速（最大30秒）・標準（最大2分）・超じっくり（最大10分）
- 中止時に取得済み結果を保存
- スキャン前に調査権限の確認が必要

## Windowsでの利用

GitHub Actionsの `network-mapper-windows-v0.1.0` アーティファクトは、.NETランタイムを含む自己完結型 win-x64 ビルドを出力します。Nmap、Npcap、.NETランタイム、SQLite DLLの個別インストールは不要です。SQLiteにはWindows 10以降に標準搭載される `winsqlite3.dll` を使用します。初回起動時はWindows Defenderファイアウォールがネットワーク通信を確認する場合があります。

ソースからビルドする場合：

    dotnet restore windows-network-mapper/src/NetworkMapper/NetworkMapper.csproj
    dotnet build windows-network-mapper/src/NetworkMapper/NetworkMapper.csproj -c Release

スモークテスト：

    dotnet run --project windows-network-mapper/tests/NetworkMapper.SmokeTests/NetworkMapper.SmokeTests.csproj -c Release

## 調査権限と安全性

所有しているネットワーク、または明示的な許可を得たネットワークだけを調査してください。アプリは起動前にこの確認を求めます。CIDRが大きすぎる場合は4,096アドレスで拒否し、分割を促します。認証情報収集、脆弱性悪用、侵入、隠密化、サービス妨害を行う機能は含めません。

## v0.1.0 の既知の制限（未実装を完成扱いしない）

- IPv6はローカルインターフェースアドレス表示と、リンクローカルのmDNS / SSDPマルチキャスト探索まで対応。NDP近隣キャッシュ取得やIPv6サブネット全体の探索は未実装です。
- mDNS / SSDP / WS-Discoveryはベストエフォート探索です。ファイアウォール、AP分離、マルチキャスト制限で見つからない機器があります。
- OS推定はICMP TTLと少数のポート情報による簡易候補です。TCP/IP生パケットフィンガープリントやOSバージョン特定ではありません。
- メーカー特定用の完全なIEEE OUIデータベースはまだ同梱していません。MAC取得に成功してもメーカーは未登録表示です。
- 型番の確実な取得、UPnP XMLの完全解析、SNMP、NetBIOS、サービスの正確なバージョン検出は今後の実装項目です。
- マップの線は物理接続の証明ではありません。実際に検出した情報と推定を区別します。
- この環境では実LAN上の機器をスキャンしていません。Windows実機での検証が必要です。

## 技術選定

.NET 10 はLTSとして2028年11月までサポートされるため、v0.1.0では長期サポート版を採用しました。公式サポート情報は [.NET Support Policy](https://dotnet.microsoft.com/en-us/platform/support/policy) を参照してください。