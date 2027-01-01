using Comicly.Services;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>Cover with badges and title. Properties are dependency properties so recycled grid items update.</summary>
public sealed partial class CoverCard : UserControl
{
    public static readonly DependencyProperty TitleProperty = Register(nameof(Title), typeof(string), "");
    public static readonly DependencyProperty SourceIdProperty = Register(nameof(SourceId), typeof(string), null);
    public static readonly DependencyProperty CoverUrlProperty = Register(nameof(CoverUrl), typeof(string), null);
    public static readonly DependencyProperty UnreadProperty = Register(nameof(Unread), typeof(string), null);
    public static readonly DependencyProperty DownloadedProperty = Register(nameof(Downloaded), typeof(string), null);
    public static readonly DependencyProperty TitleOnCoverProperty = Register(nameof(TitleOnCover), typeof(bool), false);
    public static readonly DependencyProperty TitleHiddenProperty = Register(nameof(TitleHidden), typeof(bool), false);
    public static readonly DependencyProperty SubtitleProperty = Register(nameof(Subtitle), typeof(string), null);

    public CoverCard()
    {
        InitializeComponent();
        Refresh();
    }

    public string Title { get => (string)GetValue(TitleProperty); set => SetValue(TitleProperty, value); }
    public string? SourceId { get => (string?)GetValue(SourceIdProperty); set => SetValue(SourceIdProperty, value); }
    public string? CoverUrl { get => (string?)GetValue(CoverUrlProperty); set => SetValue(CoverUrlProperty, value); }

    /// <summary>Unread badge text, or null to hide it.</summary>
    public string? Unread { get => (string?)GetValue(UnreadProperty); set => SetValue(UnreadProperty, value); }

    /// <summary>Downloaded badge text, or null to hide it.</summary>
    public string? Downloaded { get => (string?)GetValue(DownloadedProperty); set => SetValue(DownloadedProperty, value); }

    public bool TitleOnCover { get => (bool)GetValue(TitleOnCoverProperty); set => SetValue(TitleOnCoverProperty, value); }
    public bool TitleHidden { get => (bool)GetValue(TitleHiddenProperty); set => SetValue(TitleHiddenProperty, value); }

    /// <summary>Extra screen-reader text (e.g. "In library").</summary>
    public string? Subtitle { get => (string?)GetValue(SubtitleProperty); set => SetValue(SubtitleProperty, value); }

    public static readonly DependencyProperty TrackerFlagProperty = Register(nameof(TrackerFlag), typeof(string), null);
    /// <summary>"Removed on AniList" / "Not on AniList" (LibraryCard.TrackerFlag), or null.</summary>
    public string? TrackerFlag { get => (string?)GetValue(TrackerFlagProperty); set => SetValue(TrackerFlagProperty, value); }

    public static readonly DependencyProperty MangaKeyProperty = Register(nameof(MangaKey), typeof(string), null);
    /// <summary>The title's key in its source: with it, the cover shows the title's language.</summary>
    public string? MangaKey { get => (string?)GetValue(MangaKeyProperty); set => SetValue(MangaKeyProperty, value); }

    private static DependencyProperty Register(string name, Type type, object? fallback) =>
        DependencyProperty.Register(name, type, typeof(CoverCard), new PropertyMetadata(fallback, (d, _) => ((CoverCard)d).Refresh()));

    private void Refresh()
    {
        OnCoverText.Text = Title;
        BelowText.Text = Title;
        OnCoverTitle.Visibility = TitleOnCover && !TitleHidden ? Visibility.Visible : Visibility.Collapsed;
        BelowText.Visibility = !TitleOnCover && !TitleHidden ? Visibility.Visible : Visibility.Collapsed;
        UnreadText.Text = Unread ?? "";
        UnreadBadge.Visibility = string.IsNullOrEmpty(Unread) ? Visibility.Collapsed : Visibility.Visible;
        DownloadedText.Text = Downloaded ?? "";
        DownloadedBadge.Visibility = string.IsNullOrEmpty(Downloaded) ? Visibility.Collapsed : Visibility.Visible;
        TrackerBadge.Visibility = string.IsNullOrEmpty(TrackerFlag) ? Visibility.Collapsed : Visibility.Visible;
        var removed = TrackerFlag == ViewModels.LibraryCard.RemovedFlag;
        RemovedGlyph.Visibility = removed ? Visibility.Visible : Visibility.Collapsed;
        TrackerGlyph.Visibility = removed ? Visibility.Collapsed : Visibility.Visible;
        TrackerGlyph.Glyph = TrackerFlag == ViewModels.LibraryCard.NeedsSourceFlag ? "\uE7BA" : "\uE9CE";
        ToolTipService.SetToolTip(TrackerBadge, TrackerFlag);
        if (MangaKey is not null)
        {
            Language.SourceId = SourceId;
            Language.MangaKey = MangaKey;
        }
        ImageLoader.SetSourceId(CoverImage, SourceId);
        ImageLoader.SetUrl(CoverImage, CoverUrl);
        var name = MangaKey is null ? Title : ViewModels.Services.LanguageLabels.Spoken(Title, SourceId, MangaKey);
        if (!string.IsNullOrEmpty(Unread))
        {
            name += L.F($", {Unread} unread");
        }
        if (!string.IsNullOrEmpty(Subtitle))
        {
            name += $", {Subtitle}";
        }
        if (!string.IsNullOrEmpty(TrackerFlag))
        {
            name += $", {TrackerFlag}";
        }
        AutomationProperties.SetName(this, name);
    }
}
