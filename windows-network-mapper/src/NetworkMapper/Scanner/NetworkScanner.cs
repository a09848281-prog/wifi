using System.Collections.Concurrent;
using System.Buffers.Binary;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;

namespace NetworkMapper;

public sealed class DeviceRecord
{
    public string IpAddress { get; set; } = "";
    public string HostName { get; set; } = "不明";
    public string MacAddress { get; set; } = "取得不可";
    public string Manufacturer { get; set; } = "OUIデータ未登録";
    public string DeviceType { get; set; } = "不明";
    public string OsCandidate { get; set; } = "不明";
    public int OsConfidence { get; set; }
    public int? ReplyTtl { get; set; }
    public double? RoundTripMs { get; set; }
    public string OpenPortsText { get; set; } = "なし";
    public List<int> OpenPorts { get; set; } = [];
    public string ServicesText { get; set; } = "なし";
    public string Protocols { get; set; } = "";
    public string Evidence { get; set; } = "";
    public bool IsGateway { get; set; }

    public string State => OpenPorts.Count > 0 ? "応答あり・ポート検出" : "応答あり";
}

public sealed record ScanProgress(int Completed, int Total, string CurrentTarget, string Message);
public sealed record ScanSummary(IReadOnlyList<DeviceRecord> Devices, string Target, DateTimeOffset StartedAt,
    DateTimeOffset FinishedAt, bool TimeLimitReached, bool WasCancelled, IReadOnlyList<string> LocalIpv6Addresses);

public sealed class ScanOptions
{
    public string Target { get; init; } = "auto";
    public IReadOnlyList<int> Ports { get; init; } = [];
    public int Concurrency { get; init; } = 32;
    public int ConnectTimeoutMs { get; init; } = 500;
    public TimeSpan MaximumDuration { get; init; } = TimeSpan.FromSeconds(120);
}

public sealed record NetworkRange(string Cidr, IPAddress NetworkAddress, int PrefixLength, IReadOnlyList<IPAddress> Hosts);

public static class NetworkTargetParser
{
    public static string GetDefaultCidr()
    {
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces()
                     .Where(a => a.OperationalStatus == OperationalStatus.Up &&
                                 a.NetworkInterfaceType != NetworkInterfaceType.Loopback))
        {
            var props = adapter.GetIPProperties();
            foreach (var unicast in props.UnicastAddresses.Where(u =>
                         u.Address.AddressFamily == AddressFamily.InterNetwork &&
                         !IPAddress.IsLoopback(u.Address)))
            {
                var address = unicast.Address;
                if (!IsPrivateOrLinkLocal(address))
                    continue;

                var prefix = MaskToPrefix(unicast.IPv4Mask);
                // Automatic mode intentionally limits large LANs to a /24-sized range.
                prefix = Math.Max(prefix, 24);
                prefix = Math.Min(prefix, 32);
                var bytes = address.GetAddressBytes();
                var mask = PrefixToMask(prefix);
                for (var i = 0; i < 4; i++)
                    bytes[i] = (byte)(bytes[i] & mask[i]);
                return $"{new IPAddress(bytes)}/{prefix}";
            }
        }

