using System.Diagnostics;
using System.Text;

namespace Madhyam.Windows;

/// <summary>
/// Times the stages of a start, counted from when Windows created the process, and writes them
/// to app.log as one line, so a slow start on someone's PC can be explained from the log.
/// </summary>
public static class StartupTrace
{
    private static readonly DateTime Born = Process.GetCurrentProcess().StartTime;
    private static readonly StringBuilder Line = new();
    private static bool _done;

    public static void Mark(string stage)
    {
        lock (Line)
        {
            if (!_done) Line.Append($" · {stage} {(DateTime.Now - Born).TotalMilliseconds:0}");
        }
    }

    /// <summary>The last stage: write the line. Later calls do nothing.</summary>
    public static void Finish(string stage)
    {
        Mark(stage);
        lock (Line)
        {
            if (_done) return;
            _done = true;
        }
        Repository.Log($"startup (ms){Line}");
    }
}
