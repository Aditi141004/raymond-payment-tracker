$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $projectRoot '.env'

if (-not (Test-Path -LiteralPath $envFile -PathType Leaf)) {
    throw "Missing .env file. Copy .env.example to .env and set a local password."
}

$values = @{}
$lineNumber = 0
foreach ($line in Get-Content -LiteralPath $envFile) {
    $lineNumber++
    $trimmedLine = $line.Trim()
    if (-not $trimmedLine -or $trimmedLine.StartsWith('#')) {
        continue
    }

    if ($trimmedLine -notmatch '^(?<name>[A-Za-z_][A-Za-z0-9_]*)=(?<value>.*)$') {
        throw "Invalid .env entry on line $lineNumber. Expected KEY=value."
    }

    $name = $Matches.name
    $value = $Matches.value
    if ($value.Length -ge 2 -and
        (($value.StartsWith('"') -and $value.EndsWith('"')) -or
         ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }

    $values[$name] = $value
}

foreach ($name in @('POSTGRES_DB', 'POSTGRES_USER', 'POSTGRES_PASSWORD')) {
    if (-not $values.ContainsKey($name) -or [string]::IsNullOrWhiteSpace($values[$name])) {
        throw "Missing required value for $name in .env."
    }

    Set-Item -Path "Env:$name" -Value $values[$name]
}

Push-Location $projectRoot
try {
    & .\mvnw.cmd spring-boot:run `
    '-Dspring-boot.run.profiles=dev' `
    '-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC'
    $exitCode = $LASTEXITCODE
}
finally {
    Pop-Location
}

exit $exitCode
