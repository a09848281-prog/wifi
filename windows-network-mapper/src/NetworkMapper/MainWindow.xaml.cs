using Microsoft.Win32;
using System.Collections.ObjectModel;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;

namespace NetworkMapper;

public partial class MainWindow : Window
{
    public ObservableCollection<DeviceRecord> Devices { get; } = [];
    public ObservableCollection<HistoryRecord> History { get; } = [];

    private readonly NetworkScanner _scanner = new();
    private readonly HistoryStore _historyStore = new();
    private CancellationTokenSource? _scanCancellation;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = this;
        Loaded += MainWindow_Loaded;
        Closed += (_, _) => _scanCancellation?.Cancel();
    }

    private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        try
        {
            await _historyStore.InitializeAsync();
            await ReloadHistoryAsync();
            TargetBox.Text = NetworkTargetParser.GetDefaultCidr();
            AddLog("アプリ起動。Nmap / Npcapを使用しない独自エンジンです。");
        }
        catch (Exception ex)
        {
            AddLog("初期化エラー: " + ex.Message);
            StatusText.Text = "初期化に失敗しました。ログを確認してください。";
        }
    }

    private async void StartScan_Click(object sender, RoutedEventArgs e)
    {
        if (AuthorizationBox.IsChecked != true)
        {
            MessageBox.Show("自分が所有する、または調査許可を得たネットワークであることを確認してください。",
                "調査許可の確認", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }

        var selectedMode = ProfileBox.SelectedIndex;
        IReadOnlyList<int> ports;
        try
        {
            var customPorts = NetworkTargetParser.ParsePorts(PortsBox.Text);
            _ = NetworkTargetParser.Parse(TargetBox.Text);
            if (selectedMode == 0)
            {
                var fastPorts = customPorts.Intersect(NetworkScanner.FastPorts).ToArray();
                ports = fastPorts.Length > 0 ? fastPorts : customPorts;
            }
            else if (selectedMode == 2)
            {
                ports = customPorts.Concat(NetworkScanner.DeepPorts).Distinct().Order().Take(64).ToArray();
            }
            else
            {
                ports = customPorts;
            }
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.Message, "入力内容を確認してください", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }

        var maximumDuration = selectedMode switch
        {
            0 => TimeSpan.FromSeconds(30),
            2 => TimeSpan.FromMinutes(10),
            _ => TimeSpan.FromMinutes(2)
        };

        _scanCancellation?.Dispose();
        _scanCancellation = new CancellationTokenSource();
        StartButton.IsEnabled = false;
        CancelButton.IsEnabled = true;
        ScanProgressBar.Value = 0;
        Devices.Clear();
        DeviceTree.Items.Clear();
        ClearDetails();
        AddLog($"スキャン開始: {TargetBox.Text.Trim()} / {ports.Count} ports / 最大{maximumDuration.TotalSeconds:N0}秒");
        StatusText.Text = "機器を探索しています…";

        var progress = new Progress<ScanProgress>(value =>
        {
            ScanProgressBar.Value = value.Total == 0 ? 0 : value.Completed * 100d / value.Total;
            StatusText.Text = $"{value.Message}  ·  {value.CurrentTarget}";
        });

        try
        {
            var options = new ScanOptions
            {
                Target = TargetBox.Text.Trim(),
                Ports = ports,
                Concurrency = 32,
                ConnectTimeoutMs = 550,
                MaximumDuration = maximumDuration
            };

            var summary = await _scanner.ScanAsync(options, progress, _scanCancellation.Token);
            foreach (var device in summary.Devices)
                Devices.Add(device);

            BuildTree(summary);
            DeviceCountText.Text = $"{Devices.Count:N0} devices";
            IPv6InfoText.Text = summary.LocalIpv6Addresses.Count == 0
                ? "IPv6: 有効なローカルアドレスなし"
                : "IPv6: " + string.Join(" · ", summary.LocalIpv6Addresses.Take(3));
            ScanProgressBar.Value = 100;

            await _historyStore.SaveAsync(summary);
            await ReloadHistoryAsync();

            var elapsed = summary.FinishedAt - summary.StartedAt;
            var status = summary.WasCancelled ? "ユーザー中止（取得済み結果を保持）" :
                summary.TimeLimitReached ? "時間上限到達（取得済み結果を保持）" : "スキャン完了";
            StatusText.Text = $"{status} · {Devices.Count:N0}台 · {elapsed.TotalSeconds:N1}秒 · {summary.Target}";
            AddLog($"{status}: {Devices.Count:N0}台を記録しました。");
            if (summary.Devices.Count == 0)
                AddLog("機器を確認できませんでした。ICMP拒否・ファイアウォール・AP分離などで見えない場合があります。");
        }
        catch (Exception ex)
        {
            AddLog("スキャンエラー: " + ex.Message);
            StatusText.Text = "スキャンに失敗しました。ログを確認してください。";
            MessageBox.Show(ex.Message, "スキャンエラー", MessageBoxButton.OK, MessageBoxImage.Error);
        }
        finally
        {
            StartButton.IsEnabled = true;
            CancelButton.IsEnabled = false;
            _scanCancellation?.Dispose();
            _scanCancellation = null;
        }
    }

    private void CancelScan_Click(object sender, RoutedEventArgs e)
    {
        _scanCancellation?.Cancel();
        CancelButton.IsEnabled = false;
        StatusText.Text = "中止要求を送信しました。取得済み情報をまとめています…";
        AddLog("スキャン中止要求。取得済みの結果は保持します。");
    }

    private void AutoRange_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            TargetBox.Text = NetworkTargetParser.GetDefaultCidr();
            AddLog("自動範囲: " + TargetBox.Text);
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.Message, "自動範囲の検出", MessageBoxButton.OK, MessageBoxImage.Information);
        }
    }

    private void DeviceGrid_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (DeviceGrid.SelectedItem is DeviceRecord device)
        {
            DetailIp.Text = device.IpAddress + (device.IsGateway ? "  ·  GATEWAY" : "");
            DetailHost.Text = device.HostName;
            DetailMac.Text = device.MacAddress;
            DetailManufacturer.Text = device.Manufacturer;
            DetailOs.Text = $"{device.OsCandidate}（推定スコア {device.OsConfidence}%）";
            DetailPorts.Text = device.ServicesText;
            DetailProtocols.Text = string.IsNullOrWhiteSpace(device.Protocols) ? "IP / TCP / ICMP" : device.Protocols;
            DetailEvidence.Text = string.IsNullOrWhiteSpace(device.Evidence) ? "追加の根拠なし" : device.Evidence;
        }
    }

    private void BuildTree(ScanSummary summary)
    {
        DeviceTree.Items.Clear();
        var root = new TreeViewItem
        {
            Header = $"ネットワーク {summary.Target}",
            IsExpanded = true
        };
        var gateway = new TreeViewItem { Header = "デフォルトゲートウェイ", IsExpanded = true };
        foreach (var device in summary.Devices.Where(d => d.IsGateway))
            gateway.Items.Add(CreateDeviceTreeItem(device));
        root.Items.Add(gateway);

        var devicesNode = new TreeViewItem
        {
            Header = $"検出機器 ({summary.Devices.Count:N0})",
            IsExpanded = true
        };
        foreach (var device in summary.Devices.Where(d => !d.IsGateway))
            devicesNode.Items.Add(CreateDeviceTreeItem(device));
        root.Items.Add(devicesNode);
        DeviceTree.Items.Add(root);
    }

    private static TreeViewItem CreateDeviceTreeItem(DeviceRecord device)
    {
        var item = new TreeViewItem { Header = $"{device.IpAddress} · {device.HostName}" };
        item.Items.Add(new TreeViewItem { Header = "MAC: " + device.MacAddress });
        item.Items.Add(new TreeViewItem { Header = "OS候補: " + device.OsCandidate });
        item.Items.Add(new TreeViewItem { Header = "ポート: " + device.OpenPortsText });
        item.Items.Add(new TreeViewItem { Header = "根拠: " + device.Evidence });
        return item;
    }

    private async Task ReloadHistoryAsync()
    {
        History.Clear();
        foreach (var record in await _historyStore.LoadRecentAsync())
            History.Add(record);
    }

    private void ClearDetails()
    {
        DetailIp.Text = "未選択";
        DetailHost.Text = DetailMac.Text = DetailManufacturer.Text = DetailOs.Text =
            DetailPorts.Text = DetailProtocols.Text = DetailEvidence.Text = "—";
    }

    private void AddLog(string message)
    {
        LogList.Items.Insert(0, $"[{DateTime.Now:HH:mm:ss}] {message}");
        while (LogList.Items.Count > 500)
            LogList.Items.RemoveAt(LogList.Items.Count - 1);
    }

    private void ExportJson_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new SaveFileDialog
        {
            Filter = "JSONファイル (*.json)|*.json",
            FileName = $"network-mapper-{DateTime.Now:yyyyMMdd-HHmmss}.json"
        };
        if (dialog.ShowDialog() != true) return;

        try
        {
            var json = JsonSerializer.Serialize(Devices, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(dialog.FileName, json, new UTF8Encoding(false));
            AddLog("JSON出力: " + dialog.FileName);
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.Message, "JSON出力エラー", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void ExportCsv_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new SaveFileDialog
        {
            Filter = "CSVファイル (*.csv)|*.csv",
            FileName = $"network-mapper-{DateTime.Now:yyyyMMdd-HHmmss}.csv"
        };
        if (dialog.ShowDialog() != true) return;

        try
        {
            static string Escape(string? value) => "\"" + (value ?? "").Replace("\"", "\"\"") + "\"";
            var csv = new StringBuilder();
            csv.AppendLine("IP,Hostname,MAC,Manufacturer,DeviceType,OSCandidate,Confidence,OpenPorts,Protocols,Evidence");
            foreach (var d in Devices)
            {
                csv.AppendLine(string.Join(",", new[]
                {
                    d.IpAddress, d.HostName, d.MacAddress, d.Manufacturer, d.DeviceType,
                    d.OsCandidate, d.OsConfidence.ToString(), d.OpenPortsText, d.Protocols, d.Evidence
                }.Select(Escape)));
            }
            File.WriteAllText(dialog.FileName, csv.ToString(), new UTF8Encoding(true));
            AddLog("CSV出力: " + dialog.FileName);
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.Message, "CSV出力エラー", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void Dashboard_Click(object sender, RoutedEventArgs e) => MainTabs.SelectedIndex = 0;
    private void Devices_Click(object sender, RoutedEventArgs e) => MainTabs.SelectedIndex = 0;
    private void Map_Click(object sender, RoutedEventArgs e) => MainTabs.SelectedIndex = 1;
    private void Tree_Click(object sender, RoutedEventArgs e) => MainTabs.SelectedIndex = 2;
    private async void History_Click(object sender, RoutedEventArgs e)
    {
        await ReloadHistoryAsync();
        MainTabs.SelectedIndex = 4;
    }
}