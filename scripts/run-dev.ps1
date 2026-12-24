$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'load-env.ps1')
Import-ProjectEnvironment -ProjectRoot $projectRoot

Push-Location $projectRoot
try {
    & .\mvnw.cmd spring-boot:run `
        '-Dspring-boot.run.profiles=dev' `
        '-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC' `
        '-Dspring-boot.run.addResources=true'

    $exitCode = $LASTEXITCODE
}
finally {
    Pop-Location
}

exit $exitCode