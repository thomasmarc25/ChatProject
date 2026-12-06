param([string]$Destination = '')
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$defaultDestination = Join-Path $repoRoot 'release'
if (!$Destination) { $Destination = $defaultDestination }
New-Item -ItemType Directory -Force -Path $Destination | Out-Null
$destinationPath = (Resolve-Path -LiteralPath $Destination).Path

Push-Location $repoRoot
try {
    foreach ($module in @('chat-user', 'chat-server', 'chat-admin')) {
        $goal = if ($module -eq 'chat-user') { 'install' } else { 'verify' }
        & mvn --batch-mode -ntp -f "src/$module/pom.xml" clean $goal
        if ($LASTEXITCODE -ne 0) { throw "Maven failed in $module" }
        $classifier = if ($module -eq 'chat-server') { '' } else { '-standalone' }
        $artifact = "src/$module/target/$module-1.0.0-SNAPSHOT$classifier.jar"
        Copy-Item -LiteralPath $artifact -Destination (Join-Path $destinationPath "$module.jar") -Force
    }
    $example = Join-Path $destinationPath 'chatproject.properties.example'
    if ($destinationPath -ne $defaultDestination) {
        Copy-Item -LiteralPath 'release/chatproject.properties.example' -Destination $example -Force
    }
    $configuration = Join-Path $destinationPath 'chatproject.properties'
    if (!(Test-Path -LiteralPath $configuration)) {
        Copy-Item -LiteralPath $example -Destination $configuration
    }
} finally {
    Pop-Location
}
