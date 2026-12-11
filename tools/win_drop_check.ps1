# Checks that a file dragged onto a scalaui window on Windows arrives as Event.FilesDropped: runs `<exe> smoke 900`, opens
# a WinForms drag source in a second process (an OLE DoDragDrop of C:\Windows\win.ini on mouse down) and drags with the
# mouse from it onto the smoke window. For a CI runner (it moves the real mouse).
#
#   powershell -File tools/win_drop_check.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$A = [System.Windows.Automation.AutomationElement]
Add-Type -Namespace Win -Name Mouse -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
[DllImport("user32.dll")] public static extern void mouse_event(uint flags, int dx, int dy, uint data, UIntPtr extra);
[DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h, IntPtr after, int x, int y, int cx, int cy, uint flags);
'@
function FindWindowNamed([string]$name) {
    for ($i = 0; $i -lt 60; $i++) {
        $w = $A::RootElement.FindFirst([System.Windows.Automation.TreeScope]::Children,
            (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, $name)))
        if ($w) { return $w }
        Start-Sleep -Milliseconds 250
    }
    return $null
}

$source = @'
Add-Type -AssemblyName System.Windows.Forms
$f = New-Object System.Windows.Forms.Form
$f.Text = "drag source"
$f.StartPosition = "Manual"
$f.Location = New-Object System.Drawing.Point(700, 100)
$f.Size = New-Object System.Drawing.Size(240, 240)
$f.TopMost = $true
$f.Add_MouseDown({
    $files = New-Object System.Collections.Specialized.StringCollection
    [void]$files.Add("C:\Windows\win.ini")
    $data = New-Object System.Windows.Forms.DataObject
    $data.SetFileDropList($files)
    $r = $f.DoDragDrop($data, [System.Windows.Forms.DragDropEffects]::Copy)
    Set-Content -Path (Join-Path $env:TEMP "drag-result.txt") -Value "DoDragDrop returned $r"
})
[System.Windows.Forms.Application]::Run($f)
'@
Remove-Item (Join-Path $env:TEMP "drag-result.txt") -ErrorAction SilentlyContinue
$script = Join-Path $env:TEMP "drag-source.ps1"
Set-Content -Path $script -Value $source

$log = "drop-smoke.txt"
$p = Start-Process -FilePath $Exe -ArgumentList "smoke", "900" -PassThru -NoNewWindow -RedirectStandardOutput $log
$null = $p.Handle
$target = FindWindowNamed "scalaui smoke"
$src = Start-Process powershell -ArgumentList "-NoProfile", "-STA", "-File", $script -PassThru -WindowStyle Hidden
$from = FindWindowNamed "drag source"
if (-not $target -or -not $from) { Write-Host "drop: FAIL windows not found (target $([bool]$target), source $([bool]$from))"; $p.Kill(); $src.Kill(); exit 1 }
# nothing may cover the drop point (consoles of this job do otherwise): the target goes on top
[void][Win.Mouse]::SetWindowPos([IntPtr]$target.Current.NativeWindowHandle, [IntPtr](-1), 0, 0, 0, 0, 3) # HWND_TOPMOST, NOMOVE|NOSIZE
Start-Sleep -Milliseconds 300
$t = $target.Current.BoundingRectangle; $s = $from.Current.BoundingRectangle
$sx = [int]($s.Left + $s.Width / 2); $sy = [int]($s.Top + $s.Height / 2)
$tx = [int]($t.Left + $t.Width / 2); $ty = [int]($t.Top + $t.Height / 2)
Write-Host "drop: dragging from ($sx,$sy) to ($tx,$ty)"
[void][Win.Mouse]::SetCursorPos($sx, $sy); Start-Sleep -Milliseconds 300
[Win.Mouse]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero) # LEFTDOWN: the source starts DoDragDrop
Start-Sleep -Milliseconds 500
for ($k = 1; $k -le 20; $k++) {
    [void][Win.Mouse]::SetCursorPos([int]($sx + ($tx - $sx) * $k / 20), [int]($sy + ($ty - $sy) * $k / 20))
    [Win.Mouse]::mouse_event(0x0001, 0, 0, 0, [UIntPtr]::Zero) # MOVE (OLE's drag loop tracks mouse input)
    Start-Sleep -Milliseconds 50
}
Start-Sleep -Milliseconds 300
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$r = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
$bmp = New-Object System.Drawing.Bitmap $r.Width, $r.Height
[System.Drawing.Graphics]::FromImage($bmp).CopyFromScreen($r.Location, [System.Drawing.Point]::Empty, $r.Size)
$bmp.Save("shot-drop.png")
[Win.Mouse]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero) # LEFTUP: drop
Start-Sleep -Milliseconds 500
$src.Kill()
$p.WaitForExit()
$out = Get-Content $log
$result = Join-Path $env:TEMP "drag-result.txt"
Write-Host "drop: source: $(if (Test-Path $result) { Get-Content $result } else { 'no drag started' })"
$out | Select-String "smoke:   |smoke: done" | ForEach-Object { Write-Host "drop: $_" }
if (-not ($out | Select-String -Quiet "FilesDropped\(.*win\.ini")) { Write-Host "drop: FAIL no FilesDropped with win.ini"; exit 1 }
Write-Host "drop: ok"
exit 0
