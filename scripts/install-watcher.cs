using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

// Windows job objects for the install watcher (install-watcher.ps1): one root job the watcher lives in (kill on close,
// normal priority, memory and processor caps), one nested job per step, and a log of every process in a step that failed.
public static class JobHost {
    const uint KILL_ON_JOB_CLOSE = 0x2000, PRIORITY_CLASS = 0x20, JOB_MEMORY = 0x200, NORMAL = 0x20, BELOW_NORMAL = 0x4000;
    static long memory;
    [StructLayout(LayoutKind.Sequential)] struct BASIC { public long PerProcessTime, PerJobTime; public uint LimitFlags; public UIntPtr MinWs, MaxWs; public uint ActiveLimit; public UIntPtr Affinity; public uint PriorityClass, Scheduling; }
    [StructLayout(LayoutKind.Sequential)] struct IO { public ulong a, b, c, d, e, f; }
    [StructLayout(LayoutKind.Sequential)] struct EXTENDED { public BASIC Basic; public IO Io; public UIntPtr ProcessMemory, JobMemory, PeakProcessMemory, PeakJobMemory; }
    [StructLayout(LayoutKind.Sequential)] struct CPURATE { public uint Flags, Rate; }
    [StructLayout(LayoutKind.Sequential)] struct ACCOUNTING { public long User, Kernel, PeriodUser, PeriodKernel; public uint Faults, Total, Active, Terminated; }
    [StructLayout(LayoutKind.Sequential)] struct PORT { public IntPtr Key, Port; }
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct STARTUPINFO { public int cb; public string r, desktop, title; public int x, y, w, h, cx, cy, fill, flags; public short show, r2; public IntPtr r3, i, o, e; }
    [StructLayout(LayoutKind.Sequential)] struct PROCINFO { public IntPtr Process, Thread; public int Pid, Tid; }
    [StructLayout(LayoutKind.Sequential)] struct LASTINPUT { public uint size, time; }

    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr CreateJobObjectW(IntPtr sa, string name);
    [DllImport("kernel32", SetLastError = true)] static extern bool SetInformationJobObject(IntPtr job, int cls, ref EXTENDED info, int len);
    [DllImport("kernel32", SetLastError = true)] static extern bool SetInformationJobObject(IntPtr job, int cls, ref CPURATE info, int len);
    [DllImport("kernel32", SetLastError = true)] static extern bool SetInformationJobObject(IntPtr job, int cls, ref PORT info, int len);
    [DllImport("kernel32", SetLastError = true)] static extern bool QueryInformationJobObject(IntPtr job, int cls, ref ACCOUNTING info, int len, IntPtr ret);
    [DllImport("kernel32", SetLastError = true)] static extern bool QueryInformationJobObject(IntPtr job, int cls, ref EXTENDED info, int len, IntPtr ret);
    [DllImport("kernel32", SetLastError = true)] static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
    [DllImport("kernel32", SetLastError = true)] static extern bool TerminateJobObject(IntPtr job, uint code);
    [DllImport("kernel32", SetLastError = true)] static extern bool IsProcessInJob(IntPtr process, IntPtr job, out bool result);
    [DllImport("kernel32")] static extern IntPtr GetCurrentProcess();
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool CreateProcessW(string app, StringBuilder cmd, IntPtr pa, IntPtr ta, bool inherit, uint flags, IntPtr env, string cwd, ref STARTUPINFO si, out PROCINFO pi);
    [DllImport("kernel32", SetLastError = true)] static extern uint ResumeThread(IntPtr thread);
    [DllImport("kernel32", SetLastError = true)] static extern bool CloseHandle(IntPtr h);
    [DllImport("kernel32", SetLastError = true)] static extern bool TerminateProcess(IntPtr p, uint code);
    [DllImport("kernel32", SetLastError = true)] static extern uint WaitForSingleObject(IntPtr h, uint ms);
    [DllImport("kernel32", SetLastError = true)] static extern bool GetExitCodeProcess(IntPtr p, out uint code);
    [DllImport("kernel32", SetLastError = true)] static extern IntPtr OpenProcess(uint access, bool inherit, int pid);
    [DllImport("kernel32", SetLastError = true)] static extern IntPtr CreateIoCompletionPort(IntPtr file, IntPtr port, IntPtr key, uint threads);
    [DllImport("kernel32", SetLastError = true)] static extern bool GetQueuedCompletionStatus(IntPtr port, out uint bytes, out IntPtr key, out IntPtr overlapped, uint ms);
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool QueryFullProcessImageNameW(IntPtr p, uint flags, StringBuilder name, ref uint size);
    [DllImport("kernel32")] static extern bool GetSystemTimes(out long idle, out long kernel, out long user);
    [DllImport("kernel32")] static extern uint GetTickCount();
    [DllImport("user32")] static extern bool GetLastInputInfo(ref LASTINPUT info);
    [DllImport("shell32")] static extern int SHQueryUserNotificationState(out int state);

