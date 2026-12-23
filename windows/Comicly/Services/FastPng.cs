using System.Buffers.Binary;
using System.IO.Compression;

namespace Comicly.Services;

/// <summary>
/// A lossless PNG writer for upscaled pages: 8-bit RGB, compressed in strips on every core (like
/// pigz) at zlib's default level. Windows' own encoder compresses on one thread: 89–471 ms a page
/// (2×–4×) on the dev VM, against 28–57 ms here for files within a few percent of its size. The
/// pixels decode to exactly the input. (zlib's fastest level was only a little quicker and made the
/// files 40% bigger.)
/// </summary>
public static class FastPng
{
    /// <summary>Rows per strip: each strip is filtered, compressed and checksummed on its own.</summary>
    private const int StripRows = 64;

    private static readonly byte[] Signature = [137, 80, 78, 71, 13, 10, 26, 10];

    /// <summary>Encodes BGRA pixels (alpha ignored) as a PNG.</summary>
    public static byte[] Encode(byte[] bgra, int width, int height)
    {
        var stripCount = (height + StripRows - 1) / StripRows;
        var strips = new byte[stripCount][];
        var adlers = new uint[stripCount];
        var lengths = new long[stripCount];
        Parallel.For(0, stripCount, s =>
        {
            var y0 = s * StripRows;
            var rows = Math.Min(StripRows, height - y0);
            var stride = 1 + 3 * width;
            var raw = new byte[rows * stride];
            for (var r = 0; r < rows; r++)
            {
                Filter(bgra, width, y0 + r, raw.AsSpan(r * stride, stride));
            }
            adlers[s] = Adler32(raw);
            lengths[s] = raw.Length;
            using var ms = new MemoryStream(raw.Length / 4 + 64);
            var deflate = new DeflateStream(ms, CompressionLevel.Optimal, leaveOpen: true);
            deflate.Write(raw);
            if (s == stripCount - 1)
            {
                // The last strip ends the deflate stream.
                deflate.Dispose();
                strips[s] = ms.ToArray();
            }
            else
            {
                // A sync flush ends on a byte boundary without ending the stream, so the next
                // strip's blocks can follow it.
                deflate.Flush();
                strips[s] = ms.ToArray();
                deflate.Dispose();
            }
        });

        var adler = adlers[0];
        for (var s = 1; s < stripCount; s++)
        {
            adler = AdlerCombine(adler, adlers[s], lengths[s]);
        }

        var header = new byte[13];
        BinaryPrimitives.WriteInt32BigEndian(header, width);
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(4), height);
        header[8] = 8; // bit depth
        header[9] = 2; // RGB
        var adlerBytes = new byte[4];
        BinaryPrimitives.WriteUInt32BigEndian(adlerBytes, adler);

        // zlib header (deflate, 32K window, fastest), the strips, then the Adler-32: each its own IDAT.
        var chunks = new List<(string Type, byte[] Data)> { ("IHDR", header), ("IDAT", [0x78, 0x01]) };
        chunks.AddRange(strips.Select(d => ("IDAT", d)));
        chunks.Add(("IDAT", adlerBytes));
        chunks.Add(("IEND", []));
        var crcs = new uint[chunks.Count];
        Parallel.For(0, chunks.Count, i => crcs[i] = Crc(chunks[i].Type, chunks[i].Data));

        var total = Signature.Length + chunks.Sum(c => 12L + c.Data.Length);
        var png = new byte[total];
        Signature.CopyTo(png, 0);
        var at = Signature.Length;
        for (var i = 0; i < chunks.Count; i++)
        {
            var (type, data) = chunks[i];
            BinaryPrimitives.WriteInt32BigEndian(png.AsSpan(at), data.Length);
            for (var k = 0; k < 4; k++)
            {
                png[at + 4 + k] = (byte)type[k];
            }
            data.CopyTo(png, at + 8);
            BinaryPrimitives.WriteUInt32BigEndian(png.AsSpan(at + 8 + data.Length), crcs[i]);
            at += 12 + data.Length;
        }
        return png;
    }

    /// <summary>One row as filter type 2 ("Up": the difference to the row above), RGB.</summary>
    private static void Filter(byte[] bgra, int width, int y, Span<byte> row)
    {
        row[0] = 2;
        var s = y * width * 4;
        var above = (y - 1) * width * 4;
        for (int x = 0, t = 1; x < width; x++, s += 4, above += 4, t += 3)
        {
            if (y == 0)
            {
                row[t] = bgra[s + 2];
                row[t + 1] = bgra[s + 1];
                row[t + 2] = bgra[s];
            }
            else
            {
                row[t] = (byte)(bgra[s + 2] - bgra[above + 2]);
                row[t + 1] = (byte)(bgra[s + 1] - bgra[above + 1]);
                row[t + 2] = (byte)(bgra[s] - bgra[above]);
            }
        }
    }

    private const uint AdlerBase = 65521;

    internal static uint Adler32(ReadOnlySpan<byte> data)
    {
        uint a = 1, b = 0;
        while (data.Length > 0)
        {
            // 5552 bytes is the most that can't overflow before the modulo.
            var n = Math.Min(5552, data.Length);
            foreach (var v in data[..n])
            {
                a += v;
                b += a;
            }
            a %= AdlerBase;
            b %= AdlerBase;
            data = data[n..];
        }
        return (b << 16) | a;
    }

    /// <summary>The Adler-32 of two pieces back to back (zlib's adler32_combine).</summary>
    internal static uint AdlerCombine(uint adler1, uint adler2, long length2)
    {
        var rem = (uint)(length2 % AdlerBase);
        var sum1 = adler1 & 0xffff;
        var sum2 = (uint)((ulong)rem * sum1 % AdlerBase);
        sum1 += (adler2 & 0xffff) + AdlerBase - 1;
        sum2 += ((adler1 >> 16) & 0xffff) + ((adler2 >> 16) & 0xffff) + AdlerBase - rem;
        if (sum1 >= AdlerBase)
        {
            sum1 -= AdlerBase;
        }
        if (sum1 >= AdlerBase)
        {
            sum1 -= AdlerBase;
        }
        if (sum2 >= AdlerBase << 1)
        {
            sum2 -= AdlerBase << 1;
        }
        if (sum2 >= AdlerBase)
        {
            sum2 -= AdlerBase;
        }
        return sum1 | (sum2 << 16);
    }

    private static readonly uint[] CrcTable = Enumerable.Range(0, 256).Select(n =>
    {
        var c = (uint)n;
        for (var k = 0; k < 8; k++)
        {
            c = (c & 1) != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1;
        }
        return c;
    }).ToArray();

    private static uint Crc(string type, byte[] data)
    {
        var c = 0xFFFFFFFFu;
        foreach (var ch in type)
        {
            c = CrcTable[(c ^ (byte)ch) & 0xff] ^ (c >> 8);
        }
        foreach (var v in data)
        {
            c = CrcTable[(c ^ v) & 0xff] ^ (c >> 8);
        }
        return c ^ 0xFFFFFFFFu;
    }
}