        throw new InvalidOperationException("自動検出できるIPv4ネットワークがありません。対象CIDRを手入力してください。");
    }

    public static NetworkRange Parse(string target, int maximumHosts = 4096)
    {
        target = target.Trim();
        if (string.IsNullOrWhiteSpace(target) || target.Equals("auto", StringComparison.OrdinalIgnoreCase))
            target = GetDefaultCidr();

        var parts = target.Split('/', StringSplitOptions.TrimEntries);
        if (!IPAddress.TryParse(parts[0], out var address) || address.AddressFamily != AddressFamily.InterNetwork)
            throw new FormatException("対象にはIPv4アドレスまたはIPv4 CIDRを指定してください。");

        var prefix = 32;
        if (parts.Length > 2 || (parts.Length == 2 &&
            (!int.TryParse(parts[1], out prefix) || prefix is < 0 or > 32)))
            throw new FormatException("CIDRの形式が正しくありません。例：192.168.1.0/24");

        var bytes = address.GetAddressBytes();
        var mask = PrefixToMask(prefix);
        for (var i = 0; i < 4; i++)
            bytes[i] = (byte)(bytes[i] & mask[i]);

        var network = new IPAddress(bytes);
        var hostCountLong = prefix == 32 ? 1L : (1L << (32 - prefix));
        if (hostCountLong > maximumHosts)
            throw new InvalidOperationException($"対象が{hostCountLong:N0}アドレスあります。安定性のため一度に調査できる上限は{maximumHosts:N0}です。範囲を小さく分割してください。");

        var hosts = new List<IPAddress>((int)hostCountLong);
        var networkValue = ToUInt32(network);
        for (long i = 0; i < hostCountLong; i++)
        {
            if (prefix <= 30 && (i == 0 || i == hostCountLong - 1))
                continue;
            hosts.Add(new IPAddress(ToAddressBytes(unchecked(networkValue + (uint)i))));
        }

        if (hosts.Count == 0)
            hosts.Add(address);

        return new NetworkRange($"{network}/{prefix}", network, prefix, hosts);
    }

    public static IReadOnlyList<int> ParsePorts(string input)
    {
        var result = new SortedSet<int>();
        foreach (var item in input.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            var bounds = item.Split('-', StringSplitOptions.TrimEntries);
            if (bounds.Length == 1 && int.TryParse(bounds[0], out var port))
                AddPort(port, result);
            else if (bounds.Length == 2 &&
                     int.TryParse(bounds[0], out var first) &&
                     int.TryParse(bounds[1], out var last) &&
                     first <= last && last - first <= 63)
            {
                for (var p = first; p <= last; p++)
                    AddPort(p, result);
            }
            else
                throw new FormatException($"ポート指定「{item}」が正しくありません。例：22,80,443,8000-8010");
        }

        if (result.Count is < 1 or > 64)
            throw new FormatException("ポート数は1～64個にしてください。");
        return result.ToArray();
    }

    private static void AddPort(int port, ISet<int> ports)
    {
        if (port is < 1 or > 65535)
            throw new FormatException($"ポート番号 {port} は範囲外です。");
        ports.Add(port);
    }

    private static int MaskToPrefix(IPAddress mask)
    {
        var count = 0;
        var zeroSeen = false;
        foreach (var b in mask.GetAddressBytes())
        {
            for (var bit = 7; bit >= 0; bit--)
            {
                var set = (b & (1 << bit)) != 0;
                if (set && zeroSeen)
                    throw new FormatException("IPv4サブネットマスクが不正です。");
                if (set) count++; else zeroSeen = true;
            }
        }
        return count;
    }

    private static byte[] PrefixToMask(int prefix)
    {
        var bytes = new byte[4];
        for (var bit = 0; bit < prefix; bit++)
            bytes[bit / 8] |= (byte)(1 << (7 - bit % 8));
        return bytes;
    }

    private static uint ToUInt32(IPAddress ip) => BinaryPrimitives.ReadUInt32BigEndian(ip.GetAddressBytes());

    private static byte[] ToAddressBytes(uint value)
    {
        var bytes = new byte[4];
        BinaryPrimitives.WriteUInt32BigEndian(bytes, value);
        return bytes;
    }

    private static bool IsPrivateOrLinkLocal(IPAddress ip)
    {
        var b = ip.GetAddressBytes();
        return b[0] == 10 || (b[0] == 172 && b[1] is >= 16 and <= 31) ||
               (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254);
    }
}

