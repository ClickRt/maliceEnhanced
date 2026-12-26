param(
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Agent = (Join-Path $PSScriptRoot '..\malice_guard.dll')
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$agentPath = (Resolve-Path -LiteralPath $Agent).Path
$work = New-Item -ItemType Directory -Force -Path (Join-Path $root 'build\native-guard\verification')
Push-Location $work.FullName
try {
    & "$Jdk\bin\javac.exe" --release 17 -encoding UTF-8 -d classes "$root\src\main\java\com\enchantmentSkill\nativeguard\GuardNative.java" "$root\src\main\java\com\enchantmentSkill\nativeguard\IntegrityMonitor.java" "$PSScriptRoot\GuardSmoke.java"
    if ($LASTEXITCODE) { throw 'Smoke compilation failed' }
    @('Premain-Class: com.enchantmentSkill.nativeguard.GuardSmoke','Can-Redefine-Classes: true','Can-Retransform-Classes: true','') | Set-Content -Encoding ascii MANIFEST.MF
    & "$Jdk\bin\jar.exe" cfm smoke.jar MANIFEST.MF -C classes .
    if ($LASTEXITCODE) { throw 'Smoke JAR failed' }
    & "$Jdk\bin\java.exe" -cp smoke.jar com.enchantmentSkill.nativeguard.GuardSmoke
    if ($LASTEXITCODE) { throw 'Fail-open test failed' }
    & "$Jdk\bin\java.exe" -Xcheck:jni -Xbatch -XX:+TieredCompilation "-agentpath:$agentPath" -javaagent:smoke.jar -cp smoke.jar com.enchantmentSkill.nativeguard.GuardSmoke agent
    if ($LASTEXITCODE) { throw 'Native test failed' }
} finally {
    Pop-Location
}
