$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$py = $env:CHAT_BRIDGE_PYTHON
if (-not $py) { $py = "python" }
& $py -m src.server
