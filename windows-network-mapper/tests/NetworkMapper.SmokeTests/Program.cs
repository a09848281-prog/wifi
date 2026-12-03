using NetworkMapper;

var passed = 0;

void Check(string name, Action action)
{
    try
    {
        action();
        Console.WriteLine($"PASS: {name}");
        passed++;
    }
    catch (Exception ex)
    {
        Console.Error.WriteLine($"FAIL: {name}: {ex.Message}");
        Environment.ExitCode = 1;
    }
}

Check("IPv4 /30 yields two usable hosts", () =>
{
    var range = NetworkTargetParser.Parse("192.168.10.0/30");
    if (range.Hosts.Count != 2 ||
        range.Hosts[0].ToString() != "192.168.10.1" ||
        range.Hosts[1].ToString() != "192.168.10.2")
        throw new Exception("Unexpected /30 host list.");
});

Check("IPv4 /32 yields one host", () =>
{
    var range = NetworkTargetParser.Parse("192.0.2.7/32");
    if (range.Hosts.Count != 1 || range.Hosts[0].ToString() != "192.0.2.7")
        throw new Exception("Unexpected /32 host list.");
});

Check("Large ranges are rejected before enumeration", () =>
{
    try
    {
        _ = NetworkTargetParser.Parse("10.0.0.0/16");
        throw new Exception("Expected the 4096-address safety limit.");
    }
    catch (InvalidOperationException) { }
});

Check("Port list and range parsing", () =>
{
    var ports = NetworkTargetParser.ParsePorts("22,80,443,8000-8002");
    if (!ports.SequenceEqual(new[] { 22, 80, 443, 8000, 8001, 8002 }))
        throw new Exception("Port list did not match.");
});

Check("Invalid ports are rejected", () =>
{
    try
    {
        _ = NetworkTargetParser.ParsePorts("0,80");
        throw new Exception("Port zero should be rejected.");
    }
    catch (FormatException) { }
});

Check("TTL-only OS guesses remain low confidence", () =>
{
    var guess = FingerprintEngine.GuessOperatingSystem(64, Array.Empty<int>());
    if (guess.Confidence > 35)
        throw new Exception("TTL-only guess confidence is too high.");
});

Check("Printer port classification", () =>
{
    if (FingerprintEngine.GuessDeviceType(new[] { 631 }) != "プリンター候補")
        throw new Exception("Printer classification failed.");
});

Console.WriteLine($"{passed} smoke tests passed.");
if (Environment.ExitCode != 0)
    Environment.Exit(1);