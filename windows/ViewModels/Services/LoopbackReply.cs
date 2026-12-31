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
        while (true)
        {
            using var client = await _listener.AcceptTcpClientAsync(cancel).ConfigureAwait(false);
            try
            {
                using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancel);
                // Browsers open spare connections and say nothing on them.
                limit.CancelAfter(TimeSpan.FromSeconds(5));
                await using var stream = client.GetStream();
                var path = await ReadPathAsync(stream, limit.Token).ConfigureAwait(false);
                var answer = path is not null && path.StartsWith("/?", StringComparison.Ordinal)
                    && (path.Contains("code=", StringComparison.Ordinal) || path.Contains("error=", StringComparison.Ordinal));
                var page = Encoding.UTF8.GetBytes(answer
                    ? $"<!doctype html><meta charset=utf-8><meta name=color-scheme content=\"light dark\"><title>Comicly</title><body style=\"font:16px system-ui;display:grid;place-items:center;height:90vh\"><p>{WebUtility.HtmlEncode(done)}</p>"
                    : "");
                var head = $"HTTP/1.1 {(answer ? "200 OK" : "404 Not Found")}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {page.Length}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n";
                await stream.WriteAsync(Encoding.ASCII.GetBytes(head), limit.Token).ConfigureAwait(false);
                await stream.WriteAsync(page, limit.Token).ConfigureAwait(false);
                if (answer)
                {
                    return Address.TrimEnd('/') + path;
                }
            }
            catch (Exception e) when (e is IOException or SocketException || (e is OperationCanceledException && !cancel.IsCancellationRequested))
            {
                // Not the answer; the next connection may be.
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
