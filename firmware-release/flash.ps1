# Flash a prebuilt PyroIgniter / PyroLink image over USB (Windows).
#   powershell -ExecutionPolicy Bypass -File flash.ps1 <image.bin> [COM3]
param([Parameter(Mandatory=$true)][string]$Image, [string]$Port)
$ErrorActionPreference = "Stop"

if (-not (Test-Path $Image)) { Write-Host "Image not found: $Image"; exit 1 }
$name = Split-Path $Image -Leaf
if ($name -like "*heltec_v3*") { $chip = "esp32s3" }
elseif ($name -like "*devkit*") { $chip = "esp32" }
else { Write-Host "Can't tell the board from the file name (expected heltec_v3 or devkit)."; exit 1 }

if (-not $Port) {
  $ports = [System.IO.Ports.SerialPort]::GetPortNames()
  if ($ports.Count -eq 0) { Write-Host "No COM port found. Plug the board in, or give the port: flash.ps1 $Image COM3"; exit 1 }
  $Port = $ports[-1]
}

$et = $null
foreach ($c in @("esptool", "esptool.py")) { if (Get-Command $c -ErrorAction SilentlyContinue) { $et = @($c); break } }
if (-not $et) {
  python -c "import esptool" 2>$null
  if ($LASTEXITCODE -eq 0) { $et = @("python", "-m", "esptool") }
  else { Write-Host "esptool not found. Install it with:  python -m pip install esptool"; exit 1 }
}
$exe = $et[0]; $pre = @(); if ($et.Count -gt 1) { $pre = $et[1..($et.Count-1)] }

Write-Host "Board: $chip   Port: $Port   Image: $name"
Write-Host "Erasing and flashing. Don't unplug the board."
& $exe @pre --chip $chip --port $Port --baud 921600 erase_flash
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $exe @pre --chip $chip --port $Port --baud 921600 write_flash 0x0 $Image
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "Done. The board restarts on its own (press RST if it doesn't)."
