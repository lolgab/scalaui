# UI Automation check of a scalaui binary on Windows, as a screen reader sees it: runs `<exe> smoke <frames>` (the
# example's smoke test publishes a Button "OK", an editable TextInput "Name" holding "hello wide world", a CheckBox
# "Agree" and a Slider "Volume" at 0.35, and a File menu), then with the .NET UIAutomationClient reads the tree, invokes
# the button, walks the field's text by character, word and line, finds text, selects a range, sets the value, toggles
# the checkbox, reads the slider and chooses File > Open. The smoke test prints the window events it received; they must
# include the ones these actions cause.
#
#   powershell -File tools/uia_check.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe, [int]$Frames = 900)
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

function Named($parent, [string]$name) {
    $parent.FindFirst($Scope::Descendants, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, $name)))
}
function Fail([string]$why) { Write-Host "uia: FAIL $why"; if ($p -and -not $p.HasExited) { $p.Kill() }; exit 1 }

$log = "uia-smoke.txt"
$p = Start-Process -FilePath $Exe -ArgumentList "smoke", "$Frames" -PassThru -NoNewWindow -RedirectStandardOutput $log
$null = $p.Handle # (Windows PowerShell reports no ExitCode unless the handle was taken while running)
$win = $null
for ($i = 0; $i -lt 60 -and -not $win; $i++) {
    Start-Sleep -Milliseconds 250
    $win = $A::RootElement.FindFirst($Scope::Children, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, "scalaui smoke")))
}
if (-not $win) { Fail "window not found" }
Start-Sleep -Milliseconds 500 # the tree is published after the window appears

foreach ($e in $win.FindAll($Scope::Descendants, [System.Windows.Automation.Condition]::TrueCondition)) {
    Write-Host ("uia: {0} '{1}' {2}" -f $e.Current.ControlType.ProgrammaticName, $e.Current.Name, $e.Current.BoundingRectangle)
}
$ok = Named $win "OK"
if (-not $ok) { Fail "no element 'OK'" }
if ($ok.Current.ControlType -ne [System.Windows.Automation.ControlType]::Button) { Fail "'OK' is not a button" }
$field = Named $win "Name"
if (-not $field) { Fail "no element 'Name'" }
if ($field.Current.ControlType -ne [System.Windows.Automation.ControlType]::Edit) { Fail "'Name' is not an edit" }

$T = [System.Windows.Automation.Text.TextUnit]
$End = [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End

$ok.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke()
Write-Host "uia: invoked OK"

$full = "hello wide world"
$value = $field.GetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern)
if ($value.Current.Value -ne $full) { Fail "value is '$($value.Current.Value)', not '$full'" }
$text = $field.GetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern)
$doc = $text.DocumentRange
if ($doc.GetText(-1) -ne $full) { Fail "text is '$($doc.GetText(-1))'" }
$r = $doc.Clone()
$moved = $r.MoveEndpointByUnit($End, $T::Character, -14)
if ($r.GetText(-1) -ne "he") { Fail "range text is '$($r.GetText(-1))' (moved $moved)" }
$w = $r.Clone(); $w.ExpandToEnclosingUnit($T::Word)
if ($w.GetText(-1).TrimEnd() -ne "hello") { Fail "word around 'he' is '$($w.GetText(-1))'" }
$l = $r.Clone(); $l.ExpandToEnclosingUnit($T::Line)
if ($l.GetText(-1) -ne $full) { Fail "line is '$($l.GetText(-1))'" }
$m = $doc.Clone(); $n = $m.Move($T::Word, 1)
if ($n -ne 1 -or $m.GetText(-1).TrimEnd() -ne "wide") { Fail "next word is '$($m.GetText(-1))' (moved $n)" }
$found = $doc.FindText("WORLD", $false, $true)
if (-not $found -or $found.GetText(-1) -ne "world") { Fail "FindText ignoring case" }
if ($doc.FindText("WORLD", $false, $false)) { Fail "FindText matched with the wrong case" }
Write-Host "uia: text units, Move, FindText ok"
$r.Select()
Write-Host "uia: selected 'he'"
$value.SetValue("w$([char]0x00f6)rld")
Write-Host "uia: set value"

