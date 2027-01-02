using System.Net;
using System.Net.Sockets;
using System.Text;

namespace Comicly.ViewModels.Services;

/// <summary>
/// Takes the browser's answer after a Google sign-in: Google sends desktop apps back to an address on this PC
/// (127.0.0.1) and doesn't allow links like <c>comicly:</c>. Only this PC can reach it, and it closes with the answer.
/// </summary>
public sealed class LoopbackReply : IDisposable
{
    private const int MaxLength = 16 * 1024;
    private readonly TcpListener _listener = new(IPAddress.Loopback, 0);

    public LoopbackReply()
    {
        _listener.Start();
        Address = $"http://127.0.0.1:{((IPEndPoint)_listener.LocalEndpoint).Port}/";
    }

    public string Address { get; }

    /// <summary>The whole address the browser came back with. <paramref name="done"/> is what the page there says.</summary>
    public async Task<string> WaitAsync(string done, CancellationToken cancel)
    {
        // Browsers open spare connections and say nothing on them: each is served by itself, so none holds up the answer.
        var answer = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(cancel);
        var accepting = Task.Run(async () =>
        {
            while (true)
            {
                var client = await _listener.AcceptTcpClientAsync(stop.Token).ConfigureAwait(false);
                _ = ServeAsync(client, done, answer, stop.Token);
            }
        }, CancellationToken.None);
        try
        {
            var first = await Task.WhenAny(answer.Task, accepting).ConfigureAwait(false);
            if (first == accepting)
            {
                await accepting.ConfigureAwait(false); // Cancelled, or the listener failed: says which.
            }
            return await answer.Task.ConfigureAwait(false);
        }
        finally
        {
            await stop.CancelAsync().ConfigureAwait(false);
            _ = accepting.ContinueWith(static t => _ = t.Exception, CancellationToken.None, TaskContinuationOptions.OnlyOnFaulted, TaskScheduler.Default);
        }
    }

    private async Task ServeAsync(TcpClient client, string done, TaskCompletionSource<string> answer, CancellationToken cancel)
    {
        using (client)
        {
            try
            {
                await using var stream = client.GetStream();
                var path = await ReadPathAsync(stream, cancel).ConfigureAwait(false);
                var isAnswer = path is not null && path.StartsWith("/?", StringComparison.Ordinal)
                    && (path.Contains("code=", StringComparison.Ordinal) || path.Contains("error=", StringComparison.Ordinal));
                var page = Encoding.UTF8.GetBytes(isAnswer
                    ? $"<!doctype html><meta charset=utf-8><meta name=color-scheme content=\"light dark\"><title>Comicly</title><body style=\"font:16px system-ui;display:grid;place-items:center;height:90vh\"><p>{WebUtility.HtmlEncode(done)}</p>"
                    : "");
                var head = $"HTTP/1.1 {(isAnswer ? "200 OK" : "404 Not Found")}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {page.Length}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n";
                try
                {
                    await stream.WriteAsync(Encoding.ASCII.GetBytes(head), cancel).ConfigureAwait(false);
                    await stream.WriteAsync(page, cancel).ConfigureAwait(false);
                }
                finally
                {
                    if (isAnswer) // Also when the browser didn't wait for the page.
                    {
                        answer.TrySetResult(Address.TrimEnd('/') + path);
                    }
                }
            }
            catch (Exception e) when (e is IOException or SocketException or OperationCanceledException)
            {
                // Not the answer; another connection may be.
            }
        }
    }

    private static async Task<string?> ReadPathAsync(NetworkStream stream, CancellationToken cancel)
    {
        var text = new byte[MaxLength];
        var length = 0;
        // The whole head: closing on a browser that is still sending would show it an error page.
        while (length < text.Length && !Encoding.ASCII.GetString(text, 0, length).Contains("\r\n\r\n", StringComparison.Ordinal))
        {
            var read = await stream.ReadAsync(text.AsMemory(length), cancel).ConfigureAwait(false);
            if (read == 0)
            {
                break;
            }
            length += read;
        }
        return Encoding.ASCII.GetString(text, 0, length).Split("\r\n")[0].Split(' ') is ["GET", var path, _] ? path : null;
    }

    public void Dispose() => _listener.Dispose();
}
