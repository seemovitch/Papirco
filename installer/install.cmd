@echo off
rem PapircoSetup.exe je 32-bitni; "sysnative" daje 64-bitni PowerShell kad postoji
set PS=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe
if exist %SystemRoot%\Sysnative\WindowsPowerShell\v1.0\powershell.exe set PS=%SystemRoot%\Sysnative\WindowsPowerShell\v1.0\powershell.exe
"%PS%" -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "%~dp0install.ps1"