public sealed class NetworkScanner
{
    private static readonly IReadOnlyDictionary<int, string> KnownServices = new Dictionary<int, string>
    {
        [21] = "FTP", [22] = "SSH", [23] = "Telnet", [25] = "SMTP", [53] = "DNS",
        [80] = "HTTP", [110] = "POP3", [135] = "MS-RPC", [139] = "NetBIOS",
        [143] = "IMAP", [443] = "HTTPS", [445] = "SMB", [554] = "RTSP",
        [631] = "IPP", [1433] = "MS-SQL", [1900] = "SSDP", [2869] = "UPnP",
        [3306] = "MySQL", [3389] = "RDP", [3702] = "WS-Discovery",
        [5357] = "WSD", [5432] = "PostgreSQL", [5900] = "VNC",
        [6379] = "Redis", [8080] = "HTTP-alt", [8443] = "HTTPS-alt",
        [9100] = "Printer", [5000] = "HTTP-alt", [8008] = "Cast/HTTP",
        [8009] = "Cast", [9000] = "HTTP-alt", [49152] = "Dynamic"
    };

    public static IReadOnlyList<int> FastPorts { get; } = [22, 53, 80, 135, 443, 445, 554, 3389, 8080, 9100];
    public static IReadOnlyList<int> StandardPorts { get; } = [21, 22, 23, 25, 53, 80, 110, 135, 139, 143, 443, 445, 554, 631, 1900, 2869, 3389, 3702, 5357, 8080, 8443, 9100];
    public static IReadOnlyList<int> DeepPorts { get; } = [21, 22, 23, 25, 53, 80, 110, 111, 135, 139, 143, 161, 443, 445, 554, 631, 993, 995, 1433, 1900, 2869, 3306, 3389, 3702, 5000, 5357, 5432, 5900, 6379, 8008, 8009, 8080, 8443, 9000, 9100, 49152];

    public async Task<ScanSummary> ScanAsync(ScanOptions options, IProgress<ScanProgress>? progress, CancellationToken cancellationToken)
    {
        if (options.Concurrency is < 1 or > 128)
            throw new ArgumentOutOfRangeException(nameof(options), "並列数は1～128です。");
        if (options.MaximumDuration <= TimeSpan.Zero || options.MaximumDuration > TimeSpan.FromMinutes(10))
            throw new ArgumentOutOfRangeException(nameof(options), "調査時間は10分以内にしてください。");

        var range = NetworkTargetParser.Parse(options.Target);
        var started = DateTimeOffset.Now;
        var devices = new ConcurrentDictionary<string, DeviceRecord>(StringComparer.OrdinalIgnoreCase);
        var gateways = GetDefaultGateways();
        using var timeLimit = new CancellationTokenSource(options.MaximumDuration);
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, timeLimit.Token);
        using var gate = new SemaphoreSlim(options.Concurrency, options.Concurrency);
        using var portGate = new SemaphoreSlim(128, 128);
        var completed = 0;

        progress?.Report(new ScanProgress(0, range.Hosts.Count, range.Cidr, "対象範囲を確認しました"));

        var tasks = range.Hosts.Select(async ip =>
        {
            await gate.WaitAsync(linked.Token);
            try
            {
                var pingReply = await TryPingAsync(ip, options.ConnectTimeoutMs, linked.Token);
                var openPorts = await ProbePortsAsync(ip, options.Ports, options.ConnectTimeoutMs, linked.Token, portGate);
                if (pingReply is null && openPorts.Count == 0)
                    return;

                var hostname = await TryReverseDnsAsync(ip, linked.Token);
                var mac = TryGetMac(ip);
                var ttl = pingReply?.Options?.Ttl;
                var os = FingerprintEngine.GuessOperatingSystem(ttl, openPorts);
                var record = new DeviceRecord
                {
                    IpAddress = ip.ToString(),
                    HostName = hostname,
                    MacAddress = mac,
                    Manufacturer = OuiLookup.Lookup(mac),
                    DeviceType = FingerprintEngine.GuessDeviceType(openPorts),
                    OsCandidate = os.Name,
                    OsConfidence = os.Confidence,
                    ReplyTtl = ttl,
                    RoundTripMs = pingReply?.RoundtripTime,
                    OpenPorts = openPorts,
                    OpenPortsText = openPorts.Count == 0 ? "なし" : string.Join(", ", openPorts),
                    ServicesText = openPorts.Count == 0 ? "なし" :
                        string.Join(", ", openPorts.Select(p => $"{p}/{ServiceName(p)}")),
                    IsGateway = gateways.Contains(ip.ToString()),
                    Evidence = BuildEvidence(pingReply, mac, openPorts, hostname)
                };
                devices[ip.ToString()] = record;
            }
            finally
            {
                gate.Release();
                var count = Interlocked.Increment(ref completed);
                progress?.Report(new ScanProgress(count, range.Hosts.Count, ip.ToString(),
                    $"IP調査 {count:N0}/{range.Hosts.Count:N0}"));
            }
        });

