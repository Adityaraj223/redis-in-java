$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root '.tools'
New-Item -ItemType Directory -Force -Path $tools | Out-Null
if (!(Get-ChildItem -LiteralPath $tools -Directory -Filter 'jdk-*')) {
    $assets = Invoke-RestMethod 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=windows'
    $package = $assets[0].binary.package
    $zip = Join-Path $tools 'jdk.zip'
    Invoke-WebRequest -Uri $package.link -OutFile $zip
    if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant() -ne $package.checksum.ToLowerInvariant()) { throw 'JDK checksum mismatch' }
    Expand-Archive -LiteralPath $zip -DestinationPath $tools -Force
}
if (!(Test-Path -LiteralPath (Join-Path $tools 'apache-maven-3.9.12'))) {
    $url = 'https://archive.apache.org/dist/maven/maven-3/3.9.12/binaries/apache-maven-3.9.12-bin.zip'
    $zip = Join-Path $tools 'maven.zip'
    Invoke-WebRequest -Uri $url -OutFile $zip
    $expected = (Invoke-WebRequest -Uri "$url.sha512").Content.Trim().Split(' ')[0]
    if ((Get-FileHash -LiteralPath $zip -Algorithm SHA512).Hash.ToLowerInvariant() -ne $expected.ToLowerInvariant()) { throw 'Maven checksum mismatch' }
    Expand-Archive -LiteralPath $zip -DestinationPath $tools -Force
}
Write-Host 'Portable tools ready. Build: ./scripts/mvn.ps1 clean verify'