    [DllImport("user32")] static extern IntPtr GetForegroundWindow();
    [DllImport("user32")] static extern uint GetWindowThreadProcessId(IntPtr window, out uint pid);

    // The processor cap of the whole root job, as a hard cap in percent of the machine.
    public static void SetCpu(int percent) {
        var c = new CPURATE { Flags = 0x1 | 0x4, Rate = (uint)(percent * 100) };
        if (!SetInformationJobObject(root, 15, ref c, Marshal.SizeOf(typeof(CPURATE)))) throw Fail("job processor cap");
    }

    // The whole root job's priority class and processor cap together: low gives way to a game, otherwise normal.
    public static void SetShare(bool low, int percent) {
        var e = new EXTENDED();
        e.Basic.LimitFlags = KILL_ON_JOB_CLOSE | PRIORITY_CLASS | JOB_MEMORY;
        e.Basic.PriorityClass = low ? BELOW_NORMAL : NORMAL;
        e.JobMemory = (UIntPtr)(ulong)memory;
        if (!SetInformationJobObject(root, 9, ref e, Marshal.SizeOf(typeof(EXTENDED)))) throw Fail("job limits");
        SetCpu(percent);
    }

    // The program that owns the foreground window, to say what a full-screen hold was for.
    public static string Foreground() {
        uint pid; GetWindowThreadProcessId(GetForegroundWindow(), out pid);
        try { return Process.GetProcessById((int)pid).ProcessName; } catch (ArgumentException) { return "unknown"; }
    }

    static Win32Exception Fail(string what) { var e = Marshal.GetLastWin32Error(); return new Win32Exception(e, what + " failed: " + e); }

    static IntPtr root;
    static IntPtr port;
    static string exitLog;
    static readonly object logLock = new object();
    static readonly Dictionary<int, IntPtr> open = new Dictionary<int, IntPtr>();
    static readonly Dictionary<int, string> names = new Dictionary<int, string>();

    // Puts this process, and so everything it ever starts, in a job that Windows ends when this process's handle closes.
    // No breakaway flag is set, so nothing started below can leave it.
    public static void Enter(long memoryBytes, int cpuPercent, string log) {
        exitLog = log;
        root = CreateJobObjectW(IntPtr.Zero, null);
        if (root == IntPtr.Zero) throw Fail("CreateJobObject");
        var e = new EXTENDED();
        e.Basic.LimitFlags = KILL_ON_JOB_CLOSE | PRIORITY_CLASS | JOB_MEMORY;
        e.Basic.PriorityClass = NORMAL; // Her 2026-12-03 OK: builds progress beside other work; the caps below hold.
        e.JobMemory = (UIntPtr)(ulong)memoryBytes;
        if (!SetInformationJobObject(root, 9, ref e, Marshal.SizeOf(typeof(EXTENDED)))) throw Fail("job limits");
        memory = memoryBytes;
        var c = new CPURATE { Flags = 0x1 | 0x4, Rate = (uint)(cpuPercent * 100) };
        if (!SetInformationJobObject(root, 15, ref c, Marshal.SizeOf(typeof(CPURATE)))) throw Fail("job processor cap");
        if (!AssignProcessToJobObject(root, GetCurrentProcess())) throw Fail("entering the job");
        port = CreateIoCompletionPort(new IntPtr(-1), IntPtr.Zero, IntPtr.Zero, 1);
        if (port == IntPtr.Zero) throw Fail("completion port");
        var t = new Thread(Listen) { IsBackground = true };
        t.Start();
    }

    // The watcher's one log: its own lines and the job's failed processes, through one lock, the file opened only to
    // append and shared (a reader never blocks it), and tried again while another program holds it.
    public static void Log(string text) {
        lock (logLock) {
            var line = Encoding.UTF8.GetBytes(DateTime.Now.ToString("MM-dd HH:mm:ss ") + text + "\r\n");
            for (int i = 0; ; i++) {
                try { using (var f = new FileStream(exitLog, FileMode.Append, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete)) f.Write(line, 0, line.Length); return; }
                catch (IOException) { if (i >= 100) throw; Thread.Sleep(50); }
            }
        }
    }

    static void Listen() {
        while (true) {
            uint msg; IntPtr key, pidValue;
            if (!GetQueuedCompletionStatus(port, out msg, out key, out pidValue, 0xFFFFFFFF)) continue;
            int pid = (int)pidValue.ToInt64();
            try {
                if (msg == 6) {
                    var h = OpenProcess(0x1000, false, pid);
                    if (h == IntPtr.Zero) continue;
                    var name = new StringBuilder(600); uint size = 600;
                    QueryFullProcessImageNameW(h, 0, name, ref size);
                    open[pid] = h;
                    names[pid] = name.ToString();
                } else if (msg == 7 || msg == 8) {
                    IntPtr h; uint code = 0;
                    if (open.TryGetValue(pid, out h)) {
                        GetExitCodeProcess(h, out code); CloseHandle(h); open.Remove(pid);
                        string name; names.TryGetValue(pid, out name); names.Remove(pid);
                        // Only a failed process is written: the log stays small, and says which process of a step failed.
                        if (code != 0 || msg == 8) Log("step " + key + " " + name + " (" + pid + ") exit 0x" + code.ToString("X") + (msg == 8 ? " abnormal" : ""));
                    }
                }
            } catch (Exception x) { try { Log("listener: " + x.Message); } catch { } }
        }
    }

