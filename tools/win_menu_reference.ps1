# Diagnostic: what UI Automation shows for a plain Win32 menu on this machine, as a reference for scalaui's windows. A
# WinForms form with a classic MainMenu (a real HMENU) runs in a second process; its menu bar is listed, File is opened
# with WM_SYSCOMMAND(SC_KEYMENU, 'f') and the focused element and menu items are printed.
#
#   powershell -File tools/win_menu_reference.ps1
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$A = [System.Windows.Automation.AutomationElement]
# the Win32 proxies (title bar, menus, standard controls) of the .NET Framework client: loaded explicitly, as they are not
# always registered on their own
try {
    [System.Windows.Automation.ClientSettings]::RegisterClientSideProviderAssembly(
        (New-Object System.Reflection.AssemblyName "UIAutomationClientsideProviders, Version=4.0.0.0, Culture=neutral, PublicKeyToken=31bf3856ad364e35"))
} catch { Write-Host "uia: client-side providers not registered: $($_.Exception.Message)" }
$Scope = [System.Windows.Automation.TreeScope]
Add-Type -Namespace Win -Name User -MemberDefinition '[DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);'
function Describe($e) { if ($e) { "{0} '{1}' class '{2}'" -f $e.Current.ControlType.ProgrammaticName, $e.Current.Name, $e.Current.ClassName } else { "none" } }

$form = @'
Add-Type -AssemblyName System.Windows.Forms
$f = New-Object System.Windows.Forms.Form
$f.Text = "menu reference"
$m = New-Object System.Windows.Forms.MainMenu
$file = $m.MenuItems.Add("&File")
[void]$file.MenuItems.Add("&Open")
[void]$file.MenuItems.Add("&Recent")
$f.Menu = $m
[System.Windows.Forms.Application]::Run($f)
'@
$script = Join-Path $env:TEMP "menu-reference-form.ps1"
Set-Content -Path $script -Value $form
$p = Start-Process powershell -ArgumentList "-NoProfile", "-File", $script -PassThru
$win = $null
for ($i = 0; $i -lt 60 -and -not $win; $i++) {
    Start-Sleep -Milliseconds 250
    $win = $A::RootElement.FindFirst($Scope::Children, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, "menu reference")))
}
if (-not $win) { Write-Host "reference: window not found"; exit 0 }
foreach ($e in $win.FindAll($Scope::Descendants, [System.Windows.Automation.Condition]::TrueCondition)) { Write-Host "reference: descendant $(Describe $e)" }
[void][Win.User]::PostMessageW([IntPtr]$win.Current.NativeWindowHandle, 0x0112, [IntPtr]0xF100, [IntPtr][int][char]'f')
Start-Sleep -Seconds 1
Write-Host "reference: focused while the menu is open: $(Describe ([System.Windows.Automation.AutomationElement]::FocusedElement))"
foreach ($top in $A::RootElement.FindAll($Scope::Children, [System.Windows.Automation.Condition]::TrueCondition)) {
    Write-Host "reference: top-level $(Describe $top)"
    foreach ($item in $top.FindAll($Scope::Descendants, (New-Object System.Windows.Automation.PropertyCondition($A::ControlTypeProperty, [System.Windows.Automation.ControlType]::MenuItem)))) {
        Write-Host "reference:   menu item $(Describe $item)"
    }
}
$p.Kill()
