using Comicly.ViewModels.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>The language of a title as a small badge ("TR"), its name on hover. Nothing when it isn't known.</summary>
public sealed partial class LanguageLabel : UserControl
{
    public static readonly DependencyProperty SourceIdProperty = Register(nameof(SourceId));
    public static readonly DependencyProperty MangaKeyProperty = Register(nameof(MangaKey));

    public LanguageLabel()
    {
        InitializeComponent();
        Loaded += (_, _) =>
        {
            LanguageLabels.Changed -= OnChanged;
            LanguageLabels.Changed += OnChanged;
            Refresh();
        };
        Unloaded += (_, _) => LanguageLabels.Changed -= OnChanged;
        Refresh();
    }

    public string? SourceId { get => (string?)GetValue(SourceIdProperty); set => SetValue(SourceIdProperty, value); }

    /// <summary>The title's key in its source.</summary>
    public string? MangaKey { get => (string?)GetValue(MangaKeyProperty); set => SetValue(MangaKeyProperty, value); }

    private static DependencyProperty Register(string name) =>
        DependencyProperty.Register(name, typeof(string), typeof(LanguageLabel), new PropertyMetadata(null, (d, _) => ((LanguageLabel)d).Refresh()));

    private void OnChanged(object? sender, EventArgs e) => Refresh();

    private void Refresh()
    {
        var text = LanguageLabels.Text(SourceId, MangaKey);
        Label.Text = text ?? "";
        Visibility = text is null ? Visibility.Collapsed : Visibility.Visible;
        ToolTipService.SetToolTip(Badge, LanguageLabels.Name(SourceId, MangaKey));
    }
}
