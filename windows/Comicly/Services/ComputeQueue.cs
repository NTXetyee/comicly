using System.Runtime.InteropServices;
using Microsoft.ML.OnnxRuntime;
using Vortice.DXGI;

namespace Comicly.Services;

/// <summary>
/// Runs animevideov3 on the graphics card's queue for calculations. Left to itself the model's runtime takes the queue
/// that draws, and a tile there holds up the window and the strip for as long as it runs: 25 ms on built-in graphics.
/// Cards work on both queues side by side.
/// </summary>
internal static class ComputeQueue
{
    [StructLayout(LayoutKind.Sequential)]
    private struct QueueDesc
    {
        public int Type;
        public int Priority;
        public int Flags;
        public uint NodeMask;
    }

    private const int Compute = 2; // D3D12_COMMAND_LIST_TYPE_COMPUTE
    private const int NoTimeout = 1; // D3D12_COMMAND_QUEUE_FLAG_DISABLE_GPU_TIMEOUT, as the runtime's own queue has
    private const int FeatureLevel11 = 0xb000;
    private const int CreateCommandQueueSlot = 8; // IUnknown 3, ID3D12Object 4, GetNodeCount
    private static readonly Guid DeviceId = new("189819f1-1db6-4b57-be54-1821339b85f7");
    private static readonly Guid QueueId = new("0ec870a6-5d7e-4c22-8cfc-5baae07616ed");
    private static readonly Guid DmlDeviceId = new("6dbd6437-96fd-423f-a98c-ae5e7c2a573f");

    [UnmanagedFunctionPointer(CallingConvention.StdCall)]
    private delegate int CreateCommandQueueFn(nint device, in QueueDesc desc, in Guid id, out nint queue);

    [DllImport("d3d12.dll")]
    private static extern int D3D12CreateDevice(nint adapter, int featureLevel, in Guid id, out nint device);

    [DllImport("DirectML.dll")]
    private static extern int DMLCreateDevice(nint device, int flags, in Guid id, out nint dml);

    [DllImport("onnxruntime.dll")]
    private static extern nint OrtSessionOptionsAppendExecutionProviderEx_DML(nint options, nint dml, nint queue);

    /// <summary>Adds the GPU of that name to the options; false when it can't, and the runtime's own way is left.</summary>
    public static bool TryAppend(SessionOptions options, string gpu)
    {
        nint device = 0, queue = 0, dml = 0;
        try
        {
            using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory6>();
            var adapters = Anime4K.FastestFirst(factory).ToList();
            try
            {
                if (adapters.FirstOrDefault(a => Anime4K.NameOf(a) == gpu) is not { } adapter)
                {
                    return false;
                }
                Marshal.ThrowExceptionForHR(D3D12CreateDevice(adapter.NativePointer, FeatureLevel11, DeviceId, out device));
            }
            finally
            {
                adapters.ForEach(a => a.Dispose());
            }
            var slot = Marshal.ReadIntPtr(Marshal.ReadIntPtr(device), CreateCommandQueueSlot * nint.Size);
            var create = Marshal.GetDelegateForFunctionPointer<CreateCommandQueueFn>(slot);
            Marshal.ThrowExceptionForHR(create(device, new QueueDesc { Type = Compute, Flags = NoTimeout }, QueueId, out queue));
            Marshal.ThrowExceptionForHR(DMLCreateDevice(device, 0, DmlDeviceId, out dml));
            // The options and later the session hold on to both.
            return OrtSessionOptionsAppendExecutionProviderEx_DML(options.DangerousGetHandle(), dml, queue) == 0;
        }
        catch (Exception e)
        {
            CrashLog.Note("Upscaling uses the drawing queue: " + e.Message);
            return false;
        }
        finally
        {
            foreach (var p in new[] { dml, queue, device })
            {
                if (p != 0)
                {
                    Marshal.Release(p);
                }
            }
        }
    }
}
