# Installs Comicly from the .msix next to this script.
# Right-click → Run with PowerShell. The first time it asks for administrator rights once, to trust
# the Comicly test certificate (Comicly.cer, also next to this script). Later builds update in place.
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$cerPath = Join-Path $here 'Comicly.cer'
$msix = Get-ChildItem -Path $here -Filter '*.msix' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $msix) { throw "No .msix file next to this script." }

$cert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2 $cerPath
$trusted = Get-ChildItem Cert:\LocalMachine\TrustedPeople | Where-Object Thumbprint -eq $cert.Thumbprint
if (-not $trusted) {
    Write-Host "Trusting the Comicly certificate (needs administrator rights once)..."
    $import = "Import-Certificate -FilePath '$cerPath' -CertStoreLocation Cert:\LocalMachine\TrustedPeople | Out-Null"
    $p = Start-Process powershell -Verb RunAs -Wait -PassThru -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', $import
    if ($p.ExitCode -ne 0) { throw "Couldn't trust the certificate (exit code $($p.ExitCode))." }
}

# Installed for the current user (not elevated), so it shows in your Start menu.
Write-Host "Installing $($msix.Name)..."
Add-AppxPackage -Path $msix.FullName -ForceApplicationShutdown
Write-Host "Comicly is installed. Find it in the Start menu."
Read-Host "Press Enter to close"
