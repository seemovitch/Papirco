# Papirco - instalacija (pokrece je PapircoSetup.exe). Instalira za trenutnog korisnika, bez administratorskih prava:
#   program  -> %LOCALAPPDATA%\Programs\Papirco
#   podaci   -> %LOCALAPPDATA%\Papirco (modeli, naučeno, podešavanja - aplikacija ga sama pravi; ponovna instalacija ga ne briše)
param([switch]$Quiet)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.IO.Compression.FileSystem

$appName = 'Papirco'
$version = '2.0'
$target  = Join-Path $env:LOCALAPPDATA 'Programs\Papirco'
$here    = Split-Path -Parent $MyInvocation.MyCommand.Path
$zip     = Join-Path $here 'Papirco.zip'

try {
    # Ako je stara verzija pokrenuta, mora da se zatvori pre zamene fajlova
    $running = Get-Process -Name $appName -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$target*" }
    if ($running -and $Quiet) { $running | Stop-Process -Force; Start-Sleep -Seconds 2; $running = $null }
    if ($running) {
        $answer = [System.Windows.Forms.MessageBox]::Show(
            "Papirco je trenutno pokrenut. Zatvoriti ga i nastaviti instalaciju?",
            'Papirco - instalacija', 'OKCancel', 'Question')
        if ($answer -ne 'OK') { exit 1 }
        $running | Stop-Process -Force
        Start-Sleep -Seconds 2
    }

    # Program (ne podaci) se uvek postavlja iznova
    if (Test-Path $target) { Remove-Item $target -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $target | Out-Null
    [System.IO.Compression.ZipFile]::ExtractToDirectory($zip, $target)
    Copy-Item (Join-Path $here 'uninstall.ps1') $target -Force

    $exe = Join-Path $target 'Papirco.exe'

    # Prečice: meni Start i radna površina
    $shell = New-Object -ComObject WScript.Shell
    $links = @(
        (Join-Path ([Environment]::GetFolderPath('Programs')) 'Papirco.lnk'),
        (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Papirco.lnk')
    )
    foreach ($l in $links) {
        $s = $shell.CreateShortcut($l)
        $s.TargetPath = $exe
        $s.WorkingDirectory = $target
        $s.IconLocation = "$exe,0"
        $s.Description = 'Papirco - AI asistent za dokumente'
        $s.Save()
    }

    # Unos u "Aplikacije > Instalirane aplikacije" (za deinstalaciju)
    $key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Papirco'
    New-Item -Path $key -Force | Out-Null
    $sizeKb = [int]((Get-ChildItem $target -Recurse -File | Measure-Object Length -Sum).Sum / 1KB)
    $uninst = "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$target\uninstall.ps1`""
    Set-ItemProperty $key DisplayName 'Papirco'
    Set-ItemProperty $key DisplayVersion $version
    Set-ItemProperty $key Publisher 'seemovitch'
    Set-ItemProperty $key DisplayIcon "$exe,0"
    Set-ItemProperty $key InstallLocation $target
    Set-ItemProperty $key UninstallString $uninst
    Set-ItemProperty $key QuietUninstallString "$uninst -Quiet"
    Set-ItemProperty $key InstallDate (Get-Date -Format 'yyyyMMdd')
    New-ItemProperty $key -Name EstimatedSize -Value $sizeKb -PropertyType DWord -Force | Out-Null
    New-ItemProperty $key -Name NoModify -Value 1 -PropertyType DWord -Force | Out-Null
    New-ItemProperty $key -Name NoRepair -Value 1 -PropertyType DWord -Force | Out-Null

    if ($Quiet) { exit 0 }
    $answer = [System.Windows.Forms.MessageBox]::Show(
        "Papirco $version je instaliran.`n`nPrečice su u meniju Start i na radnoj površini.`n`nPokrenuti Papirco sada?",
        'Papirco - instalacija', 'YesNo', 'Information')
    if ($answer -eq 'Yes') { Start-Process $exe -WorkingDirectory $target }
    exit 0
}
catch {
    if ($Quiet) { Write-Error $_.Exception.Message; exit 1 }
    [System.Windows.Forms.MessageBox]::Show("Instalacija nije uspela:`n`n$($_.Exception.Message)",
        'Papirco - instalacija', 'OK', 'Error') | Out-Null
    exit 1
}
