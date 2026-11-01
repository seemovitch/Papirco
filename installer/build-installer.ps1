# Pravi Windows instaler Papirco-a: target\installer\PapircoSetup.exe
#
# Upotreba (iz PowerShell-a, u folderu projekta):
#   powershell -ExecutionPolicy Bypass -File installer\build-installer.ps1
#   powershell -ExecutionPolicy Bypass -File installer\build-installer.ps1 -Version 2.1 -SkipTests
#   powershell -ExecutionPolicy Bypass -File installer\build-installer.ps1 -Mvn "C:\alati\maven\bin\mvn.cmd"
#
# Potrebno: JDK 21+ (sa alatom jpackage) i Maven. Sve ostalo je deo Windows-a (IExpress).
# Koraci: Maven (testovi, jar, biblioteke) -> jpackage (Papirco.exe + sopstvena Java) -> IExpress (jedan setup .exe
# koji pokrece install.ps1). Instalacija je za trenutnog korisnika, bez administratorskih prava.
param(
    [string]$Version = '2.0',
    [string]$Mvn = 'mvn',
    [switch]$SkipTests
)
$ErrorActionPreference = 'Stop'

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$build = Join-Path $root 'target\installer'
$input_ = Join-Path $build 'input'
$payload = Join-Path $build 'payload'

function Step($text) { Write-Host "==> $text" -ForegroundColor Cyan }
function Tool($name) {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\$name.exe"))) {
        return (Join-Path $env:JAVA_HOME "bin\$name.exe")
    }
    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if (-not $cmd) { throw "$name nije pronadjen - instaliraj JDK 21+ i postavi JAVA_HOME ili PATH" }
    return $cmd.Source
}
function Run($exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe nije uspeo (izlazni kod $LASTEXITCODE)" }
}

$java = Tool 'java'
$jpackage = Tool 'jpackage'

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Join-Path $input_ 'models'), $payload | Out-Null

Step 'Maven: prevodjenje, testovi i jar'
Push-Location $root
try {
    $mvnArgs = @('-B', '-ntp', 'package')
    if ($SkipTests) { $mvnArgs += '-DskipTests' }
    Run $Mvn $mvnArgs
    Run $Mvn @('-B', '-ntp', '-q', 'dependency:copy-dependencies', '-DincludeScope=runtime', "-DoutputDirectory=$input_")
}
finally { Pop-Location }

