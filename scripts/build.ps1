$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$version = '2.0.4-souhi.3'
$sha256 = '1386314dafc24e6e27900d13721e5212d25977ea71ac4e31c1d32fc316bab774'
$root = Split-Path -Parent $PSScriptRoot
$wrapper = Join-Path $root 'mvnw'
if ($env:OS -eq 'Windows_NT') {
    $wrapper = Join-Path $root 'mvnw.cmd'
}

# A GitHub release has no Maven descriptor. Install the verified host JAR under its own version.
Push-Location $root
try {
    $path = Join-Path $root "target/waterdog-$version.jar"
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $path) | Out-Null
    $url = "https://github.com/souhiac/WaterdogPE/releases/download/v$version/Waterdog.jar"
    Invoke-WebRequest -Uri $url -OutFile $path -UseBasicParsing
    if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $sha256) {
        throw "WaterdogPE $version checksum mismatch"
    }

    & $wrapper -B install:install-file "-Dfile=$path" '-DgroupId=dev.waterdog.waterdogpe' '-DartifactId=waterdog' `
            "-Dversion=$version" '-Dpackaging=jar' '-DgeneratePom=true'
    if ($LASTEXITCODE -ne 0) {
        throw 'Failed to install the verified WaterdogPE release'
    }

    & $wrapper -B "-Dwaterdog.version=$version" clean verify
    if ($LASTEXITCODE -ne 0) {
        throw 'Transport verification failed'
    }
} finally {
    Pop-Location
}
