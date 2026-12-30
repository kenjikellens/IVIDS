param([string]$Mode='live')
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Drawing
Add-Type -TypeDefinition @"
using System; using System.Runtime.InteropServices;
public class FixtureWindow {
[StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left,Top,Right,Bottom; }
[DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h,out RECT r);
[DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h,IntPtr dc,uint flags);
[DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h,uint msg,IntPtr w,IntPtr l);
[DllImport("user32.dll")] public static extern uint MapVirtualKey(uint code,uint map);
}
"@
$root=(Get-Location).Path;$fixture=(Resolve-Path 'scratch/live-release-069').Path;$profile=Join-Path $fixture 'native-profile';if(Test-Path $profile){throw 'Existing synthetic profile'}; New-Item -ItemType Directory -Path $profile | Out-Null
$env:IVIDS_GUIDE_SESSION=[guid]::NewGuid().ToString();$env:IVIDS_DATA_ROOT=$profile;$env:IVIDS_GUIDE_BOUNDS='80,80,1280,720';$env:APPDATA=$profile; $env:JAVA_TOOL_OPTIONS='-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 -Dhttp.nonProxyHosts=127.0.0.1|localhost'
$binary=(Resolve-Path 'build/release-candidate-v0.6.9/win-unpacked/resources/native-live/IVIDS.exe').Path;$guide=Join-Path $fixture 'guide.json';$proc=Start-Process -FilePath $binary -ArgumentList @('--live', ('"'+$guide+'"')) -PassThru -WindowStyle Normal; $proc.Id | Set-Content (Join-Path $fixture 'native-pid.txt')
function Capture($name){$proc.Refresh();$h=$proc.MainWindowHandle;if($h -eq 0){throw 'No window'};$r=New-Object FixtureWindow+RECT;[void][FixtureWindow]::GetWindowRect($h,[ref]$r);$b=New-Object Drawing.Bitmap ($r.Right-$r.Left),($r.Bottom-$r.Top);$g=[Drawing.Graphics]::FromImage($b);$dc=$g.GetHdc();try{if(-not [FixtureWindow]::PrintWindow($h,$dc,2)){throw 'PrintWindow failed'}}finally{$g.ReleaseHdc($dc);$g.Dispose()};$b.Save((Join-Path $fixture ($name+'.png')),[Drawing.Imaging.ImageFormat]::Png);$b.Dispose()}
function Key([int]$key){$scan=[FixtureWindow]::MapVirtualKey($key,0);$down=[IntPtr](1 -bor ($scan -shl 16));$up=[IntPtr]([long](1 -bor ($scan -shl 16) -bor 0xc0000000L));[void][FixtureWindow]::PostMessage($proc.MainWindowHandle,0x100,[IntPtr]$key,$down);Start-Sleep -Milliseconds 35;[void][FixtureWindow]::PostMessage($proc.MainWindowHandle,0x101,[IntPtr]$key,$up)}
try { $deadline=(Get-Date).AddSeconds(30); do{Start-Sleep -Milliseconds 300;$proc.Refresh(); if($proc.MainWindowHandle -eq 0){$child=@(Get-CimInstance Win32_Process -Filter ('ParentProcessId='+$proc.Id) | Where-Object ExecutablePath -eq $binary); if($child.Count -eq 1){$candidate=Get-Process -Id $child[0].ProcessId -ErrorAction SilentlyContinue; if($candidate.MainWindowHandle -ne 0){$proc=$candidate}}}} until($proc.HasExited -or $proc.MainWindowHandle -ne 0 -or (Get-Date) -gt $deadline); if($proc.HasExited -or $proc.MainWindowHandle -eq 0){throw 'Fixture app did not mount'}; Start-Sleep 2; Capture 'native-guide'; Key 13; Start-Sleep -Milliseconds 1200; Capture 'native-live-hud'; Key 13;Start-Sleep -Milliseconds 350; Capture 'native-live-options';Key 27;Start-Sleep -Milliseconds 350; Key 40;Key 40;Key 40;Start-Sleep -Milliseconds 600; Capture 'native-live-zap';Key 27;Start-Sleep -Milliseconds 700;Capture 'native-guide-back'; } finally { if(-not $proc.HasExited){[void]$proc.CloseMainWindow();if(-not $proc.WaitForExit(5000)){Stop-Process -Id $proc.Id}} }