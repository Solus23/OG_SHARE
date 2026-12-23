# OG Share Windows Companion
Set-Location $PSScriptRoot
if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
  Write-Error "Node.js 20+ is required for standalone mode. Download the installer from GitHub Releases or install Node.js."
  exit 1
}
node standalone.js
