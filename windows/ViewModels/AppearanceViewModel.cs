using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>Settings › Appearance (T2). Reads and writes the core's AppSettings.</summary>
public sealed partial class AppearanceViewModel : ObservableObject, IDisposable
{
    private readonly CoreHost _core;
    private bool _applying; // true while copying values from the core, so they aren't written back
    private int _pendingSaves; // our own writes in flight; their SettingsChanged echoes are ignored

    public AppearanceViewModel(CoreHost core)
    {
        _core = core;
        _core.SettingsChanged += OnSettingsChanged;
    }

    /// <summary>0 = System, 1 = Light, 2 = Dark (the segmented control's order).</summary>
    [ObservableProperty]
    public partial int ThemeIndex { get; set; }

    [ObservableProperty]
    public partial bool TrueBlack { get; set; }

    [ObservableProperty]
    public partial double GridColumnsPortrait { get; set; } = 3;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError))]
    public partial string? ErrorMessage { get; private set; }

    public bool HasError => ErrorMessage is not null;

    public bool IsLoaded { get; private set; }

    public async Task LoadAsync()
    {
        try
        {
            Apply(await _core.GetSettingsAsync());
            IsLoaded = true;
            ErrorMessage = null;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    /// <summary>Completes when the last change has been written to the core (tests).</summary>
    public Task PendingSave { get; private set; } = Task.CompletedTask;

    partial void OnThemeIndexChanged(int value) => Save();
    partial void OnTrueBlackChanged(bool value) => Save();
    partial void OnGridColumnsPortraitChanged(double value) => Save();

    public void Dispose() => _core.SettingsChanged -= OnSettingsChanged;

    private SettingsSnapshot Current => new(
        (AppTheme)Math.Clamp(ThemeIndex, 0, 2),
        TrueBlack,
        double.IsNaN(GridColumnsPortrait) ? 3 : (int)Math.Round(GridColumnsPortrait));

    private void Save()
    {
        if (_applying || !IsLoaded)
        {
            return;
        }
        Interlocked.Increment(ref _pendingSaves);
        PendingSave = SaveAfterAsync(PendingSave, Current);
    }

    // Saves run one after another so the core always ends up with the latest values.
    private async Task SaveAfterAsync(Task previous, SettingsSnapshot s)
    {
        try
        {
            await previous;
            await _core.SetSettingsAsync(s);
            ErrorMessage = null;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
        finally
        {
            Interlocked.Decrement(ref _pendingSaves);
        }
    }

    private void Apply(SettingsSnapshot s)
    {
        _applying = true;
        try
        {
            ThemeIndex = (int)s.Theme;
            TrueBlack = s.TrueBlack;
            GridColumnsPortrait = s.GridColumnsPortrait;
        }
        finally
        {
            _applying = false;
        }
    }

    private async void OnSettingsChanged(object? sender, EventArgs e)
    {
        if (Volatile.Read(ref _pendingSaves) > 0)
        {
            return; // echo of our own save, or about to be overwritten by it
        }
        try
        {
            var s = await _core.GetSettingsAsync();
            if (Volatile.Read(ref _pendingSaves) == 0)
            {
                Apply(s);
            }
        }
        catch (CoreFailure ex)
        {
            ErrorMessage = ex.Message;
        }
    }
}
