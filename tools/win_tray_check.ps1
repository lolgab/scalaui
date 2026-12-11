# Checks a scalaui tray icon on Windows: runs `<exe> smoke 900` (it adds a tray icon "scalaui smoke" whose menu has
# "Tray item", id 9), finds the icon in the taskbar's notification area through UI Automation (opening the hidden-icons
# overflow if needed), invokes it as a click, and chooses the item from the menu that opens by its access key. The
# smoke test must report MenuAction(9).
#
#   powershell -File tools/win_tray_check.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$A = [System.Windows.Automation.AutomationElement]
$Scope = [System.Windows.Automation.TreeScope]
$True_ = [System.Windows.Automation.Condition]::TrueCondition
Add-Type -Namespace Win -Name Tray -MemberDefinition '[DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);'
function Describe($e) { "{0} '{1}' id '{2}' class '{3}'" -f $e.Current.ControlType.ProgrammaticName, $e.Current.Name, $e.Current.AutomationId, $e.Current.ClassName }
# the notification-area button (not the taskbar button of the window, "scalaui smoke - 1 running window")
function FindIcon($root) { $root.FindAll($Scope::Descendants, $True_) | Where-Object { $_.Current.Name -eq "scalaui smoke" -and $_.Current.AutomationId -ne "" -and $_.Current.ClassName -like "SystemTray*" } | Select-Object -First 1 }

$log = "tray-smoke.txt"
$p = Start-Process -FilePath $Exe -ArgumentList "smoke", "900" -PassThru -NoNewWindow -RedirectStandardOutput $log
$null = $p.Handle
$win = $null
for ($i = 0; $i -lt 60 -and -not $win; $i++) {
    Start-Sleep -Milliseconds 250
    $win = $A::RootElement.FindFirst($Scope::Children, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, "scalaui smoke")))
}
if (-not $win) { Write-Host "tray: FAIL window not found"; $p.Kill(); exit 1 }
Start-Sleep -Seconds 1

$taskbar = $A::RootElement.FindFirst($Scope::Children, (New-Object System.Windows.Automation.PropertyCondition($A::ClassNameProperty, "Shell_TrayWnd")))
$icon = if ($taskbar) { FindIcon $taskbar } else { $null }
if (-not $icon -and $taskbar) {
    # new icons start hidden: open the overflow ("Show hidden icons") and look there
    $chevron = $taskbar.FindAll($Scope::Descendants, $True_) | Where-Object { $_.Current.Name -like "*hidden icons*" -or $_.Current.AutomationId -like "*Chevron*" } | Select-Object -First 1
    if ($chevron) {
        Write-Host "tray: opening $(Describe $chevron)"
        try { $chevron.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke() }
        catch { $chevron.GetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern).Toggle() }
        Start-Sleep -Seconds 1
        foreach ($top in $A::RootElement.FindAll($Scope::Children, $True_)) { if (-not $icon) { $icon = FindIcon $top } }
    }
}
if (-not $icon) {
    Write-Host "tray: FAIL icon 'scalaui smoke' not found; the notification area holds:"
    if ($taskbar) { $taskbar.FindAll($Scope::Descendants, $True_) | ForEach-Object { Write-Host "tray:   $(Describe $_)" } }
    $p.Kill(); exit 1
}
Write-Host "tray: found $(Describe $icon)"
try { $icon.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke() }
catch { Write-Host "tray: FAIL the icon cannot be invoked: $($_.Exception.Message)"; $p.Kill(); exit 1 }
Start-Sleep -Milliseconds 800
$hwnd = [IntPtr]$win.Current.NativeWindowHandle
[void][Win.Tray]::PostMessageW($hwnd, 0x0100, [IntPtr]0x54, [IntPtr]0)               # WM_KEYDOWN 'T': the item's access key
[void][Win.Tray]::PostMessageW($hwnd, 0x0102, [IntPtr][int][char]'t', [IntPtr]0)     # WM_CHAR
$p.WaitForExit()
$out = Get-Content $log
$out | Select-String "MenuAction|smoke: done" | ForEach-Object { Write-Host "tray: $_" }
if (-not ($out | Select-String -SimpleMatch -Quiet "MenuAction(9)")) { Write-Host "tray: FAIL no MenuAction(9)"; exit 1 }
Write-Host "tray: ok"
exit 0
