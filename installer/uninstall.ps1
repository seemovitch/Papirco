# Papirco - deinstalacija (pokreće se iz "Aplikacije > Instalirane aplikacije")
param([switch]$Quiet)
$ErrorActionPreference = 'Continue'
Add-Type -AssemblyName System.Windows.Forms

$target = Join-Path $env:LOCALAPPDATA 'Programs\Papirco'
$data   = Join-Path $env:LOCALAPPDATA 'Papirco'
$title  = 'Papirco - deinstalacija'

if (-not $Quiet) {
    $answer = [System.Windows.Forms.MessageBox]::Show('Ukloniti Papirco sa ovog računara?', $title, 'YesNo', 'Question')
    if ($answer -ne 'Yes') { exit 1 }
}

Get-Process -Name 'Papirco' -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$target*" } | Stop-Process -Force
Start-Sleep -Seconds 1

Remove-Item (Join-Path ([Environment]::GetFolderPath('Programs')) 'Papirco.lnk') -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Papirco.lnk') -Force -ErrorAction SilentlyContinue
Remove-Item 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Papirco' -Recurse -Force -ErrorAction SilentlyContinue

# Naučeno (modeli, dnevnik učenja, podešavanja, šabloni) se briše samo ako korisnik to izričito izabere
if (-not $Quiet -and (Test-Path $data)) {
    $answer = [System.Windows.Forms.MessageBox]::Show(
        "Obrisati i sve što je Zorka naučila na ovom računaru, podešavanja, istoriju i sačuvane šablone?`n`n($data)`n`nIzaberi 'Ne' da ih sačuvaš za ponovnu instalaciju.",
        $title, 'YesNo', 'Warning', 'Button2')
    if ($answer -eq 'Yes') { Remove-Item $data -Recurse -Force -ErrorAction SilentlyContinue }
}

# Folder programa se briše posle izlaska iz ove skripte (ona se nalazi u njemu)
Start-Process cmd.exe -ArgumentList "/c timeout /t 2 /nobreak >nul & rmdir /s /q `"$target`"" -WindowStyle Hidden

if (-not $Quiet) {
    [System.Windows.Forms.MessageBox]::Show('Papirco je uklonjen.', $title, 'OK', 'Information') | Out-Null
}
