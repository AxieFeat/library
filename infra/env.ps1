# Выполняется из каждого терминала PowerShell перед запуском сервиса или Compose.
$envPath = Join-Path $PSScriptRoot '.env'
if (-not (Test-Path -LiteralPath $envPath)) {
    $values = "CATALOG_PASSWORD=$([guid]::NewGuid().ToString('N'))`nCIRCULATION_PASSWORD=$([guid]::NewGuid().ToString('N'))`n"
    try {
        $stream = [System.IO.File]::Open($envPath, 'CreateNew', 'Write', 'None')
        try {
            $bytes = [System.Text.Encoding]::ASCII.GetBytes($values)
            $stream.Write($bytes, 0, $bytes.Length)
        } finally { $stream.Dispose() }
    } catch [System.IO.IOException] {
        if (-not (Test-Path -LiteralPath $envPath)) { throw }
    }
}
$config = ConvertFrom-StringData (Get-Content -Raw -LiteralPath $envPath)
foreach ($key in 'CATALOG_PASSWORD','CIRCULATION_PASSWORD') {
    if ([string]::IsNullOrWhiteSpace($config[$key])) { throw "Заполните $key в infra/.env" }
    [Environment]::SetEnvironmentVariable($key,$config[$key],'Process')
}
