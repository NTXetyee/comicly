using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Text;

namespace Comicly.ViewModels.Services;

/// <summary>
/// Brings a tracker's answer from the reader's browser to the Comicly that waits for it. The browser opens
/// <c>comicly://auth/…</c>, Windows starts Comicly with that link, and that second process hands it over through a pipe
/// only this Windows user can open. The link holds the sign-in, so it is never written down anywhere.
/// </summary>
public static class SignInReply
{
    /// <summary>The argument Windows starts Comicly with: <c>--signed-in pipe link</c>.</summary>
    public const string Argument = "--signed-in";

    private const int MaxLength = 64 * 1024;

    public static string NewPipeName() => "Comicly.SignIn." + Guid.NewGuid().ToString("N");

    /// <summary>Waits for a link that <paramref name="isAnswer"/> accepts; others are ignored.</summary>
    public static async Task<string> WaitAsync(string pipe, Func<string, bool> isAnswer, CancellationToken cancel)
    {
        while (true)
        {
            await using var server = new NamedPipeServerStream(pipe, PipeDirection.In, 1, PipeTransmissionMode.Byte,
                PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
            await server.WaitForConnectionAsync(cancel).ConfigureAwait(false);
            var text = new byte[MaxLength];
            var length = 0;
            try
            {
                int read;
                while (length < text.Length && (read = await server.ReadAsync(text.AsMemory(length), cancel).ConfigureAwait(false)) > 0)
                {
                    length += read;
                }
            }
            catch (IOException)
            {
                continue;
            }
            var link = Encoding.UTF8.GetString(text, 0, length);
            if (isAnswer(link))
            {
                return link;
            }
        }
    }

    /// <summary>Hands the link over. False when nobody waits any more (the sign-in was cancelled).</summary>
    public static bool Send(string pipe, string link)
    {
        try
        {
            using var client = new NamedPipeClientStream(".", pipe, PipeDirection.Out, PipeOptions.CurrentUserOnly);
            client.Connect(3000);
            // The browser was in front and passed that right to this process; the app needs it to come back to the front.
            if (OperatingSystem.IsWindows() && GetNamedPipeServerProcessId(client.SafePipeHandle.DangerousGetHandle(), out var app))
            {
                AllowSetForegroundWindow(app);
            }
            client.Write(Encoding.UTF8.GetBytes(link));
            client.Flush();
            return true;
        }
        catch (Exception e) when (e is IOException or TimeoutException or UnauthorizedAccessException)
        {
            return false;
        }
    }

    [DllImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetNamedPipeServerProcessId(nint pipe, out uint process);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AllowSetForegroundWindow(uint process);
}
