# Runs `<exe> smoke` once per GPU backend on Windows and checks that each one draws: while the smoke test runs, the
# screen is captured (shot-<backend>.png) and the window (found through UI Automation) must show the smoke test's
# rounded rectangle, color (70, 90, 200). The first run uses the default backend, which must not be the software
# renderer (CI runners have no GPU, so Direct3D runs on WARP). Backends that are unavailable (Vulkan without a driver)
# fall back to software and are only reported.
#
#   powershell -File tools/win_backends.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms, System.Drawing
$A = [System.Windows.Automation.AutomationElement]
$env:SCALAUI_DEBUG = "1"
$failed = $false

foreach ($b in "default", "d3d12", "d3d11", "vulkan") {
    if ($b -eq "default") { Remove-Item Env:SCALAUI_BACKEND -ErrorAction SilentlyContinue } else { $env:SCALAUI_BACKEND = $b }
    $log = "smoke-$b.txt"
    $p = Start-Process -FilePath $Exe -ArgumentList "smoke", "300" -PassThru -NoNewWindow -RedirectStandardOutput $log
    $null = $p.Handle # (Windows PowerShell reports no ExitCode unless the handle was taken while running)
    $win = $null
    for ($i = 0; $i -lt 40 -and -not $win; $i++) {
        Start-Sleep -Milliseconds 250
        $win = $A::RootElement.FindFirst([System.Windows.Automation.TreeScope]::Children,
            (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, "scalaui smoke")))
    }
    Start-Sleep -Seconds 1
    $s = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
    $bmp = New-Object System.Drawing.Bitmap $s.Width, $s.Height
    [System.Drawing.Graphics]::FromImage($bmp).CopyFromScreen($s.Location, [System.Drawing.Point]::Empty, $s.Size)
    $bmp.Save("shot-$b.png")
    $drawn = $false
    if ($win) {
        $r = $win.Current.BoundingRectangle
        for ($y = [int]$r.Top; $y -lt [int]$r.Bottom -and -not $drawn; $y += 3) {
            for ($x = [int]$r.Left; $x -lt [int]$r.Right; $x += 3) {
                if ($x -lt 0 -or $y -lt 0 -or $x -ge $s.Width -or $y -ge $s.Height) { continue }
                $c = $bmp.GetPixel($x, $y)
                if ([math]::Abs($c.R - 70) -le 6 -and [math]::Abs($c.G - 90) -le 6 -and [math]::Abs($c.B - 200) -le 6) { $drawn = $true; break }
            }
        }
    }
    $p.WaitForExit()
    $out = Get-Content $log
    $out | ForEach-Object { Write-Host $_ }
    $gpu = ($out | Select-String "smoke: gpu (\w+)" | ForEach-Object { $_.Matches[0].Groups[1].Value }) | Select-Object -First 1
    Write-Host "backends: $b -> $gpu, exit $($p.ExitCode), window $([bool]$win), drawn $drawn"
    if ($p.ExitCode -ne 0) { Write-Host "backends: FAIL $b exited with $($p.ExitCode)"; $failed = $true; continue }
    if ($b -eq "default" -and $gpu -eq "SoftwareBackend") { Write-Host "backends: FAIL the default backend is the software renderer"; $failed = $true }
    $want = @{ default = ""; d3d12 = "D3D12Backend"; d3d11 = "D3D11Backend"; vulkan = "" }[$b]
    if ($want -and $gpu -ne $want) { Write-Host "backends: FAIL $b not used"; $failed = $true }
    if (-not $drawn) { Write-Host "backends: FAIL $b ($gpu) did not draw the frame"; $failed = $true }
}
if ($failed) { exit 1 }
Write-Host "backends: ok"
exit 0
