<#
Item 117 取证用：把 Minecraft 窗口调成「MC 自己报告的 WxH」。

坑：本机 DPI 缩放 125%，SetWindowPos 设的是外层窗口物理像素，
而 MC 的 Window.getWidth()/getHeight() 是逻辑像素（= 客户区物理 / dpi * dpi… 实测 = 客户区 * 1.25），
所以直接 SetWindowPos(W,H) 得到的是 1262x914 这种怪数。这里按 DPI 反算客户区，再补边框。

用法：powershell -NoProfile -File tools/uiscale_window.ps1 -ScreenWidth 854 -ScreenHeight 480
输出：pid=... target=854x480 window=700x420 client=683x384 dpi=1.25 expect=854x480
#>
param(
    [int]$ScreenWidth = 854,
    [int]$ScreenHeight = 480
)
$ErrorActionPreference = 'Stop'
Add-Type -Namespace Win32 -Name U -MemberDefinition @'
[DllImport("user32.dll", SetLastError=true)]
public static extern bool SetWindowPos(System.IntPtr hWnd, System.IntPtr hWndInsertAfter, int X, int Y, int cx, int cy, uint uFlags);
[DllImport("user32.dll", SetLastError=true)]
public static extern bool GetWindowRect(System.IntPtr hWnd, out RECT lpRect);
[DllImport("user32.dll", SetLastError=true)]
public static extern bool GetClientRect(System.IntPtr hWnd, out RECT lpRect);
[DllImport("user32.dll", SetLastError=true)]
public static extern uint GetDpiForWindow(System.IntPtr hWnd);
[StructLayout(LayoutKind.Sequential)]
public struct RECT { public int Left; public int Top; public int Right; public int Bottom; }
'@
# 只认 Minecraft 客户端窗口：标题含 Minecraft 的 java 进程
$proc = Get-Process java -ErrorAction SilentlyContinue |
    Where-Object { $_.MainWindowHandle -ne 0 -and $_.MainWindowTitle -like '*Minecraft*' } |
    Select-Object -First 1
if ($null -eq $proc) {
    $proc = Get-Process java -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
}
if ($null -eq $proc) { 'no java window'; exit 1 }
$h = $proc.MainWindowHandle

$dpi = [Win32.U]::GetDpiForWindow($h) / 96.0
if ($dpi -le 0) { $dpi = 1.0 }

$wr = New-Object Win32.U+RECT
$cr = New-Object Win32.U+RECT
[void][Win32.U]::GetWindowRect($h, [ref]$wr)
[void][Win32.U]::GetClientRect($h, [ref]$cr)
$borderW = ($wr.Right - $wr.Left) - ($cr.Right - $cr.Left)
$borderH = ($wr.Bottom - $wr.Top) - ($cr.Bottom - $cr.Top)

# MC 报告值 = 客户区物理 * dpi ⇒ 客户区物理 = 目标 / dpi
$clientW = [int][math]::Round($ScreenWidth / $dpi)
$clientH = [int][math]::Round($ScreenHeight / $dpi)
$outerW = $clientW + $borderW
$outerH = $clientH + $borderH

# SWP_NOMOVE(0x2) | SWP_NOZORDER(0x4) | SWP_NOACTIVATE(0x10)
$ok = [Win32.U]::SetWindowPos($h, [IntPtr]::Zero, 0, 0, $outerW, $outerH, 0x16)
Start-Sleep -Milliseconds 900
[void][Win32.U]::GetWindowRect($h, [ref]$wr)
[void][Win32.U]::GetClientRect($h, [ref]$cr)
$nowW = $cr.Right - $cr.Left
$nowH = $cr.Bottom - $cr.Top
"pid=$($proc.Id) set=$ok target=${ScreenWidth}x${ScreenHeight} window=$($wr.Right - $wr.Left)x$($wr.Bottom - $wr.Top) client=${nowW}x${nowH} dpi=$dpi expect=$([int][math]::Round($nowW * $dpi))x$([int][math]::Round($nowH * $dpi))"
