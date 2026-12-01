using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;

/// <summary>
/// The Win32 calls the Word check needs. Windows PowerShell 5.1 compiles this file at run time,
/// so it stays within C# 5.
/// </summary>
public static class WordCheckNative
{
    const uint ObjidNativeOm = 0xFFFFFFF0;
    const int DesktopAllAccess = 0x01FF;
    const int CreateNoWindow = 0x08000000;

    delegate bool EnumProc(IntPtr window, IntPtr state);

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct StartupInfo
    {
        public int Size;
        public string Reserved, Desktop, Title;
        public int X, Y, Width, Height, CharsX, CharsY, Fill, Flags;
        public short ShowWindow, Reserved2Size;
        public IntPtr Reserved2, Input, Output, Error;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct ProcessInformation
    {
        public IntPtr Process, Thread;
        public int ProcessId, ThreadId;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern bool CreateProcessW(string application, StringBuilder commandLine, IntPtr processAttributes,
        IntPtr threadAttributes, bool inheritHandles, int flags, IntPtr environment, string directory,
        ref StartupInfo startup, out ProcessInformation process);

    [DllImport("kernel32.dll")]
    static extern bool CloseHandle(IntPtr handle);

    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr CreateDesktopW(string name, IntPtr device, IntPtr mode, int flags, int access, IntPtr security);

    [DllImport("user32.dll")]
    static extern bool CloseDesktop(IntPtr desktop);

    [DllImport("user32.dll", SetLastError = true)]
    static extern bool EnumDesktopWindows(IntPtr desktop, EnumProc callback, IntPtr state);

    [DllImport("user32.dll")]
    static extern bool EnumChildWindows(IntPtr parent, EnumProc callback, IntPtr state);

    [DllImport("user32.dll")]
    static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern int GetClassName(IntPtr window, StringBuilder text, int size);

    [DllImport("kernel32.dll")]
    static extern void SetLastError(int error);

    [DllImport("user32.dll")]
    static extern bool IsWindow(IntPtr window);

    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern int GetWindowText(IntPtr window, StringBuilder text, int size);

    [DllImport("user32.dll")]
    static extern bool IsWindowVisible(IntPtr window);

    [DllImport("oleacc.dll", PreserveSig = false)]
    [return: MarshalAs(UnmanagedType.IDispatch)]
    static extern object AccessibleObjectFromWindow(IntPtr window, uint objectId, ref Guid interfaceId);

    /// <summary>A process this script created, with the handle from CreateProcess kept open.</summary>
    public sealed class OwnedProcess : IDisposable
    {
        IntPtr handle;

        internal OwnedProcess(IntPtr handle, Process process)
        {
            this.handle = handle;
            Process = process;
        }

        public Process Process { get; private set; }

        public void Dispose()
        {
            Process.Dispose();
            if (handle != IntPtr.Zero) CloseHandle(handle);
            handle = IntPtr.Zero;
        }
    }

    public sealed class WindowInfo
    {
        public long Hwnd { get; set; }
        public string ClassName { get; set; }
        public string Title { get; set; }
        public bool Visible { get; set; }
    }

    public static IntPtr OpenNewDesktop(string name)
    {
        IntPtr desktop = CreateDesktopW(name, IntPtr.Zero, IntPtr.Zero, 0, DesktopAllAccess, IntPtr.Zero);
        if (desktop == IntPtr.Zero) throw new Win32Exception();
        return desktop;
    }

    public static void CloseOwnDesktop(IntPtr desktop)
    {
        if (desktop != IntPtr.Zero) CloseDesktop(desktop);
    }

    /// <summary>
    /// Starts a process on the named desktop. While the returned handle is open, the system cannot
    /// give the same process id to another process.
    /// </summary>
    public static OwnedProcess StartOnDesktop(string executable, string arguments, string desktop)
    {
        var startup = new StartupInfo();
        startup.Size = Marshal.SizeOf(typeof(StartupInfo));
        startup.Desktop = "winsta0\\" + desktop;
        ProcessInformation created;
        var command = new StringBuilder("\"" + executable + "\" " + arguments);
        if (!CreateProcessW(executable, command, IntPtr.Zero, IntPtr.Zero, false, CreateNoWindow,
                IntPtr.Zero, null, ref startup, out created))
            throw new Win32Exception();
        CloseHandle(created.Thread);
        try
        {
            return new OwnedProcess(created.Process, Process.GetProcessById(created.ProcessId));
        }
        catch (Exception e)
        {
            CloseHandle(created.Process);
            throw new InvalidOperationException("process " + created.ProcessId
                + " was started, but its state is unknown: " + e.Message);
        }
    }

    public static int ProcessIdOf(long window)
    {
        uint processId;
        GetWindowThreadProcessId(new IntPtr(window), out processId);
        return (int)processId;
    }

    /// <summary>
    /// Top-level windows of one process; zero means the calling thread's desktop. A strict listing
    /// throws when it may be incomplete. Windows also reports an empty desktop as a failure.
    /// </summary>
    public static WindowInfo[] TopLevelWindows(IntPtr desktop, int processId, bool strict)
    {
        var found = new List<WindowInfo>();
        string unread = null;
        bool listed = EnumDesktopWindows(desktop, (window, state) =>
        {
            int owner = ProcessIdOf(window.ToInt64());
            if (owner == 0 && IsWindow(window)) unread = "owner";
            if (owner != processId) return true;
            string className = ClassOf(window);
            if (className == "" && IsWindow(window)) unread = "class";
            string title;
            if (!TryTitleOf(window, out title) && IsWindow(window)) unread = "title";
            found.Add(new WindowInfo
            {
                Hwnd = window.ToInt64(),
                ClassName = className,
                Title = title,
                Visible = IsWindowVisible(window)
            });
            return true;
        }, IntPtr.Zero);
        if (strict && !listed) throw new InvalidOperationException("the windows could not be listed");
        if (strict && unread != null) throw new InvalidOperationException("the " + unread + " of a window could not be read");
        return found.ToArray();
    }

    /// <summary>Word's document windows (class _WwG) of one process on the calling thread's desktop.</summary>
    public static long[] DocumentWindows(int processId)
    {
        var found = new List<long>();
        foreach (WindowInfo top in TopLevelWindows(IntPtr.Zero, processId, false))
            EnumChildWindows(new IntPtr(top.Hwnd), (window, state) =>
            {
                if (ProcessIdOf(window.ToInt64()) == processId && ClassOf(window) == "_WwG")
                    found.Add(window.ToInt64());
                return true;
            }, IntPtr.Zero);
        return found.ToArray();
    }

    /// <summary>Word's object model, reached through one of its document windows.</summary>
    public static object ObjectModelOf(long window)
    {
        var dispatch = new Guid("00020400-0000-0000-C000-000000000046");
        return AccessibleObjectFromWindow(new IntPtr(window), ObjidNativeOm, ref dispatch);
    }

    /// <summary>Reads a property or a chain of properties. Unlike PowerShell, it throws when a read fails.</summary>
    public static object Read(object target, string path)
    {
        foreach (string name in path.Split('.'))
            target = NotNull(Get(target, name), path);
        return target;
    }

    /// <summary>Reads one text property. A read that works but returns no value means an empty text.</summary>
    public static object ReadText(object target, string name)
    {
        return Get(target, name) ?? "";
    }

    static object Get(object target, string name)
    {
        return NotNull(target, name).GetType().InvokeMember(name, BindingFlags.GetProperty, null, target, null);
    }

    /// <summary>One item of a collection that a property of the target returns.</summary>
    public static object Item(object target, string path, int index)
    {
        object items = Read(target, path);
        return NotNull(items.GetType().InvokeMember(
            "Item", BindingFlags.InvokeMethod, null, items, new object[] { index }), path);
    }

    static object NotNull(object value, string path)
    {
        if (value == null) throw new InvalidOperationException("no value for " + path);
        return value;
    }

    static string ClassOf(IntPtr window)
    {
        var text = new StringBuilder(256);
        GetClassName(window, text, text.Capacity);
        return text.ToString();
    }

    static bool TryTitleOf(IntPtr window, out string title)
    {
        var text = new StringBuilder(1024);
        SetLastError(0);
        int length = GetWindowText(window, text, text.Capacity);
        bool read = length > 0 || Marshal.GetLastWin32Error() == 0;
        title = text.ToString();
        return read;
    }
}