        try
        {
            await Task.WhenAll(tasks);
        }
        catch (OperationCanceledException)
        {
            // A user cancellation or the time budget keeps all completed host results.
        }

        var wasCancelled = cancellationToken.IsCancellationRequested;
        if (!wasCancelled && !timeLimit.IsCancellationRequested)
        {
            var observations = await ProtocolDiscovery.DiscoverAsync(TimeSpan.FromSeconds(10), linked.Token);
            foreach (var observation in observations)
            {
                var key = observation.Address.ToString();
                if (!devices.TryGetValue(key, out var device))
                {
                    device = new DeviceRecord
                    {
                        IpAddress = key,
                        HostName = "プロトコル応答機器",
                        DeviceType = "ネットワーク機器候補",
                        Evidence = "mDNS / SSDP / WS-Discovery応答"
                    };
                    devices[key] = device;
                }

                var sources = new HashSet<string>(device.Protocols.Split(" / ", StringSplitOptions.RemoveEmptyEntries));
                sources.Add(observation.Protocol);
                device.Protocols = string.Join(" / ", sources.OrderBy(x => x));
                device.Evidence = string.Join("; ", new[] { device.Evidence, observation.Detail }.Where(x => !string.IsNullOrWhiteSpace(x)));
            }
        }

        var localIpv6 = GetLocalIpv6Addresses();
        var sorted = devices.Values.OrderByDescending(d => d.IsGateway).ThenBy(d => ToSortableIp(d.IpAddress)).ToList();
        return new ScanSummary(sorted, range.Cidr, started, DateTimeOffset.Now,
            timeLimit.IsCancellationRequested && !wasCancelled, wasCancelled, localIpv6);
    }

    public static IReadOnlyList<string> GetLocalIpv6Addresses()
    {
        return NetworkInterface.GetAllNetworkInterfaces()
            .Where(a => a.OperationalStatus == OperationalStatus.Up)
            .SelectMany(a => a.GetIPProperties().UnicastAddresses)
            .Where(u => u.Address.AddressFamily == AddressFamily.InterNetworkV6 &&
                        !IPAddress.IsLoopback(u.Address) &&
                        !u.Address.IsIPv6Multicast)
            .Select(u => u.Address.ToString())
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
    }

    private static async Task<PingReply?> TryPingAsync(IPAddress ip, int timeout, CancellationToken token)
    {
        try
        {
            using var ping = new Ping();
            return await ping.SendPingAsync(ip, TimeSpan.FromMilliseconds(timeout), new byte[32], new PingOptions(64, true), token);
        }
        catch (Exception ex) when (ex is PingException or SocketException or OperationCanceledException)
        {
            if (ex is OperationCanceledException) throw;
            return null;
        }
    }

    private static async Task<List<int>> ProbePortsAsync(IPAddress ip, IReadOnlyList<int> ports, int timeout, CancellationToken token, SemaphoreSlim portGate)
    {
        var found = new ConcurrentBag<int>();
        var tasks = ports.Select(async port =>
        {
            await portGate.WaitAsync(token);
            try
            {
                using var client = new TcpClient(AddressFamily.InterNetwork);
                using var connectBudget = CancellationTokenSource.CreateLinkedTokenSource(token);
                connectBudget.CancelAfter(timeout);
                try
                {
                    await client.ConnectAsync(ip, port, connectBudget.Token);
                    found.Add(port);
                }
                catch (OperationCanceledException) when (!token.IsCancellationRequested)
                {
                    // This one port exceeded its bounded connect timeout.
                }
                catch (SocketException)
                {
                    // Closed or filtered TCP port.
                }
            }
            finally
            {
                portGate.Release();
            }
        });
        await Task.WhenAll(tasks);
        return found.Order().ToList();
    }

    private static async Task<string> TryReverseDnsAsync(IPAddress ip, CancellationToken token)
    {
        try
        {
            var entry = await Dns.GetHostEntryAsync(ip).WaitAsync(TimeSpan.FromMilliseconds(700), token);
            return string.IsNullOrWhiteSpace(entry.HostName) ? "不明" : entry.HostName;
        }
        catch (Exception ex) when (ex is SocketException or TimeoutException or OperationCanceledException)
        {
            if (ex is OperationCanceledException) throw;
            return "不明";
        }
    }

    private static string TryGetMac(IPAddress ip)
    {
        try
        {
            var bytes = ip.GetAddressBytes();
            var destination = BinaryPrimitives.ReadUInt32BigEndian(bytes);
            var mac = new byte[8];
            var length = mac.Length;
            var result = SendARP(destination, 0, mac, ref length);
            if (result != 0 || length < 6) return "取得不可";
            return string.Join(":", mac.Take(6).Select(b => b.ToString("X2")));
        }
        catch
        {
            return "取得不可";
        }
    }

    [DllImport("iphlpapi.dll", ExactSpelling = true)]
    private static extern int SendARP(uint destinationIp, uint sourceIp, byte[] macAddress, ref int physicalAddressLength);

    private static HashSet<string> GetDefaultGateways()
    {
        return NetworkInterface.GetAllNetworkInterfaces()
            .Where(a => a.OperationalStatus == OperationalStatus.Up)
            .SelectMany(a => a.GetIPProperties().GatewayAddresses)
            .Select(g => g.Address)
            .Where(ip => ip.AddressFamily == AddressFamily.InterNetwork)
            .Select(ip => ip.ToString())
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
    }

    private static string BuildEvidence(PingReply? ping, string mac, IReadOnlyList<int> ports, string hostname)
    {
        var evidence = new List<string>();
        if (ping?.Status == IPStatus.Success)
            evidence.Add($"ICMP応答 TTL={(ping.Options is null ? "不明" : ping.Options.Ttl.ToString())}");
        if (mac != "取得不可") evidence.Add("Windows ARPテーブルからMAC取得");
        if (!string.IsNullOrWhiteSpace(hostname) && hostname != "不明") evidence.Add("逆引きDNS名");
        if (ports.Count > 0) evidence.Add("TCP接続確認: " + string.Join(",", ports));
        return string.Join("; ", evidence);
    }

    private static string ServiceName(int port) => KnownServices.TryGetValue(port, out var name) ? name : "unknown";

    private static uint ToSortableIp(string ip) => IPAddress.TryParse(ip, out var parsed)
        ? BinaryPrimitives.ReadUInt32BigEndian(parsed.GetAddressBytes())
        : uint.MaxValue;
}

