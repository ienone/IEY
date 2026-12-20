# Smoke-test the verified MSI payload without installing it.
param(
    [Parameter(Mandatory)][string]$Exe,
    [Parameter(Mandatory)][string]$Guest
)

$ErrorActionPreference = 'Stop'
# Process.MainWindowHandle can select an untitled helper window. Match the
# visible Flutter window belonging to our child process and only close that one.
Add-Type -Namespace IEY -Name Runner -MemberDefinition @'
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern IntPtr FindWindowEx(IntPtr parent, IntPtr after, string type, string title);
    [DllImport("user32.dll")]
    static extern uint GetWindowThreadProcessId(IntPtr window, out int pid);
    [DllImport("user32.dll")]
    static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern bool PostMessage(IntPtr window, uint message, IntPtr wParam, IntPtr lParam);

    public static bool CloseVisibleWindow(int pid) {
        var window = IntPtr.Zero;
        while ((window = FindWindowEx(IntPtr.Zero, window,
                     "FLUTTER_RUNNER_WIN32_WINDOW", "IEY")) != IntPtr.Zero) {
            GetWindowThreadProcessId(window, out int owner);
            if (owner == pid && IsWindowVisible(window)) {
                const uint WM_CLOSE = 0x0010;
                return PostMessage(window, WM_CLOSE, IntPtr.Zero, IntPtr.Zero);
            }
        }
        return false;
    }
'@

$start = [Diagnostics.ProcessStartInfo]::new($Exe)
$start.UseShellExecute = $false
$start.WorkingDirectory = Split-Path $Exe
$start.Environment['LOCALAPPDATA'] = $Guest
$app = [Diagnostics.Process]::Start($start)
try {
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    do {
        Start-Sleep -Milliseconds 200
        $app.Refresh()
        if ($app.HasExited) { throw "IEY exited early: $($app.ExitCode)" }
        # Runner shows the window when Flutter renders its first frame.
        if ([IEY.Runner]::CloseVisibleWindow($app.Id)) {
            if (!$app.WaitForExit(10000) -or $app.ExitCode) { throw 'IEY did not close normally' }
            Write-Host 'The extracted MSI rendered its first frame and closed normally'
            return
        }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw 'IEY did not show its window'
} finally {
    if (!$app.HasExited) { $app.Kill(); $app.WaitForExit() }
    $app.Dispose()
}
