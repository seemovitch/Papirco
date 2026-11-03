# Pravi Windows instaler Papirco-a: target\installer\PapircoSetup.exe
#
# Preporuceno pokretanje (iz cmd-a ili dvoklikom, u folderu projekta):
#   installer\build-installer.cmd                                  (verzija 3.0, testovi, mvn iz PATH-a)
#   installer\build-installer.cmd 3.1 "C:\alati\maven\bin\mvn.cmd" -SkipTests
# build-installer.cmd poziva ovaj skript u dva dela (-Stage prepare, pa -Stage package), a jlink i jpackage pokrece sam
# cmd. Razlog: na nekim racunarima zastita Windows-a (Defender) ne dozvoljava programu koga je pokrenuo PowerShell
# SKRIPT (-File) da upise ucrtbase.dll - jlink/jpackage tada padnu sa AccessDeniedException (izmereno na ovom racunaru;
# isti jlink iz cmd-a, bash-a ili "powershell -Command" radi). -Stage all (podrazumevano) radi sve odavde, gde to sme.
#
# Potrebno: JDK 21+ (jlink, jpackage) i Maven. Sve ostalo je deo Windows-a (IExpress).
# Koraci: Maven (testovi, jar, biblioteke) -> jlink (sopstvena Java) -> jpackage (Papirco.exe) -> IExpress (jedan setup
# .exe koji pokrece install.ps1). Instalacija je za trenutnog korisnika, bez administratorskih prava.
param(
    [string]$Version = '3.0',
    [string]$Mvn = 'mvn',
    [switch]$SkipTests,
    [ValidateSet('all', 'prepare', 'package')]
    [string]$Stage = 'all'
)
$ErrorActionPreference = 'Stop'

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$build = Join-Path $root 'target\installer'
$input_ = Join-Path $build 'input'
$payload = Join-Path $build 'payload'
$ico = Join-Path $build 'papirco.ico'
$runtime = Join-Path $build 'runtime'

# Java moduli koje Papirco koristi (build-installer.cmd ih cita iz target\installer\modules.txt). java.net.http (Qwen server,
# preuzimanje modela) i jdk.management (provera RAM-a) su potrebni od Faze 1/5 - bez njih se instalirana aplikacija ne pokrene
$modules = 'java.base,java.desktop,java.xml,java.logging,java.scripting,java.sql,java.naming,java.management,' +
           'java.prefs,java.datatransfer,jdk.unsupported,jdk.unsupported.desktop,jdk.xml.dom,jdk.charsets,jdk.zipfs,' +
           'jdk.localedata,jdk.crypto.cryptoki,java.net.http,jdk.management'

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

if ($Stage -ne 'package') {
    $java = Tool 'java'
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
    # licence komponenti (Qwen3 Apache 2.0, llama.cpp MIT, font OFL, pregled biblioteka) - i u prozoru "Licence" u aplikaciji
    Copy-Item -Recurse (Join-Path $root 'src\main\resources\licenses') $input_

    Step 'Ikonica'
    $res = Join-Path $root 'src\main\resources\ui'
    Run $java (@((Join-Path $here 'MakeIco.java'), $ico) + (16, 32, 48, 64, 128, 256 | ForEach-Object { Join-Path $res "ikonica-$_.png" }))
    [IO.File]::WriteAllText((Join-Path $build 'modules.txt'), $modules, [Text.Encoding]::ASCII)

    if ($Stage -eq 'prepare') {
        Write-Host '  priprema gotova - sledi jlink i jpackage (build-installer.cmd)'
        exit 0
    }

    Step 'jlink: sopstvena Java (samo potrebni moduli)'
    Run (Tool 'jlink') @('--add-modules', $modules, '--strip-debug', '--no-man-pages', '--no-header-files', '--strip-native-commands',
        '--compress=zip-6', '--output', $runtime)

    Step 'jpackage: Papirco.exe sa sopstvenom Javom'
    Run (Tool 'jpackage') @('--type', 'app-image', '--name', 'Papirco', '--input', $input_, '--main-jar', 'papirco.jar',
        '--main-class', 'ui.Launcher', '--icon', $ico, '--app-version', $Version, '--vendor', 'seemovitch',
        '--description', 'Papirco - AI asistent za dokumente', '--runtime-image', $runtime,
        '--dest', (Join-Path $build 'image'))
}