    public sealed class Step {
        internal IntPtr Job, Process;
        public int Pid;
        public bool MainEnded { get { return WaitForSingleObject(Process, 0) == 0; } }
        public int ExitCode { get { uint c; GetExitCodeProcess(Process, out c); return unchecked((int)c); } }
        public int Active { get { return (int)Accounting(Job).Active; } }
        public long PeakMemory { get { var e = new EXTENDED(); QueryInformationJobObject(Job, 9, ref e, Marshal.SizeOf(typeof(EXTENDED)), IntPtr.Zero); return (long)e.PeakJobMemory.ToUInt64(); } }
        // Ends every process of this step, and says why in the exit log: a death without such a line came from elsewhere.
        public void Terminate(string why) { Log("terminating step " + Job + " (main " + Pid + "): " + why); TerminateJobObject(Job, 0xE0000001); }
        public void Close() { CloseHandle(Process); CloseHandle(Job); }
    }

    // Starts [commandLine] with no window, held until it is in a job of its own nested in the root job.
    // Starts [commandLine] with no window outside the job of the process that starts it (a Claude Code session's), so
    // that session's end does not end it; it ties itself to what it should end with. The process id, or a failure.
    public static int StartAway(string commandLine, string workingDirectory) {
        var si = new STARTUPINFO(); si.cb = Marshal.SizeOf(typeof(STARTUPINFO));
        PROCINFO pi;
        if (!CreateProcessW(null, new StringBuilder(commandLine), IntPtr.Zero, IntPtr.Zero, false, 0x01000000 | 0x08000000, IntPtr.Zero, workingDirectory, ref si, out pi)) throw Fail("CreateProcess " + commandLine);
        CloseHandle(pi.Thread); CloseHandle(pi.Process);
        return pi.Pid;
    }

    public static Step Start(string commandLine, string workingDirectory) {
        var job = CreateJobObjectW(IntPtr.Zero, null);
        if (job == IntPtr.Zero) throw Fail("CreateJobObject");
        var si = new STARTUPINFO(); si.cb = Marshal.SizeOf(typeof(STARTUPINFO));
        PROCINFO pi;
        if (!CreateProcessW(null, new StringBuilder(commandLine), IntPtr.Zero, IntPtr.Zero, false, 0x4 | 0x08000000, IntPtr.Zero, workingDirectory, ref si, out pi)) throw Fail("CreateProcess " + commandLine);
        var p = new PORT { Key = job, Port = port };
        // The port is associated before the first process joins, so every process of the step is reported.
        if (!SetInformationJobObject(job, 7, ref p, Marshal.SizeOf(typeof(PORT)))) { var f = Fail("step port"); TerminateProcess(pi.Process, 1); throw f; }
        if (!AssignProcessToJobObject(job, pi.Process)) { var f = Fail("step job"); TerminateProcess(pi.Process, 1); throw f; }
                ResumeThread(pi.Thread);
        CloseHandle(pi.Thread);
        return new Step { Job = job, Process = pi.Process, Pid = pi.Pid };
    }

    static ACCOUNTING Accounting(IntPtr job) { var a = new ACCOUNTING(); if (!QueryInformationJobObject(job, 1, ref a, Marshal.SizeOf(typeof(ACCOUNTING)), IntPtr.Zero)) throw Fail("job accounting"); return a; }

    public static bool Ours(int pid) {
        var h = OpenProcess(0x1000, false, pid);
        if (h == IntPtr.Zero) return false;
        bool r = false; IsProcessInJob(h, root, out r); CloseHandle(h); return r;
    }

    public static double IdleSeconds() { var l = new LASTINPUT(); l.size = (uint)Marshal.SizeOf(typeof(LASTINPUT)); GetLastInputInfo(ref l); return unchecked(GetTickCount() - l.time) / 1000.0; }

    // 2 busy, 3 full-screen Direct3D, 4 presentation; 0 otherwise.
    public static int FullScreen() { int s; if (SHQueryUserNotificationState(out s) != 0) return 0; return s >= 2 && s <= 4 ? s : 0; }

    static long lastIdle, lastTotal, lastOurs;
    // The processor share used outside the root job since the previous call, in percent of the machine.
    public static double OutsideCpu() {
        long idle, kernel, user; GetSystemTimes(out idle, out kernel, out user);
        var a = Accounting(root);
        long total = kernel + user, ours = a.User + a.Kernel;
        double span = total - lastTotal;
        double result = lastTotal == 0 || span <= 0 ? 0 : Math.Max(0, 100.0 * ((span - (idle - lastIdle)) - (ours - lastOurs)) / span);
        lastIdle = idle; lastTotal = total; lastOurs = ours;
        return result;
    }
}
