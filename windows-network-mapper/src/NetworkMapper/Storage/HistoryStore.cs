using Microsoft.Data.Sqlite;
using System.IO;

namespace NetworkMapper;

public sealed class HistoryStore
{
    static HistoryStore() => SQLitePCL.Batteries.Init();

    private readonly string _databasePath;

    public HistoryStore()
    {
        var folder = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "NetworkMapper");
        Directory.CreateDirectory(folder);
        _databasePath = Path.Combine(folder, "history.db");
    }

    private SqliteConnection CreateConnection() => new($"Data Source={_databasePath}");

    public async Task InitializeAsync(CancellationToken token = default)
    {
        await using var connection = CreateConnection();
        await connection.OpenAsync(token);
        await using var command = connection.CreateCommand();
        command.CommandText = """
            CREATE TABLE IF NOT EXISTS device_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                scanned_at TEXT NOT NULL,
                target TEXT NOT NULL,
                ip_address TEXT NOT NULL,
                host_name TEXT NOT NULL,
                mac_address TEXT NOT NULL,
                manufacturer TEXT NOT NULL,
                device_type TEXT NOT NULL,
                os_candidate TEXT NOT NULL,
                confidence INTEGER NOT NULL,
                ports TEXT NOT NULL,
                protocols TEXT NOT NULL,
                evidence TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS ix_device_snapshots_scanned_at
            ON device_snapshots(scanned_at);
            """;
        await command.ExecuteNonQueryAsync(token);
    }

    public async Task SaveAsync(ScanSummary summary, CancellationToken token = default)
    {
        await using var connection = CreateConnection();
        await connection.OpenAsync(token);
        await using var transaction = await connection.BeginTransactionAsync(token);
        foreach (var device in summary.Devices)
        {
            await using var command = connection.CreateCommand();
            command.Transaction = (SqliteTransaction)transaction;
            command.CommandText = """
                INSERT INTO device_snapshots
                (scanned_at, target, ip_address, host_name, mac_address, manufacturer,
                 device_type, os_candidate, confidence, ports, protocols, evidence)
                VALUES ($date, $target, $ip, $host, $mac, $manufacturer,
                        $type, $os, $confidence, $ports, $protocols, $evidence);
                """;
            command.Parameters.AddWithValue("$date", summary.FinishedAt.ToString("O"));
            command.Parameters.AddWithValue("$target", summary.Target);
            command.Parameters.AddWithValue("$ip", device.IpAddress);
            command.Parameters.AddWithValue("$host", device.HostName);
            command.Parameters.AddWithValue("$mac", device.MacAddress);
            command.Parameters.AddWithValue("$manufacturer", device.Manufacturer);
            command.Parameters.AddWithValue("$type", device.DeviceType);
            command.Parameters.AddWithValue("$os", device.OsCandidate);
            command.Parameters.AddWithValue("$confidence", device.OsConfidence);
            command.Parameters.AddWithValue("$ports", device.OpenPortsText);
            command.Parameters.AddWithValue("$protocols", device.Protocols);
            command.Parameters.AddWithValue("$evidence", device.Evidence);
            await command.ExecuteNonQueryAsync(token);
        }
        await transaction.CommitAsync(token);
    }

    public async Task<IReadOnlyList<HistoryRecord>> LoadRecentAsync(int limit = 200, CancellationToken token = default)
    {
        var rows = new List<HistoryRecord>();
        await using var connection = CreateConnection();
        await connection.OpenAsync(token);
        await using var command = connection.CreateCommand();
        command.CommandText = """
            SELECT scanned_at, target, ip_address, host_name, os_candidate, ports, protocols
            FROM device_snapshots
            ORDER BY id DESC
            LIMIT $limit;
            """;
        command.Parameters.AddWithValue("$limit", Math.Clamp(limit, 1, 1000));
        await using var reader = await command.ExecuteReaderAsync(token);
        while (await reader.ReadAsync(token))
        {
            rows.Add(new HistoryRecord(
                DateTimeOffset.TryParse(reader.GetString(0), out var date) ? date : DateTimeOffset.MinValue,
                reader.GetString(1), reader.GetString(2), reader.GetString(3),
                reader.GetString(4), reader.GetString(5), reader.GetString(6)));
        }
        return rows;
    }
}

public sealed record HistoryRecord(
    DateTimeOffset ScannedAt,
    string Target,
    string IpAddress,
    string HostName,
    string OsCandidate,
    string Ports,
    string Protocols);
