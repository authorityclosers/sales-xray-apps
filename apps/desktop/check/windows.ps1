# The hand on the screen for check/run.mjs on Windows: pictures, keys, and the notices.
param([string] $What, [string] $One, [string] $Two)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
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
    # The first notice in the list on GitHub's machine (the picture just taken shows it). Whether the right chat opens is what counts.
    [System.Windows.Forms.Cursor]::Position = New-Object System.Drawing.Point ([System.Windows.Forms.Screen]::PrimaryScreen.Bounds.Width - 180), 262
    Start-Sleep -Milliseconds 300
    foreach ($flag in 2, 4) { [Sx.Hand]::mouse_event($flag, 0, 0, 0, [UIntPtr]::Zero) }
  }
  "icons" {
    $classes = "HKCU:\Software\Classes\AppUserModelId"
    $folder = Join-Path $env:TEMP "sx-icons"; New-Item -ItemType Directory -Force $folder | Out-Null
    foreach ($name in "named.png", "named.theme-light.png", "named.theme-dark.png", "named.contrast-standard.png", "named.altform-lightunplated.png") { Copy-Item (Join-Path $One "128x128.png") (Join-Path $folder $name) }
    $png = Join-Path $One "128x128.png"
    $ways = @(@("Way.Zero", $png, "0"), @("Way.White", $png, "FFFFFFFF"), @("Way.Named", (Join-Path $folder "named.png"), ""))
    [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
    [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
    foreach ($way in $ways) {
      $id = $way[0]
      New-Item "$classes\$id" -Force | Out-Null
      Set-ItemProperty "$classes\$id" DisplayName $id
      Set-ItemProperty "$classes\$id" IconUri $way[1]
      if ($way[2]) { Set-ItemProperty "$classes\$id" IconBackgroundColor $way[2] }
      $xml = New-Object Windows.Data.Xml.Dom.XmlDocument
      $xml.LoadXml("<toast><visual><binding template='ToastGeneric'><text>$id</text></binding></visual></toast>")
      [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier($id).Show((New-Object Windows.UI.Notifications.ToastNotification $xml))
      Start-Sleep -Seconds 1
    }
    foreach ($flag in 0, 2) { foreach ($key in 0x5B, 0x4E) { [Sx.Hand]::keybd_event($key, 0, $flag, [UIntPtr]::Zero) } }
    Start-Sleep -Seconds 3
    Save-Picture $Two
  }
  default { throw "Unknown: $What" }
}