public static class FingerprintEngine
{
    public static (string Name, int Confidence) GuessOperatingSystem(int? ttl, IReadOnlyCollection<int> openPorts)
    {
        if (ttl is null || ttl <= 0)
            return ("不明（応答情報不足）", 0);

        if (ttl >= 200)
            return ("ネットワーク機器・組込みOS候補", 25);
        if (ttl >= 100)
            return ("Windows系候補", openPorts.Contains(445) || openPorts.Contains(3389) ? 45 : 30);
        if (ttl >= 50)
            return ("Linux / Android / macOS系候補", openPorts.Contains(22) ? 40 : 25);
        if (ttl >= 25)
            return ("組込み機器候補", 20);
        return ("不明（TTLが特殊）", 10);
    }

    public static string GuessDeviceType(IReadOnlyCollection<int> ports)
    {
        if (ports.Contains(9100) || ports.Contains(631)) return "プリンター候補";
        if (ports.Contains(554)) return "カメラ / 映像機器候補";
        if (ports.Contains(445) || ports.Contains(3389)) return "Windows PC候補";
        if (ports.Contains(22)) return "サーバー / Linux機器候補";
        if (ports.Contains(1900) || ports.Contains(2869) || ports.Contains(3702)) return "UPnP / IoT機器候補";
        return "不明";
    }
}

