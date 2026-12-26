# The hand on the screen for check/run.mjs on Windows: pictures, keys, and the notices.
param([string] $What, [string] $One, [string] $Two)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Windows.Forms, System.Drawing, UIAutomationClient, UIAutomationTypes
Add-Type -Namespace Sx -Name Hand -MemberDefinition @'
[DllImport("user32.dll")] public static extern void keybd_event(byte key, byte scan, uint flags, System.UIntPtr extra);
[DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint x, uint y, uint data, System.UIntPtr extra);
'@

function Save-Picture([string] $file) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
  $bmp = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  [System.Drawing.Graphics]::FromImage($bmp).CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size)
  $bmp.Save($file, [System.Drawing.Imaging.ImageFormat]::Png)
}
function Send-Keys([string] $keys) {
  if (-not (New-Object -ComObject WScript.Shell).AppActivate([int] $One)) { throw "The app's window did not come to the front" }
  Start-Sleep -Milliseconds 800
  [System.Windows.Forms.SendKeys]::SendWait($keys)
}

switch ($What) {
  "picture" { Save-Picture $One }
  # Windows itself looks up which app the address belongs to: the installer has written it down.
  "open" { Start-Process $One }
  "back" { Send-Keys "%{LEFT}" }
  "forward" { Send-Keys "%{RIGHT}" }
  "search" { Send-Keys "^%s" }
  "close" { if (-not (Get-Process -Id ([int] $One)).CloseMainWindow()) { throw "The app has no window to close" } }
  "notice" {
    # Win+N: the list of notices. A server keeps new ones there and shows no banner.
    foreach ($flag in 0, 2) { foreach ($key in 0x5B, 0x4E) { [Sx.Hand]::keybd_event($key, 0, $flag, [UIntPtr]::Zero) } }
    Start-Sleep -Seconds 3
    Save-Picture $Two
    $all = [System.Windows.Automation.AutomationElement]::RootElement.FindAll("Descendants", [System.Windows.Automation.Condition]::TrueCondition)
    $found = $all | Where-Object { $_.Current.Name -like "*$One*" -and -not $_.Current.BoundingRectangle.IsEmpty -and $_.Current.ClassName -notlike "Chrome*" } | Select-Object -First 1
    if (-not $found) { throw "The notice is not in the list" }
    $r = $found.Current.BoundingRectangle
    [System.Windows.Forms.Cursor]::Position = New-Object System.Drawing.Point ([int] ($r.X + $r.Width / 2)), ([int] ($r.Y + $r.Height / 2))
    Start-Sleep -Milliseconds 300
    foreach ($flag in 2, 4) { [Sx.Hand]::mouse_event($flag, 0, 0, 0, [UIntPtr]::Zero) }
  }
  default { throw "Unknown: $What" }
}
