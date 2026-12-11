[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$JMeterBat,
    [ValidatePattern('^[A-Za-z0-9_-]{1,64}$')][string]$Sku,
    [int]$OrderPort = 8080,
    [int]$InventoryPort = 8081,
    [ValidateRange(1, 1000)][int]$Threads = 40,
    [ValidateRange(1, 100000)][int]$Loops = 25,
    [string]$ResultDirectory = (Join-Path $PSScriptRoot "local/$(Get-Date -Format 'yyyyMMdd-HHmmss-fff')"),
    [string]$MySql = 'mysql',
    [ValidateRange(1, 65535)][int]$DatabasePort = 3306
)

$ErrorActionPreference = 'Stop'
$requestCount = $Threads * $Loops
if ($requestCount -le 100) {
    throw 'The benchmark needs more than 100 requests to observe both reservation and sold-out responses.'
}

if (!$Sku) {
    if (!$env:INVENTORY_DB_PASSWORD) {
        throw 'Set INVENTORY_DB_PASSWORD for the inventory database before creating a benchmark SKU.'
    }
    $databaseUser = $env:INVENTORY_DB_USER
    if (!$databaseUser) {
        $databaseUser = 'flash_inventory'
    }
    $Sku = "bench-$([guid]::NewGuid().ToString('N'))"
    $previousPassword = $env:MYSQL_PWD
    try {
        $env:MYSQL_PWD = $env:INVENTORY_DB_PASSWORD
        & $MySql --no-defaults --protocol=TCP --host=127.0.0.1 "--port=$DatabasePort" "--user=$databaseUser" --database=flash_inventory --execute "INSERT INTO stock (sku, total, available) VALUES ('$Sku', 100, 100)"
        if ($LASTEXITCODE -ne 0) {
            throw "MySQL could not create benchmark SKU $Sku."
        }
    } finally {
        $env:MYSQL_PWD = $previousPassword
    }
}

$stockUrl = "http://127.0.0.1:$InventoryPort/inventory/stock/$Sku"
$initial = Invoke-RestMethod -Uri $stockUrl
if ($initial.total -ne 100 -or $initial.available -ne 100 -or $initial.reserved -ne 0 -or $initial.sold -ne 0) {
    throw 'Use a fresh SKU with exactly 100 available units and a hold time longer than the benchmark.'
}

$result = New-Item -ItemType Directory -Path $ResultDirectory
$samples = Join-Path $result.FullName 'samples.csv'
$jmeterLog = Join-Path $result.FullName 'jmeter.log'
$dashboard = Join-Path $result.FullName 'dashboard'
$testPlan = Join-Path $PSScriptRoot 'limited-stock.jmx'
$jmeterArgs = @(
    '-n', '-t', $testPlan, '-l', $samples, '-j', $jmeterLog, '-e', '-o', $dashboard
    "-JorderPort=$OrderPort", "-Jsku=$Sku", "-Jthreads=$Threads", "-Jloops=$Loops"
)
& $JMeterBat @jmeterArgs
if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $samples)) {
    throw "JMeter failed. See $jmeterLog"
}

$rows = @(Import-Csv -LiteralPath $samples)
if ($rows.Count -eq 0) {
    throw "JMeter returned no samples. See $jmeterLog"
}
$final = Invoke-RestMethod -Uri $stockUrl
$latencies = @($rows | ForEach-Object { [int]$_.elapsed } | Sort-Object)
$reserved = @($rows | Where-Object { $_.success -eq 'true' -and $_.responseMessage -eq 'RESERVED' }).Count
$soldOut = @($rows | Where-Object { $_.success -eq 'true' -and $_.responseMessage -eq 'SOLD_OUT' }).Count
$failed = $rows.Count - $reserved - $soldOut
$timeouts = @($rows | Where-Object {
    $_.success -ne 'true' -and "$($_.responseCode) $($_.responseMessage)" -match 'timed?\s*out|timeout'
}).Count
$first = ($rows | ForEach-Object { [long]$_.timeStamp } | Measure-Object -Minimum).Minimum
$last = ($rows | ForEach-Object { [long]$_.timeStamp + [long]$_.elapsed } | Measure-Object -Maximum).Maximum
$duration = [math]::Max(1, $last - $first)
$consistent = ($rows.Count -eq $requestCount -and $reserved -eq 100 -and $soldOut -eq ($requestCount - 100) -and
    $failed -eq 0 -and $final.total -eq 100 -and $final.available -eq 0 -and $final.reserved -eq 100 -and $final.sold -eq 0)

$summary = [ordered]@{
    timestamp = (Get-Date -Format o)
    sku = $Sku
    threads = $Threads
    loopsPerThread = $Loops
    rampUpSeconds = 1
    requests = $rows.Count
    reserved = $reserved
    soldOut = $soldOut
    failedSamples = $failed
    clientTimeouts = $timeouts
    clientTimeoutPercent = [math]::Round(100 * $timeouts / $rows.Count, 2)
    elapsedSeconds = [math]::Round($duration / 1000, 3)
    requestsPerSecond = [math]::Round(1000 * $rows.Count / $duration, 2)
    p95Milliseconds = $latencies[[int][math]::Ceiling($latencies.Count * 0.95) - 1]
    stockAfter = $final
    consistent = $consistent
}
$summary | ConvertTo-Json -Depth 4 | Tee-Object -FilePath (Join-Path $result.FullName 'summary.json')
if (!$consistent) {
    throw 'Benchmark did not satisfy the no-overselling assertions. Inspect summary.json and samples.csv.'
}
