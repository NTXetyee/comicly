using Comicly.ViewModels;
using CommunityToolkit.WinUI.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Views;

public sealed partial class SettingsPage : Page
{
    public SettingsPage()
    {
        InitializeComponent();
        BuildRows();
        // Subscribed while shown (a cached page loads again and again).
        Loaded += async (_, _) =>
        {
            App.Core.TrackersChanged += OnTrackersChanged;
            App.Sync.PropertyChanged += OnSyncChanged;
            await UpdateTrackerCardAsync();
        };
        Unloaded += (_, _) =>
        {
            App.Core.TrackersChanged -= OnTrackersChanged;
            App.Sync.PropertyChanged -= OnSyncChanged;
        };
    }

    private SettingsCard? _trackerCard;

    private async void OnTrackersChanged(object? sender, EventArgs e) => await UpdateTrackerCardAsync();

    private async void OnSyncChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(TrackerSync.StatusText))
        {
            await UpdateTrackerCardAsync();
        }
    }

    /// <summary>Shows the signed-in account on the preferred tracker card (it said Connect regardless).</summary>
    private async Task UpdateTrackerCardAsync()
    {
        if (_trackerCard is not { } card)
        {
            return;
        }
        Comicly.Core.TrackerAccount? account = null;
        try
        {
            account = await App.Core.GetTrackerAccountAsync(App.Core.Preferred);
        }
        catch (Comicly.ViewModels.Models.CoreFailure)
        {
        }
        var (title, description, action) = SettingsCatalog.TrackerCard(account, App.Sync.StatusText, App.Core.PreferredName, App.Sync.SignInNeeded is not null);
        card.Header = title;
        card.Description = description;
        card.Content = action is null ? null : new TextBlock
        {
            Text = action,
            Style = (Style)Application.Current.Resources["AccentBodyTextStyle"],
            VerticalAlignment = VerticalAlignment.Center,
        };
        AutomationProperties.SetName(card, action is null ? $"{title}, {description}" : $"{title}, {description}, {action}");
    }

    private void BuildRows()
    {
        var first = true;
        foreach (var group in SettingsCatalog.Groups)
        {
            if (group.Header is { } header)
            {
                Rows.Children.Add(new TextBlock
                {
                    Text = header,
                    Style = (Style)Application.Current.Resources["SettingsSectionHeaderTextStyle"],
                    // Section headings for Narrator's heading navigation.
                });
                AutomationProperties.SetHeadingLevel((UIElement)Rows.Children[^1], Microsoft.UI.Xaml.Automation.Peers.AutomationHeadingLevel.Level2);
            }
            else if (!first)
            {
                Rows.Children.Add(new Border { Height = 12 });
            }
            first = false;

            foreach (var row in group.Rows)
            {
                Rows.Children.Add(CreateCard(row));
            }
        }
    }

    private SettingsCard CreateCard(SettingsRow row)
    {
        var card = new SettingsCard
        {
            Header = row.Title,
            Description = row.Description,
            HeaderIcon = new FontIcon { Glyph = row.Glyph },
            IsClickEnabled = true,
            Tag = row,
        };
        if (row.Key == "tracker")
        {
            // Preferred tracker card (design T1): larger, at the top. Filled in once the account is read.
            _trackerCard = card;
            card.MinHeight = 76;
            card.Content = new TextBlock
            {
                Text = L.T("Connect"),
                Style = (Style)Application.Current.Resources["AccentBodyTextStyle"],
                VerticalAlignment = VerticalAlignment.Center,
            };
        }
        else if (row.Milestone is not null)
        {
            // U4: rows that open a "Coming in M…" page say so before they are clicked.
            card.Content = new TextBlock
            {
                Text = L.T("Soon"),
                Style = (Style)Application.Current.Resources["TertiaryCaptionTextStyle"],
                VerticalAlignment = VerticalAlignment.Center,
            };
        }
        AutomationProperties.SetName(card, row.Milestone is not null && row.Key != "tracker" ? row.AutomationName + ", " + L.T("coming soon") : row.AutomationName);
        AutomationProperties.SetAutomationId(card, "Settings_" + row.Key);
        card.Click += OnRowClick;
        return card;
    }

    private static void OnRowClick(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement { Tag: SettingsRow row })
        {
            return;
        }
        var window = App.MainWindow;
        switch (row.Target)
        {
            case SettingsTarget.Appearance:
                window.NavigateSub(typeof(AppearancePage));
                break;
            case SettingsTarget.Library:
                window.NavigateSub(typeof(LibrarySettingsPage));
                break;
            case SettingsTarget.Reader:
                window.NavigateSub(typeof(ReaderSettingsPage));
                break;
            case SettingsTarget.Upscaling:
                window.NavigateSub(typeof(UpscaleSettingsPage));
                break;
            case SettingsTarget.Downloads:
                window.NavigateSub(typeof(DownloadSettingsPage));
                break;
            case SettingsTarget.Tracking:
                window.NavigateSub(typeof(TrackingSettingsPage));
                break;
            case SettingsTarget.About:
                window.NavigateSub(typeof(AboutPage));
                break;
            case SettingsTarget.SourceLists:
                window.NavigateSub(typeof(SourceListsPage), L.T("Settings"));
                break;
            case SettingsTarget.Backups:
                window.NavigateSub(typeof(BackupsPage));
                break;
            case SettingsTarget.DeviceSync:
                window.NavigateSub(typeof(DeviceSyncPage));
                break;
            case SettingsTarget.Advanced:
                window.NavigateSub(typeof(AdvancedPage));
                break;
            default:
                window.NavigateSub(typeof(ComingSoonPage), ComingSoonInfo.From(row));
                break;
        }
    }
}
