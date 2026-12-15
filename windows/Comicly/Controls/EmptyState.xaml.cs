using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Controls;

/// <summary>Centered empty state used by Library (L12), Browse, History, Search, Updates, Downloads and Coming soon.</summary>
public sealed partial class EmptyState : UserControl
{
    public EmptyState()
    {
        InitializeComponent();
        Loaded += (_, _) => Refresh();
    }

    public string Glyph { get; set; } = "";
    public string Title { get; set; } = "";
    public string Text { get; set; } = "";
    public string? PrimaryText { get; set; }
    public string? SecondaryText { get; set; }
    public string? LinkText { get; set; }

    public event RoutedEventHandler? PrimaryClick;
    public event RoutedEventHandler? SecondaryClick;
    public event RoutedEventHandler? LinkClick;

    /// <summary>Re-reads the properties (for pages that change them after loading).</summary>
    public void Refresh()
    {
        IconElement.Glyph = Glyph;
        TitleElement.Text = Title;
        TextElement.Text = Text;
        TextElement.Visibility = string.IsNullOrEmpty(Text) ? Visibility.Collapsed : Visibility.Visible;
        PrimaryButton.Content = PrimaryText;
        PrimaryButton.Visibility = PrimaryText is null ? Visibility.Collapsed : Visibility.Visible;
        SecondaryButton.Content = SecondaryText;
        SecondaryButton.Visibility = SecondaryText is null ? Visibility.Collapsed : Visibility.Visible;
        ButtonsPanel.Visibility = PrimaryText is null && SecondaryText is null ? Visibility.Collapsed : Visibility.Visible;
        LinkButton.Content = LinkText;
        LinkButton.Visibility = LinkText is null ? Visibility.Collapsed : Visibility.Visible;
        AutomationProperties.SetName(this, Title);
    }

    private void OnPrimaryClick(object sender, RoutedEventArgs e) => PrimaryClick?.Invoke(this, e);
    private void OnSecondaryClick(object sender, RoutedEventArgs e) => SecondaryClick?.Invoke(this, e);
    private void OnLinkClick(object sender, RoutedEventArgs e) => LinkClick?.Invoke(this, e);
}