if (-not (Test-Path (Join-Path $build 'image\Papirco\Papirco.exe'))) {
    throw 'nema target\installer\image\Papirco - prvo pokreni pripremu, jlink i jpackage (build-installer.cmd)'
}

Step 'Paket za instalaciju'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = Join-Path $payload 'Papirco.zip'
if (Test-Path $zip) { Remove-Item $zip -Force }
[System.IO.Compression.ZipFile]::CreateFromDirectory((Join-Path $build 'image\Papirco'), $zip,
    [System.IO.Compression.CompressionLevel]::Optimal, $false)
$utf8Bom = New-Object System.Text.UTF8Encoding $true
$installText = [IO.File]::ReadAllText((Join-Path $here 'install.ps1'), [Text.Encoding]::UTF8)
$installText = $installText -replace "\`$version = '[^']*'", "`$version = '$Version'"
[IO.File]::WriteAllText((Join-Path $payload 'install.ps1'), $installText, $utf8Bom)
[IO.File]::WriteAllText((Join-Path $payload 'uninstall.ps1'),
    [IO.File]::ReadAllText((Join-Path $here 'uninstall.ps1'), [Text.Encoding]::UTF8), $utf8Bom)
Copy-Item (Join-Path $here 'install.cmd') $payload -Force

# Instalacioni program u izgledu Papirco-a (installer\setup\PapircoSetup.cs): tamni prozor, logo, zlatna dugmad, sopstvena
# traka napretka, ikonica Papirco-a na .exe fajlu i isti takav Uninstall.exe. Prevodi ga C# kompajler koji je deo Windows-a
# (.NET Framework 4). Ako ga nema, pravi se jednostavniji IExpress paket (ispod).
$setup = Join-Path $build 'PapircoSetup.exe'
if (Test-Path $setup) { Remove-Item $setup -Force }
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (Test-Path $csc) {
    Step 'Instalacioni program (izgled Papirco-a): PapircoSetup.exe'
    $ui = Join-Path $root 'src\main\resources\ui'
    $versionFile = Join-Path $build 'version.txt'
    [IO.File]::WriteAllText($versionFile, $Version, [Text.Encoding]::ASCII)
    # program za uklanjanje je kopija istog fajla (instaler ga kopira u folder programa i pokrece sa /uninstall), da bi ga
    # Smart App Control / SmartScreen tretirali isto kao instaler koji je vec smeo da se pokrene
    $common = @('/nologo', '/target:winexe', '/codepage:65001', '/optimize', "/win32icon:$ico",
        '/r:System.Windows.Forms.dll', '/r:System.Drawing.dll', '/r:System.IO.Compression.dll', '/r:System.IO.Compression.FileSystem.dll',
        "/resource:$(Join-Path $ui 'papirco-logo.png'),logo.png", "/resource:$(Join-Path $ui 'ikonica-256.png'),icon.png",
        "/resource:$versionFile,version.txt")
    $source = Join-Path $here 'setup\PapircoSetup.cs'
    Run $csc ($common + @("/resource:$zip,Papirco.zip", "/out:$setup", $source))
    Write-Host ''
    Write-Host ("Gotovo: {0} ({1:N1} MB)" -f $setup, ((Get-Item $setup).Length / 1MB)) -ForegroundColor Green
    exit 0
}

Step 'IExpress: PapircoSetup.exe (nema C# kompajlera - jednostavniji paket)'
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
if ($p.ExitCode -ne 0 -or -not (Test-Path $setup)) { throw "IExpress nije uspeo (izlazni kod $($p.ExitCode))" }

Write-Host ''
Write-Host ("Gotovo: {0} ({1:N1} MB)" -f $setup, ((Get-Item $setup).Length / 1MB)) -ForegroundColor Green
