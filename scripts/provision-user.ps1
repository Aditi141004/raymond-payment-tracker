$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'load-env.ps1')
Import-ProjectEnvironment -ProjectRoot $projectRoot

$jarPath = Join-Path $projectRoot 'target\payment-tracker-0.0.1-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf)) {
    throw 'Packaged application JAR not found. Build the project before provisioning.'
}

$exitCode = 1
Push-Location $projectRoot
try {
    & java.exe '-Duser.timezone=UTC' '-jar' $jarPath '--spring.profiles.active=dev,provision'
    $exitCode = $LASTEXITCODE
}
finally {
    Pop-Location
}

exit $exitCode