public static class OuiLookup
{
    public static string Lookup(string mac)
    {
        // A full IEEE MA-L/MA-M snapshot is intentionally a separate, versioned data asset.
        // Do not guess manufacturers when the local dictionary has no matching prefix.
        return mac.Length >= 8 && mac != "取得不可" ? "OUI辞書未収録" : "取得不可";
    }
}

public sealed record ProtocolObservation(IPAddress Address, string Protocol, string Detail);

public static class ProtocolDiscovery
{
    public static async Task<IReadOnlyList<ProtocolObservation>> DiscoverAsync(TimeSpan totalBudget, CancellationToken token)
    {
        var results = new ConcurrentBag<ProtocolObservation>();
        using var budget = CancellationTokenSource.CreateLinkedTokenSource(token);
        budget.CancelAfter(totalBudget);

        await DiscoverUdpAsync("SSDP", 1900, IPAddress.Parse("239.255.255.250"),
            Encoding.ASCII.GetBytes("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n"),
            results, TimeSpan.FromSeconds(2), budget.Token);

        await DiscoverUdpAsync("mDNS", 5353, IPAddress.Parse("224.0.0.251"),
            BuildMdnsQuery(), results, TimeSpan.FromSeconds(2), budget.Token);

        const string probe = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\" " +
            "xmlns:w=\"http://schemas.xmlsoap.org/ws/2004/09/discovery\"><e:Header>" +
            "<w:MessageID>urn:uuid:7a2e64b4-5f8c-4e3b-8f0a-000000000001</w:MessageID>" +
            "<w:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>" +
            "<w:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action>" +
            "</e:Header><e:Body><w:Probe/></e:Body></e:Envelope>";
        await DiscoverUdpAsync("WS-Discovery", 3702, IPAddress.Parse("239.255.255.250"),
            Encoding.UTF8.GetBytes(probe), results, TimeSpan.FromSeconds(2), budget.Token);

        var ipv6SsdpPayload = Encoding.ASCII.GetBytes(
            "M-SEARCH * HTTP/1.1\r\nHOST: [FF02::C]:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n");
        await DiscoverIpv6Async("SSDP-IPv6", 1900, IPAddress.Parse("ff02::c"), ipv6SsdpPayload,
            results, TimeSpan.FromSeconds(1), budget.Token);
        await DiscoverIpv6Async("mDNS-IPv6", 5353, IPAddress.Parse("ff02::fb"), BuildMdnsQuery(),
            results, TimeSpan.FromSeconds(1), budget.Token);

        return results.ToList();
    }

