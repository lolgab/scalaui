# Checks input-method typing in a scalaui window on Windows with the Microsoft Japanese IME: installs Japanese typing
# (Install-Language, else the Language.Basic capability), runs `<exe> smoke 1500`, switches its window to the Japanese
# keyboard layout, opens the IME in hiragana mode, types "nihon", Space (convert) and Enter (commit) as real key presses.
# The smoke test must report a Composition with kana and a TextInput with Japanese text. For a CI runner (it types on
# the real keyboard and installs a language).
#
#   powershell -File tools/win_ime_check.ps1 .\scalaui-demo.com
param([Parameter(Mandatory = $true)][string]$Exe)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$A = [System.Windows.Automation.AutomationElement]
Add-Type -Namespace Win -Name Ime -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);
[DllImport("user32.dll")] public static extern IntPtr SendMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);
[DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern IntPtr LoadKeyboardLayoutW(string id, uint flags);
[DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
[DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
[DllImport("imm32.dll")] public static extern IntPtr ImmGetDefaultIMEWnd(IntPtr h);
'@

# Japanese typing
$hkl = [Win.Ime]::LoadKeyboardLayoutW("00000411", 0)
if ($hkl -eq [IntPtr]::Zero -or ($hkl.ToInt64() -band 0xffff) -ne 0x0411) {
    Write-Host "ime: installing Japanese"
    try { Install-Language ja-JP -ErrorAction Stop | Out-Null }
    catch {
        Write-Host "ime: Install-Language: $($_.Exception.Message); trying the capability"
        Add-WindowsCapability -Online -Name "Language.Basic~~~ja-JP~0.0.1.0" | Out-Null
    }
}
$list = Get-WinUserLanguageList
if (-not ($list | Where-Object { $_.LanguageTag -eq "ja" -or $_.LanguageTag -eq "ja-JP" })) { $list.Add("ja-JP"); Set-WinUserLanguageList $list -Force }
$hkl = [Win.Ime]::LoadKeyboardLayoutW("00000411", 1) # KLF_ACTIVATE
Write-Host ("ime: Japanese layout 0x{0:x}" -f $hkl.ToInt64())

$log = "ime-smoke.txt"
$p = Start-Process -FilePath $Exe -ArgumentList "smoke", "1500" -PassThru -NoNewWindow -RedirectStandardOutput $log
$null = $p.Handle
$win = $null
for ($i = 0; $i -lt 60 -and -not $win; $i++) {
    Start-Sleep -Milliseconds 250
    $win = $A::RootElement.FindFirst([System.Windows.Automation.TreeScope]::Children,
        (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, "scalaui smoke")))
}
if (-not $win) { Write-Host "ime: FAIL window not found"; $p.Kill(); exit 1 }
$hwnd = [IntPtr]$win.Current.NativeWindowHandle
# the keyboard must go to the smoke window: a key event first lets this process bring it forward
[Win.Ime]::keybd_event(0x12, 0, 0, [UIntPtr]::Zero); [Win.Ime]::keybd_event(0x12, 0, 2, [UIntPtr]::Zero)
[void][Win.Ime]::SetForegroundWindow($hwnd)
Start-Sleep -Milliseconds 500
[void][Win.Ime]::PostMessageW($hwnd, 0x0050, [IntPtr]0, $hkl)  # WM_INPUTLANGCHANGEREQUEST: Japanese for this window
Start-Sleep -Seconds 1
$imeWnd = [Win.Ime]::ImmGetDefaultIMEWnd($hwnd)
[void][Win.Ime]::SendMessageW($imeWnd, 0x0283, [IntPtr]0x0006, [IntPtr]1)    # WM_IME_CONTROL IMC_SETOPENSTATUS: on
[void][Win.Ime]::SendMessageW($imeWnd, 0x0283, [IntPtr]0x0002, [IntPtr]0x09) # IMC_SETCONVERSIONMODE: native (hiragana) + full shape
Start-Sleep -Milliseconds 500
function Key([byte]$vk) { [Win.Ime]::keybd_event($vk, 0, 0, [UIntPtr]::Zero); [Win.Ime]::keybd_event($vk, 0, 2, [UIntPtr]::Zero); Start-Sleep -Milliseconds 150 }
foreach ($c in "NIHON".ToCharArray()) { Key ([byte][char]$c) }
Start-Sleep -Milliseconds 500
Key 0x20 # Space: convert
Start-Sleep -Milliseconds 500
Key 0x0D # Enter: commit
Start-Sleep -Seconds 1
$p.WaitForExit()
$out = Get-Content -Encoding UTF8 $log
$out | Select-String "Composition|TextInput|KeyDown\(Other|smoke: done" | Select-Object -First 20 | ForEach-Object { Write-Host "ime: $_" }
# kana and kanji ranges, built from code points (this file stays ASCII: Windows PowerShell reads it as ANSI)
$cjk = "[" + [char]0x3040 + "-" + [char]0x30ff + [char]0x4e00 + "-" + [char]0x9fff + "]"
$kana = $out | Select-String ("Composition\(" + $cjk)
$committed = $out | Select-String ("TextInput\(.*" + $cjk)
if (-not $kana) { Write-Host "ime: FAIL no composition with kana"; exit 1 }
if (-not $committed) { Write-Host "ime: FAIL no committed Japanese text"; exit 1 }
Write-Host "ime: ok"
exit 0