$check = Named $win "Agree"
if (-not $check -or $check.Current.ControlType -ne [System.Windows.Automation.ControlType]::CheckBox) { Fail "no checkbox 'Agree'" }
$toggle = $check.GetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern)
if ($toggle.Current.ToggleState -ne [System.Windows.Automation.ToggleState]::Off) { Fail "checkbox state is $($toggle.Current.ToggleState)" }
$toggle.Toggle()
Write-Host "uia: toggled 'Agree'"
$slider = Named $win "Volume"
if (-not $slider -or $slider.Current.ControlType -ne [System.Windows.Automation.ControlType]::Slider) { Fail "no slider 'Volume'" }
$range = $slider.GetCurrentPattern([System.Windows.Automation.RangeValuePattern]::Pattern)
if ([math]::Abs($range.Current.Value - 0.35) -gt 1e-6 -or $range.Current.Maximum -ne 1) { Fail "slider value $($range.Current.Value) of $($range.Current.Maximum)" }
Write-Host "uia: slider 0.35 of 1"

# the native menu bar the way a keyboard user reaches it: Alt+F becomes WM_SYSCOMMAND(SC_KEYMENU, 'f'), which opens the
# menu whose access key is F. It is posted to the window directly (a CI runner's console keeps the keyboard focus). Then
# Open is chosen in the popup (MenuAction 7), through UI Automation when the popup shows up in its tree, else by its
# access key.
Add-Type -Namespace Win -Name User -MemberDefinition '[DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);'
$hwnd = [IntPtr]$win.Current.NativeWindowHandle
[void][Win.User]::PostMessageW($hwnd, 0x0112, [IntPtr]0xF100, [IntPtr][int][char]'f')
$open = $null
$menuType = New-Object System.Windows.Automation.PropertyCondition($A::ControlTypeProperty, [System.Windows.Automation.ControlType]::Menu)
$itemType = New-Object System.Windows.Automation.PropertyCondition($A::ControlTypeProperty, [System.Windows.Automation.ControlType]::MenuItem)
for ($i = 0; $i -lt 25 -and -not $open; $i++) {
    Start-Sleep -Milliseconds 200
    # the open popup is a top-level window of its own (class #32768)
    foreach ($menu in $A::RootElement.FindAll($Scope::Children, $menuType)) {
        $open = $menu.FindAll($Scope::Descendants, $itemType) | Where-Object { $_.Current.Name -like "Open*" } | Select-Object -First 1
        if ($open) { break }
    }
}
# what a screen reader sees while the menu is open: the focused element (Narrator follows focus), the desktop's windows
# and the raw children of ours
function Describe($e) { if ($e) { "{0} '{1}' class '{2}'" -f $e.Current.ControlType.ProgrammaticName, $e.Current.Name, $e.Current.ClassName } else { "none" } }
Write-Host "uia: focused while the menu is open: $(Describe ([System.Windows.Automation.AutomationElement]::FocusedElement))"
foreach ($top in $A::RootElement.FindAll($Scope::Children, [System.Windows.Automation.Condition]::TrueCondition)) { Write-Host "uia: top-level $(Describe $top)" }
$raw = [System.Windows.Automation.TreeWalker]::RawViewWalker
for ($c = $raw.GetFirstChild($win); $c; $c = $raw.GetNextSibling($c)) { Write-Host "uia: raw child $(Describe $c)" }
if ($open) {
    $open.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke()
} else {
    # the popup is not in the UI Automation tree here: choose the item by its access key instead
    Write-Host "uia: the open menu is not visible to UI Automation; typing Open's access key"
    [void][Win.User]::PostMessageW($hwnd, 0x0100, [IntPtr]0x4F, [IntPtr]0)  # WM_KEYDOWN 'O'
    [void][Win.User]::PostMessageW($hwnd, 0x0102, [IntPtr][int][char]'o', [IntPtr]0)  # WM_CHAR
}
Write-Host "uia: chose File > Open"

$p.WaitForExit()
$out = Get-Content -Encoding UTF8 $log
$out | ForEach-Object { Write-Host $_ }
if ($p.ExitCode -ne 0) { Fail "smoke exited with $($p.ExitCode)" }
foreach ($want in "AccessPress(0)", "AccessSetSelection(1,0,2)", "AccessSetText(1,w$([char]0x00f6)rld)", "AccessPress(2)", "MenuAction(7)") {
    if (-not ($out | Select-String -SimpleMatch -Quiet $want)) { Fail "missing event $want" }
}
Write-Host "uia: ok"