$jar = Get-ChildItem (Join-Path $root 'target') -Filter '*.jar' | Where-Object { $_.Name -notlike '*-sources*' } | Select-Object -First 1
if (-not $jar) { throw 'Maven nije napravio jar u target\' }
Copy-Item $jar.FullName (Join-Path $input_ 'papirco.jar')
# JavaFX bez oznake platforme su prazni jar-ovi (prava biblioteka je *-win.jar) - nisu potrebni
Get-ChildItem $input_ -Filter 'javafx-*.jar' | Where-Object { $_.Name -notlike '*-win.jar' } | Remove-Item

# Fabricki modeli (bez models\local - to je ono sto je naucio ovaj racunar)
Copy-Item (Join-Path $root 'models\*.bin'), (Join-Path $root 'models\models.txt') (Join-Path $input_ 'models')

Step 'Ikonica'
$res = Join-Path $root 'src\main\resources\ui'
$ico = Join-Path $build 'papirco.ico'
Run $java (@((Join-Path $here 'MakeIco.java'), $ico) + (16, 32, 48, 64, 128, 256 | ForEach-Object { Join-Path $res "ikonica-$_.png" }))

Step 'jpackage: Papirco.exe sa sopstvenom Javom'
$modules = 'java.base,java.desktop,java.xml,java.logging,java.scripting,java.sql,java.naming,java.management,' +
           'java.prefs,java.datatransfer,jdk.unsupported,jdk.unsupported.desktop,jdk.xml.dom,jdk.charsets,jdk.zipfs,' +
           'jdk.localedata,jdk.crypto.cryptoki'
Run $jpackage @('--type', 'app-image', '--name', 'Papirco', '--input', $input_, '--main-jar', 'papirco.jar',
    '--main-class', 'ui.Launcher', '--icon', $ico, '--app-version', $Version, '--vendor', 'seemovitch',
    '--description', 'Papirco - AI asistent za dokumente', '--add-modules', $modules,
    '--jlink-options', '--strip-debug --no-man-pages --no-header-files --strip-native-commands --compress=zip-6',
    '--dest', (Join-Path $build 'image'))

Step 'Paket za instalaciju'
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::CreateFromDirectory((Join-Path $build 'image\Papirco'), (Join-Path $payload 'Papirco.zip'),
    [System.IO.Compression.CompressionLevel]::Optimal, $false)
$utf8Bom = New-Object System.Text.UTF8Encoding $true
$installText = [IO.File]::ReadAllText((Join-Path $here 'install.ps1'), [Text.Encoding]::UTF8)
$installText = $installText -replace "\`$version = '[^']*'", "`$version = '$Version'"
[IO.File]::WriteAllText((Join-Path $payload 'install.ps1'), $installText, $utf8Bom)
[IO.File]::WriteAllText((Join-Path $payload 'uninstall.ps1'),
    [IO.File]::ReadAllText((Join-Path $here 'uninstall.ps1'), [Text.Encoding]::UTF8), $utf8Bom)
Copy-Item (Join-Path $here 'install.cmd') $payload

Step 'IExpress: PapircoSetup.exe'
# IExpress ne podnosi duge putanje - koristi se kratak (8.3) oblik foldera
$short = (New-Object -ComObject Scripting.FileSystemObject).GetFolder($build).ShortPath
$sed = @"
[Version]
Class=IEXPRESS
SEDVersion=3
[Options]
PackagePurpose=InstallApp
ShowInstallProgramWindow=1
HideExtractAnimation=0
UseLongFileName=1
InsideCompressed=0
CAB_FixedSize=0
CAB_ResvCodeSigning=0
RebootMode=N
InstallPrompt=%InstallPrompt%
DisplayLicense=%DisplayLicense%
FinishMessage=%FinishMessage%
TargetName=%TargetName%
FriendlyName=%FriendlyName%
AppLaunched=%AppLaunched%
PostInstallCmd=%PostInstallCmd%
AdminQuietInstCmd=%AdminQuietInstCmd%
UserQuietInstCmd=%UserQuietInstCmd%
SourceFiles=SourceFiles
[Strings]
InstallPrompt=Instalirati Papirco $Version (AI asistent za dokumente)?
DisplayLicense=
FinishMessage=
TargetName=$short\PapircoSetup.exe
FriendlyName=Papirco $Version - instalacija
AppLaunched=cmd.exe /c install.cmd
PostInstallCmd=<None>
AdminQuietInstCmd=
UserQuietInstCmd=
FILE0="Papirco.zip"
FILE1="install.ps1"
FILE2="uninstall.ps1"
FILE3="install.cmd"
[SourceFiles]
SourceFiles0=$short\payload\
[SourceFiles0]
%FILE0%=
%FILE1%=
%FILE2%=
%FILE3%=
"@
$sedFile = Join-Path $build 'papirco.sed'
[IO.File]::WriteAllText($sedFile, $sed, [Text.Encoding]::Default)
$p = Start-Process (Join-Path $env:SystemRoot 'System32\iexpress.exe') -ArgumentList "/N /Q $short\papirco.sed" -Wait -PassThru
$setup = Join-Path $build 'PapircoSetup.exe'
if ($p.ExitCode -ne 0 -or -not (Test-Path $setup)) { throw "IExpress nije uspeo (izlazni kod $($p.ExitCode))" }

Write-Host ''
Write-Host ("Gotovo: {0} ({1:N1} MB)" -f $setup, ((Get-Item $setup).Length / 1MB)) -ForegroundColor Green