    private static async Task DiscoverIpv6Async(string protocol, int port, IPAddress multicast,
        byte[] payload, ConcurrentBag<ProtocolObservation> results, TimeSpan timeout, CancellationToken token)
    {
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces()
                     .Where(a => a.OperationalStatus == OperationalStatus.Up))
        {
            if (token.IsCancellationRequested) return;
            try
            {
                var ipv6 = adapter.GetIPProperties().GetIPv6Properties();
                if (ipv6 is null) continue;
                using var udp = new UdpClient(AddressFamily.InterNetworkV6);
                udp.Client.SetSocketOption(SocketOptionLevel.IPv6, SocketOptionName.MulticastInterface, ipv6.Index);
                var scopedGroup = new IPAddress(multicast.GetAddressBytes(), ipv6.Index);
                await udp.SendAsync(payload, new IPEndPoint(scopedGroup, port), token);
                var until = DateTimeOffset.UtcNow + timeout;
                while (DateTimeOffset.UtcNow < until && !token.IsCancellationRequested)
                {
                    using var receiveBudget = CancellationTokenSource.CreateLinkedTokenSource(token);
                    receiveBudget.CancelAfter(TimeSpan.FromMilliseconds(250));
                    try
                    {
                        var packet = await udp.ReceiveAsync(receiveBudget.Token);
                        var detail = Summarize(Encoding.UTF8.GetString(packet.Buffer));
                        results.Add(new ProtocolObservation(packet.RemoteEndPoint.Address, protocol, detail));
                    }
                    catch (OperationCanceledException) when (!token.IsCancellationRequested)
                    {
                        // Keep polling this interface for the remainder of the short discovery window.
                    }
                }
            }
            catch (Exception ex) when (ex is SocketException or OperationCanceledException or ObjectDisposedException or ArgumentException or NetworkInformationException)
            {
                // An interface without IPv6 multicast support is skipped, not fatal to the scan.
            }
        }
    }

    private static byte[] BuildMdnsQuery()
    {
        using var stream = new MemoryStream();
        using var writer = new BinaryWriter(stream);
        writer.Write((byte)0); writer.Write((byte)0); // transaction ID
        writer.Write((byte)0); writer.Write((byte)0); // flags
        writer.Write((byte)0); writer.Write((byte)1); // questions
        writer.Write(new byte[6]); // answer/authority/additional counts
        foreach (var label in "_services._dns-sd._udp.local".Split('.'))
        {
            var data = Encoding.ASCII.GetBytes(label);
            writer.Write((byte)data.Length);
            writer.Write(data);
        }
        writer.Write((byte)0);
        writer.Write((byte)0); writer.Write((byte)12); // PTR
        writer.Write((byte)0x80); writer.Write((byte)1); // IN + unicast response requested
        return stream.ToArray();
    }

    private static async Task DiscoverUdpAsync(string protocol, int port, IPAddress multicast,
        byte[] payload, ConcurrentBag<ProtocolObservation> results, TimeSpan timeout, CancellationToken token)
    {
        try
        {
            using var udp = new UdpClient(AddressFamily.InterNetwork);
            udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            await udp.SendAsync(payload, new IPEndPoint(multicast, port), token);
            var until = DateTimeOffset.UtcNow + timeout;
            while (DateTimeOffset.UtcNow < until && !token.IsCancellationRequested)
            {
                using var receiveBudget = CancellationTokenSource.CreateLinkedTokenSource(token);
                receiveBudget.CancelAfter(TimeSpan.FromMilliseconds(350));
                try
                {
                    var packet = await udp.ReceiveAsync(receiveBudget.Token);
                    var text = Encoding.UTF8.GetString(packet.Buffer);
                    var detail = protocol == "SSDP" ? ExtractSsdpSummary(text) : Summarize(text);
                    results.Add(new ProtocolObservation(packet.RemoteEndPoint.Address, protocol, detail));
                }
                catch (OperationCanceledException) when (!token.IsCancellationRequested)
                {
                    // Poll again without leaving a pending receive on the socket.
                }
            }
        }
        catch (Exception ex) when (ex is SocketException or OperationCanceledException or ObjectDisposedException)
        {
            // Discovery is best effort. An unsupported interface or blocked multicast must not fail the scan.
        }
    }

    private static string ExtractSsdpSummary(string raw)
    {
        var wanted = raw.Split("\r\n", StringSplitOptions.RemoveEmptyEntries)
            .Where(line => line.StartsWith("SERVER:", StringComparison.OrdinalIgnoreCase) ||
                           line.StartsWith("ST:", StringComparison.OrdinalIgnoreCase) ||
                           line.StartsWith("USN:", StringComparison.OrdinalIgnoreCase) ||
                           line.StartsWith("LOCATION:", StringComparison.OrdinalIgnoreCase))
            .Take(4);
        return string.Join(" | ", wanted).Trim();
    }

    private static string Summarize(string raw)
    {
        var cleaned = new string(raw.Where(c => !char.IsControl(c) || c == '\n' || c == '\r').ToArray());
        return cleaned.Length > 180 ? cleaned[..180] : cleaned;
    }
}