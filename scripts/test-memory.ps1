param([switch]$SkipCompile)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $repo
try {
    if (-not $SkipCompile) {
        & .\gradlew.bat :conversation:compileDebugUnitTestKotlin --no-daemon '-Pkotlin.incremental=false' '-Pkotlin.compiler.execution.strategy=in-process' '-Dkotlin.daemon.enabled=false'
        if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed' }
    }
    $jdkLine = Get-Content -LiteralPath 'gradle.properties' | Where-Object { $_ -match '^org.gradle.java.home=' } | Select-Object -First 1
    $jdk = $jdkLine.Substring('org.gradle.java.home='.Length)
    $cache = Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1'
    $jars = @(rg --files $cache -g 'junit-4.13.2.jar' -g 'hamcrest-core-1.3.jar' -g 'kotlin-stdlib-2.2.21.jar' -g 'kotlinx-serialization-core-jvm-1.9.0.jar' -g 'kotlinx-serialization-json-jvm-1.9.0.jar')
    if ($jars.Count -ne 5) { throw 'Expected five cached test runtime JARs; compile with Gradle first and check dependency versions.' }
    $classes = Get-ChildItem -LiteralPath 'conversation/build/tmp/kotlin-classes/debugUnitTest' -Recurse -Filter '*Test.class' |
        ForEach-Object { $_.FullName.Substring((Join-Path $repo 'conversation/build/tmp/kotlin-classes/debugUnitTest').Length + 1).Replace('\', '.').Replace('/', '.').Replace('.class', '') }
    if (-not $classes) { throw 'No compiled test classes found' }
    $classpath = (@('conversation/build/tmp/kotlin-classes/debug', 'conversation/build/tmp/kotlin-classes/debugUnitTest') + $jars) -join ';'
    & (Join-Path $jdk 'bin/java.exe') -cp $classpath org.junit.runner.JUnitCore @classes
    if ($LASTEXITCODE -ne 0) { throw 'JUnit tests failed' }
} finally { Pop-Location }
