# UI Automation check of a scalaui binary on Windows, as a screen reader sees it: runs `<exe> smoke <frames>` (the
# example's smoke test publishes a Button "OK" and an editable TextInput "Name" holding "hello"), then with the .NET
# UIAutomationClient reads the tree, invokes the button, reads/sets the field's value and selects a text range. The
# smoke test prints the window events it received; they must include the ones these actions cause.
#
#   powershell -File tools/uia_check.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe, [int]$Frames = 900)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$A = [System.Windows.Automation.AutomationElement]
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

$ok.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke()
Write-Host "uia: invoked OK"

$value = $field.GetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern)
if ($value.Current.Value -ne "hello") { Fail "value is '$($value.Current.Value)', not 'hello'" }
$text = $field.GetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern)
$doc = $text.DocumentRange
if ($doc.GetText(-1) -ne "hello") { Fail "text is '$($doc.GetText(-1))'" }
$r = $doc.Clone()
$moved = $r.MoveEndpointByUnit([System.Windows.Automation.Text.TextPatternRangeEndpoint]::End, [System.Windows.Automation.Text.TextUnit]::Character, -3)
if ($r.GetText(-1) -ne "he") { Fail "range text is '$($r.GetText(-1))' (moved $moved)" }
$r.Select()
Write-Host "uia: selected 'he'"
$value.SetValue("w$([char]0x00f6)rld")
Write-Host "uia: set value"

$p.WaitForExit()
$out = Get-Content -Encoding UTF8 $log
$out | ForEach-Object { Write-Host $_ }
if ($p.ExitCode -ne 0) { Fail "smoke exited with $($p.ExitCode)" }
foreach ($want in "AccessPress(0)", "AccessSetSelection(1,0,2)", "AccessSetText(1,w$([char]0x00f6)rld)") {
    if (-not ($out | Select-String -SimpleMatch -Quiet $want)) { Fail "missing event $want" }
}
Write-Host "uia: ok"
