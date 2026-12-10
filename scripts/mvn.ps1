$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jdk = Get-ChildItem -LiteralPath (Join-Path $root '.tools') -Directory -Filter 'jdk-*' | Select-Object -First 1
$maven = Get-ChildItem -LiteralPath (Join-Path $root '.tools') -Directory -Filter 'apache-maven-*' | Select-Object -First 1
if (!$jdk -or !$maven) { throw 'Install JDK 21+ and Maven, or run scripts/bootstrap.ps1.' }
$env:JAVA_HOME = $jdk.FullName
$env:PATH = "$($jdk.FullName)\bin;$env:PATH"
& (Join-Path $maven.FullName 'bin/mvn.cmd') "-Dmaven.repo.local=$root/.tools/m2" @args
exit $LASTEXITCODE
