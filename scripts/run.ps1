param([ValidateSet('server','cli','benchmark')][string]$Mode = 'server', [Parameter(ValueFromRemainingArguments=$true)][string[]]$CommandArgs)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jdk = Get-ChildItem -LiteralPath (Join-Path $root '.tools') -Directory -Filter 'jdk-*' | Select-Object -First 1
$java = if ($jdk) { Join-Path $jdk.FullName 'bin/java.exe' } else { 'java' }
$module = if ($Mode -eq 'benchmark') { 'benchmarks' } else { $Mode }
$jar = Join-Path $root "jredis-$module/target/jredis-$module-1.0.0.jar"
if (!(Test-Path -LiteralPath $jar)) { throw 'Build first: ./scripts/mvn.ps1 clean verify' }
Push-Location $root
try { & $java -jar $jar @CommandArgs } finally { Pop-Location }
