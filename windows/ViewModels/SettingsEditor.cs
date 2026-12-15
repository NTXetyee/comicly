using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>
/// Base for pages that edit the core's AppSettings (Appearance, Library, Settings root).
/// Loads the record, copies it into properties, and writes changes back one after another
/// as <c>with</c>-copies of the latest record, so other fields are never lost. Changes made
/// elsewhere (SettingsChanged) are picked up unless one of our own saves is still running.
/// </summary>
public abstract partial class SettingsEditor : ObservableObject, IDisposable
{
    protected readonly CoreHost Core;
    private bool _applying;
    private int _pendingSaves;

    protected SettingsEditor(CoreHost core)
    {
        Core = core;
        Core.SettingsChanged += OnSettingsChanged;
    }

    /// <summary>The record as last read from or written to the core.</summary>
    public AppSettings? Current { get; private set; }

    public bool IsLoaded { get; private set; }

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasError))]
    public partial string? ErrorMessage { get; set; }

    public bool HasError => ErrorMessage is not null;

    /// <summary>Completes when the last change has been written (tests).</summary>
    public Task PendingSave { get; private set; } = Task.CompletedTask;

    public virtual async Task LoadAsync()
    {
        try
        {
            Apply(await Core.GetSettingsAsync());
            IsLoaded = true;
            ErrorMessage = null;
        }
        catch (CoreFailure e)
        {
            ErrorMessage = e.Message;
        }
    }

    public virtual void Dispose() => Core.SettingsChanged -= OnSettingsChanged;

    /// <summary>Copies the record into the page's properties.</summary>
    protected abstract void OnApply(AppSettings settings);

    /// <summary>Call from property-changed hooks: writes <paramref name="change"/> applied to the latest record.</summary>
    protected void Update(Func<AppSettings, AppSettings> change)
    {
        if (_applying || !IsLoaded || Current is null)
        {
            return;
        }
        var next = change(Current);
        if (next == Current)
        {
            return;
        }
        Current = next;
        Interlocked.Increment(ref _pendingSaves);
        PendingSave = SaveAfterAsync(PendingSave, next);
    }

    private async Task SaveAfterAsync(Task previous, AppSettings settings)
    {
        try
        {
            await previous;
            await Core.SetSettingsAsync(settings);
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

    private void Apply(AppSettings settings)
    {
        Current = settings;
        _applying = true;
        try
        {
            OnApply(settings);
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
            var s = await Core.GetSettingsAsync();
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
