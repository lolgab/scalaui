# Checks that a scalaui window follows the system theme on Windows: runs `<exe> smoke 600`, switches the apps' theme
# (HKCU ...\Themes\Personalize\AppsUseLightTheme) to the other value and back, broadcasting WM_SETTINGCHANGE
# "ImmersiveColorSet" each time as Settings does, and expects the smoke test's events to include ThemeChanged for both.
# The original value is restored.
#
#   powershell -File tools/win_theme_check.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe)
$ErrorActionPreference = "Stop"
Add-Type -Namespace Win -Name Broadcast -MemberDefinition @'
[DllImport("user32.dll", CharSet = CharSet.Unicode)]
public static extern IntPtr SendMessageTimeoutW(IntPtr h, uint m, IntPtr w, string l, uint flags, uint timeout, out IntPtr result);
'@
$key = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"
if (-not (Test-Path $key)) { New-Item -Path $key -Force | Out-Null }
$original = (Get-ItemProperty -Path $key -Name AppsUseLightTheme -ErrorAction SilentlyContinue).AppsUseLightTheme
if ($null -eq $original) { $original = 1 }
function SetTheme([int]$light) {
    Set-ItemProperty -Path $key -Name AppsUseLightTheme -Value $light -Type DWord
    $r = [IntPtr]::Zero
    [void][Win.Broadcast]::SendMessageTimeoutW([IntPtr]0xffff, 0x001A, [IntPtr]::Zero, "ImmersiveColorSet", 2, 2000, [ref]$r)
}

$log = "theme-smoke.txt"
$p = Start-Process -FilePath $Exe -ArgumentList "smoke", "600" -PassThru -NoNewWindow -RedirectStandardOutput $log
$null = $p.Handle
try {
    Start-Sleep -Seconds 3
    SetTheme (1 - $original)
    Start-Sleep -Seconds 2
    SetTheme $original
    Start-Sleep -Seconds 1
} finally {
    SetTheme $original
}
$p.WaitForExit()
$out = Get-Content $log
$out | Select-String "ThemeChanged|smoke: done" | ForEach-Object { Write-Host $_ }
$first = if ($original -eq 1) { "ThemeChanged(Dark)" } else { "ThemeChanged(Light)" }
$second = if ($original -eq 1) { "ThemeChanged(Light)" } else { "ThemeChanged(Dark)" }
foreach ($want in $first, $second) {
    if (-not ($out | Select-String -SimpleMatch -Quiet $want)) { Write-Host "theme: FAIL missing $want"; exit 1 }
}
if ($p.ExitCode -ne 0) { Write-Host "theme: FAIL smoke exited with $($p.ExitCode)"; exit 1 }
Write-Host "theme: ok"
exit 0
